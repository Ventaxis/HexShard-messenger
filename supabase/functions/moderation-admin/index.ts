import { serve } from "https://deno.land/std@0.168.0/http/server.ts";
import { corsHeaders } from "../_shared/cors.ts";
import { getAuthenticatedUser, getServiceClient } from "../_shared/supabaseClient.ts";

/**
 * Moderation admin API for content_reports.
 *
 * AUTHENTICATION / AUTHORIZATION (fail-closed):
 *   The function is deployed with verify_jwt = false and performs its own
 *   checks. The caller must present a valid Supabase user JWT
 *   (`Authorization: Bearer <user jwt>`) whose user id is listed in the edge
 *   secret MODERATION_ADMIN_IDS (comma-separated UUIDs). Configure it with:
 *
 *     supabase secrets set MODERATION_ADMIN_IDS="<admin-uuid-1>,<admin-uuid-2>"
 *
 *   - no/invalid JWT                         -> 401 { error: "unauthorized" }
 *   - valid JWT, user not in MODERATION_ADMIN_IDS -> 403 { error: "forbidden" }
 *   - MODERATION_ADMIN_IDS missing/empty/no valid UUID -> 503
 *     { error: "moderation_not_configured" } (never "allow everyone")
 *   - The DB calls use the service role client, but only after the allowlist
 *     check above. The admin list is re-read on every request so rotating the
 *     secret takes effect without a code change.
 *   - Best-effort per-isolate rate limit: 60 requests / minute / admin -> 429.
 *
 * CONTRACT (POST only, JSON body; unknown fields are rejected):
 *   { action: "list", status?: "open"|"reviewed"|"actioned"|"dismissed"|"all",
 *     limit?: 1..100, offset?: 0..100000 }
 *       -> 200 { reports: [...], count, status, limit, offset }
 *       status defaults to "open".
 *   { action: "get", report_id: "<uuid>" }
 *       -> 200 { report: {...} } | 404 { error: "report_not_found" }
 *   { action: "update", report_id: "<uuid>",
 *     status: "open"|"reviewed"|"actioned"|"dismissed", note?: "<=2000 chars" }
 *       -> 200 { ok: true, report, previous_status, action_id }
 *       Calls public.moderation_set_report_status(), which atomically updates
 *       content_reports.status and appends the moderation_actions audit row.
 *
 * PRIVACY: report `details` and moderator `note` contain user PII. They are
 * returned only to an authorized admin and are NEVER written to console logs
 * or error responses; errors log only stable operation names and DB codes.
 *
 * Out of scope by design: banning/unbanning users (that remains the separate
 * dev-mode auth-admin flow); this endpoint only changes report status and
 * records the audit trail.
 */

const UUID_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const REPORT_STATUSES = ["open", "reviewed", "actioned", "dismissed"] as const;
type ReportStatus = (typeof REPORT_STATUSES)[number];
const LIST_STATUSES = [...REPORT_STATUSES, "all"] as const;

const REPORT_COLUMNS = "id, reporter_id, target_user_id, message_id, reason, details, status, created_at";

const MAX_BODY_BYTES = 16384;
const MAX_NOTE_LENGTH = 2000;
const DEFAULT_LIMIT = 50;
const MAX_LIMIT = 100;
const MAX_OFFSET = 100000;
const RATE_LIMIT_MAX = 60;
const RATE_LIMIT_WINDOW_MS = 60_000;

/** Exact top-level key whitelist per action. Anything else is rejected. */
const ALLOWED_KEYS: Record<string, readonly string[]> = {
  list: ["action", "status", "limit", "offset"],
  get: ["action", "report_id"],
  update: ["action", "report_id", "status", "note"],
};

const rateBuckets = new Map<string, number[]>();

function json(status: number, body: Record<string, unknown>): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: {
      ...corsHeaders,
      "Content-Type": "application/json",
      "Cache-Control": "no-store",
    },
  });
}

/** Lower-cased allowlist of admin UUIDs from MODERATION_ADMIN_IDS. */
function configuredAdminIds(): string[] {
  const raw = Deno.env.get("MODERATION_ADMIN_IDS") ?? "";
  const ids = raw
    .split(",")
    .map((s) => s.trim().toLowerCase())
    .filter((s) => UUID_RE.test(s));
  return Array.from(new Set(ids));
}

