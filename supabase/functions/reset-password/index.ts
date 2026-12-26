import { serve } from "https://deno.land/std@0.168.0/http/server.ts";
import { corsHeaders } from "../_shared/cors.ts";
import { getServiceClient } from "../_shared/supabaseClient.ts";

/**
 * Password reset via a single-use Telegram recovery ticket (P1-5).
 *
 * Authorization is possession of the bearer ticket minted by @HexShardBot
 * (/recover or the username request branch of telegram-recovery). The caller
 * is NOT logged in (they forgot the password), so no JWT is required and no
 * user id from the request body is ever trusted: the account is resolved
 * exclusively from the SHA-256 hash of the presented ticket.
 *
 * Request:
 *   POST { ticket_id: "<24-64 hex>", username: "<username>", new_password: "<8-128 chars>" }
 *
 * Flow:
 *   1. validate ticket format / username format / password length;
 *   2. look up the ticket by SHA-256 digest, check unused + unexpired;
 *   3. verify the Telegram link is still live (an /unlink kills pending tickets);
 *   4. verify the typed username matches the ticket's account (case-insensitive);
 *   5. CAS-consume the ticket (`is_used=false` guard) so concurrent or repeated
 *      requests cannot reset twice;
 *   6. update the Supabase Auth password with the service role admin API;
 *   7. revoke all auth sessions of the user (best effort) and invalidate any
 *      sibling unused tickets for the account.
 *
 * Error responses use stable machine codes only. The client maps them to
 * localized messages; no internal error text or account identifiers are
 * returned. Nothing secret (password, ticket, tokens) is logged.
 */

const TICKET_RE = /^[a-f0-9]{24,64}$/i;
const USERNAME_RE = /^[a-zA-Z0-9_]{3,32}$/;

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

async function sha256Hex(text: string): Promise<string> {
  const encoder = new TextEncoder();
  const data = encoder.encode(text);
  const hash = await crypto.subtle.digest("SHA-256", data);
  return Array.from(new Uint8Array(hash))
    .map((b) => b.toString(16).padStart(2, "0"))
    .join("");
}