/** Best-effort in-memory sliding-window limiter, keyed by admin user id. */
function isRateLimited(adminId: string): boolean {
  const now = Date.now();
  const cutoff = now - RATE_LIMIT_WINDOW_MS;
  const recent = (rateBuckets.get(adminId) ?? []).filter((t) => t > cutoff);
  if (recent.length >= RATE_LIMIT_MAX) {
    rateBuckets.set(adminId, recent);
    return true;
  }
  recent.push(now);
  rateBuckets.set(adminId, recent);
  if (rateBuckets.size > 500) {
    for (const [key, hits] of rateBuckets) {
      const fresh = hits.filter((t) => t > cutoff);
      if (fresh.length === 0) rateBuckets.delete(key);
      else rateBuckets.set(key, fresh);
    }
  }
  return false;
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}

function normalizeUuid(value: unknown): string | null {
  if (typeof value !== "string") return null;
  const trimmed = value.trim().toLowerCase();
  return UUID_RE.test(trimmed) ? trimmed : null;
}

async function readJsonBody(
  req: Request,
): Promise<{ ok: true; body: Record<string, unknown> } | { ok: false; response: Response }> {
  const declared = Number(req.headers.get("content-length") ?? "");
  if (Number.isFinite(declared) && declared > MAX_BODY_BYTES) {
    return { ok: false, response: json(413, { error: "payload_too_large" }) };
  }

  let raw: string;
  try {
    raw = await req.text();
  } catch (_e) {
    return { ok: false, response: json(400, { error: "invalid_json" }) };
  }
  if (new TextEncoder().encode(raw).length > MAX_BODY_BYTES) {
    return { ok: false, response: json(413, { error: "payload_too_large" }) };
  }

  let parsed: unknown;
  try {
    parsed = JSON.parse(raw);
  } catch (_e) {
    return { ok: false, response: json(400, { error: "invalid_json" }) };
  }
  if (!isRecord(parsed)) {
    return { ok: false, response: json(400, { error: "invalid_body" }) };
  }
  return { ok: true, body: parsed };
}

async function handleList(
  admin: ReturnType<typeof getServiceClient>,
  body: Record<string, unknown>,
): Promise<Response> {
  let status: string = "open";
  if (body.status !== undefined) {
    if (typeof body.status !== "string" || !(LIST_STATUSES as readonly string[]).includes(body.status)) {
      return json(400, { error: "invalid_status" });
    }
    status = body.status;
  }

  let limit = DEFAULT_LIMIT;
  if (body.limit !== undefined) {
    if (
      typeof body.limit !== "number" || !Number.isInteger(body.limit) ||
      body.limit < 1 || body.limit > MAX_LIMIT
    ) {
      return json(400, { error: "invalid_limit" });
    }
    limit = body.limit;
  }

  let offset = 0;
  if (body.offset !== undefined) {
    if (
      typeof body.offset !== "number" || !Number.isInteger(body.offset) ||
      body.offset < 0 || body.offset > MAX_OFFSET
    ) {
      return json(400, { error: "invalid_offset" });
    }
    offset = body.offset;
  }

  const base = admin
    .from("content_reports")
    .select(REPORT_COLUMNS, { count: "exact" })
    .order("created_at", { ascending: false })
    .range(offset, offset + limit - 1);
  const query = status === "all" ? base : base.eq("status", status);

  const { data, error, count } = await query;
  if (error) {
    // Never log error.message/details: they may echo report content.
    console.error("moderation-admin list failed", error.code ?? "db_error");
    return json(500, { error: "lookup_failed" });
  }
  return json(200, {
    reports: data ?? [],
    count: typeof count === "number" ? count : null,
    status,
    limit,
    offset,
  });
}