export async function handler(req: Request): Promise<Response> {
  if (req.method === "OPTIONS") {
    return new Response("ok", { headers: corsHeaders });
  }
  if (req.method !== "POST") {
    return json(405, { error: "method_not_allowed" });
  }

  let payload: any;
  try {
    payload = await req.json();
  } catch (_e) {
    return json(400, { error: "invalid_json" });
  }

  const ticketId = typeof payload?.ticket_id === "string" ? payload.ticket_id.trim() : "";
  const rawUsername = typeof payload?.username === "string"
    ? payload.username.trim().replace(/^@+/, "")
    : "";
  const newPassword = typeof payload?.new_password === "string" ? payload.new_password : "";

  // Missing bearer credential -> 401. Anything else is validated below.
  if (!ticketId) {
    return json(401, { error: "unauthorized" });
  }
  if (!TICKET_RE.test(ticketId)) {
    return json(400, { error: "invalid_ticket_format" });
  }
  if (!USERNAME_RE.test(rawUsername)) {
    return json(400, { error: "invalid_username" });
  }
  // Password policy mirrors the client (AuthScreen / SupabaseAuthService):
  // at least 8 characters; upper bound prevents unbounded bcrypt input.
  if (newPassword.length < 8 || newPassword.length > 128) {
    return json(400, { error: "invalid_password" });
  }

  const normalizedUsername = rawUsername.toLowerCase();
  const supabase = getServiceClient();

  try {
    // SECURITY: lookup by SHA-256 digest, never by plaintext ticket. The table
    // only stores hashes and the request body never identifies an account.
    const inputTicketHash = await sha256Hex(ticketId.toLowerCase());
    const { data: ticket, error: ticketErr } = await supabase
      .from("account_recovery_tickets")
      .select("*")
      .eq("ticket_hash", inputTicketHash)
      .maybeSingle();

    if (ticketErr) {
      console.error("reset-password ticket lookup failed:", ticketErr.code ?? "db_error");
      return json(500, { error: "internal_error" });
    }
    if (!ticket) {
      return json(404, { error: "ticket_not_found" });
    }
    if (ticket.is_used) {
      return json(400, { error: "ticket_used" });
    }
    const expiresAtMs = Date.parse(String(ticket.expires_at ?? ""));
    if (!Number.isFinite(expiresAtMs) || expiresAtMs < Date.now()) {
      return json(400, { error: "ticket_expired" });
    }
    if (!ticket.account_id || ticket.telegram_user_id === undefined || ticket.telegram_user_id === null) {
      console.error("reset-password ticket row is missing account binding");
      return json(500, { error: "internal_error" });
    }

    // A ticket minted before /unlink must not be redeemable afterwards.
    const { data: liveLink, error: linkErr } = await supabase
      .from("telegram_links")
      .select("account_id")
      .eq("account_id", ticket.account_id)
      .eq("telegram_user_id", ticket.telegram_user_id)
      .eq("verified", true)
      .maybeSingle();
    if (linkErr) {
      console.error("reset-password telegram link lookup failed:", linkErr.code ?? "db_error");
      return json(500, { error: "internal_error" });
    }
    if (!liveLink) {
      return json(403, { error: "telegram_not_linked" });
    }

    // The ticket is authoritative for identity; username is only a consistency
    // check against the ticket's own account, never a lookup key.
    const { data: profile, error: profileErr } = await supabase
      .from("profiles")
      .select("normalized_username")
      .eq("id", ticket.account_id)
      .maybeSingle();
    if (profileErr) {
      console.error("reset-password profile lookup failed:", profileErr.code ?? "db_error");
      return json(500, { error: "internal_error" });
    }
    const storedUsername = String(profile?.normalized_username ?? "").toLowerCase();
    if (!storedUsername || storedUsername !== normalizedUsername) {
      return json(400, { error: "username_mismatch" });
    }

    // Atomic single-use consumption: a concurrent request that read the same
    // unused row must lose this CAS and receive ticket_used.
    const consumedAt = new Date().toISOString();
    const { data: consumedRows, error: consumeErr } = await supabase
      .from("account_recovery_tickets")
      .update({ is_used: true, used_at: consumedAt, used_for: "password_reset" })
      .eq("ticket_hash", inputTicketHash)
      .eq("is_used", false)
      .select("ticket_hash");

    if (consumeErr) {
      console.error("reset-password ticket consumption failed:", consumeErr.code ?? "db_error");
      return json(500, { error: "internal_error" });
    }
    if (!consumedRows || consumedRows.length === 0) {
      return json(400, { error: "ticket_used" });
    }

    const { error: passwordErr } = await supabase.auth.admin.updateUserById(ticket.account_id, {
      password: newPassword,
    });
    if (passwordErr) {
      console.error(
        "reset-password auth password update failed:",
        passwordErr.status ?? "unknown",
        passwordErr.code ?? "unknown",
      );
      return json(500, { error: "password_update_failed" });
    }

    // Password is changed; session revocation and sibling-ticket cleanup are
    // best effort. Never log or return their error details to the caller.
    try {
      const { error: revokeErr } = await supabase.rpc("revoke_user_sessions", {
        p_user_id: ticket.account_id,
      });
      if (revokeErr) {
        console.warn("reset-password session revocation failed:", revokeErr.code ?? "unknown");
      }
    } catch (_e) {
      console.warn("reset-password session revocation threw");
    }

    try {
      const { error: siblingErr } = await supabase
        .from("account_recovery_tickets")
        .update({ is_used: true, used_at: consumedAt, used_for: "invalidated_after_reset" })
        .eq("account_id", ticket.account_id)
        .eq("is_used", false);
      if (siblingErr) {
        console.warn("reset-password sibling ticket invalidation failed:", siblingErr.code ?? "unknown");
      }
    } catch (_e) {
      console.warn("reset-password sibling ticket invalidation threw");
    }

    return json(200, { ok: true });
  } catch (e) {
    console.error("Internal server error in reset-password:", (e as Error)?.name ?? "error");
    return json(500, { error: "internal_error" });
  }
}

// Do not bind a port when imported for unit tests; the handler is called directly there.
if (Deno.env.get("HEXSHARD_SKIP_SERVE") !== "1") {
  serve(handler);
}