async function handleGet(
  admin: ReturnType<typeof getServiceClient>,
  body: Record<string, unknown>,
): Promise<Response> {
  const reportId = normalizeUuid(body.report_id);
  if (!reportId) return json(400, { error: "invalid_report_id" });

  const { data, error } = await admin
    .from("content_reports")
    .select(REPORT_COLUMNS)
    .eq("id", reportId)
    .maybeSingle();

  if (error) {
    console.error("moderation-admin get failed", error.code ?? "db_error");
    return json(500, { error: "lookup_failed" });
  }
  if (!data) return json(404, { error: "report_not_found" });
  return json(200, { report: data });
}

async function handleUpdate(
  admin: ReturnType<typeof getServiceClient>,
  body: Record<string, unknown>,
  adminId: string,
): Promise<Response> {
  const reportId = normalizeUuid(body.report_id);
  if (!reportId) return json(400, { error: "invalid_report_id" });
  if (typeof body.status !== "string" || !(REPORT_STATUSES as readonly string[]).includes(body.status)) {
    return json(400, { error: "invalid_status" });
  }
  const status = body.status as ReportStatus;

  let note = "";
  if (body.note !== undefined) {
    if (typeof body.note !== "string") return json(400, { error: "invalid_note" });
    note = body.note.trim();
    if (note.length > MAX_NOTE_LENGTH) return json(400, { error: "invalid_note" });
  }

  // One SECURITY DEFINER RPC updates the report and appends the audit row in
  // the same transaction; a partial write cannot happen.
  const { data, error } = await admin.rpc("moderation_set_report_status", {
    p_report_id: reportId,
    p_admin_id: adminId,
    p_status: status,
    p_note: note,
  });

  if (error) {
    const code = String(error.code ?? "");
    if (code === "P0002") return json(404, { error: "report_not_found" });
    if (code === "22023") return json(400, { error: "invalid_update" });
    console.error("moderation-admin update failed", code || "rpc_error");
    return json(500, { error: "update_failed" });
  }
  if (!isRecord(data)) {
    console.error("moderation-admin update returned an unexpected payload");
    return json(500, { error: "update_failed" });
  }

  return json(200, {
    ok: true,
    report: data.report ?? null,
    previous_status: data.previous_status ?? null,
    action_id: data.action_id ?? null,
  });
}

export async function handler(req: Request): Promise<Response> {
  if (req.method === "OPTIONS") return new Response("ok", { headers: corsHeaders });
  if (req.method !== "POST") return json(405, { error: "method_not_allowed" });

  const authHeader = req.headers.get("Authorization") ?? "";
  if (!authHeader.startsWith("Bearer ") || authHeader.substring(7).trim() === "") {
    return json(401, { error: "unauthorized" });
  }

  const admins = configuredAdminIds();
  if (admins.length === 0) {
    // Fail closed: no allowlist means nobody is an admin.
    console.error("moderation-admin is not configured: MODERATION_ADMIN_IDS is empty or invalid");
    return json(503, { error: "moderation_not_configured" });
  }

  const user = await getAuthenticatedUser(req);
  if (!user) return json(401, { error: "unauthorized" });

  const adminId = String(user.id ?? "").toLowerCase();
  if (!UUID_RE.test(adminId) || !admins.includes(adminId)) {
    return json(403, { error: "forbidden" });
  }

  if (isRateLimited(adminId)) {
    return json(429, { error: "rate_limited" });
  }

  const parsed = await readJsonBody(req);
  if (!parsed.ok) return parsed.response;
  const body = parsed.body;

  const action = typeof body.action === "string" ? body.action : "";
  const allowed = ALLOWED_KEYS[action];
  if (!allowed) return json(400, { error: "unknown_action" });
  for (const key of Object.keys(body)) {
    if (!allowed.includes(key)) return json(400, { error: "unexpected_field" });
  }

  try {
    const admin = getServiceClient();
    switch (action) {
      case "list":
        return await handleList(admin, body);
      case "get":
        return await handleGet(admin, body);
      case "update":
        return await handleUpdate(admin, body, adminId);
      default:
        return json(400, { error: "unknown_action" });
    }
  } catch (e) {
    console.error("moderation-admin internal error", (e as Error)?.name ?? "error");
    return json(500, { error: "internal_error" });
  }
}

// Do not bind a port when imported for unit tests; the handler is called directly there.
if (Deno.env.get("HEXSHARD_SKIP_SERVE") !== "1") {
  serve(handler);
}
