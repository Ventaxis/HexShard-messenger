import { serve } from "https://deno.land/std@0.168.0/http/server.ts";
import { corsHeaders } from "../_shared/cors.ts";
import { getAuthenticatedUser, getServiceClient } from "../_shared/supabaseClient.ts";

/**
 * Changes the caller's username AND the Supabase Auth login email together.
 *
 * Login is derived as `<normalized_username>@hexshard.app`. Updating only the
 * profiles row (what the old client did) left the auth email pointing at the
 * previous username, so the user could no longer sign in with the new one.
 * Only a service-role admin API call can rewrite the email without sending a
 * confirmation link to a non-existent mailbox.
 */
const USERNAME_RE = /^[a-zA-Z0-9_]{3,32}$/;

function json(status: number, body: Record<string, unknown>): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { ...corsHeaders, "Content-Type": "application/json" },
  });
}

export async function handler(req: Request): Promise<Response> {
  if (req.method === "OPTIONS") return new Response("ok", { headers: corsHeaders });
  if (req.method !== "POST") return json(405, { error: "method_not_allowed" });

  try {
    const user = await getAuthenticatedUser(req);
    if (!user) return json(401, { error: "unauthorized" });

    let body: Record<string, unknown>;
    try {
      body = await req.json();
    } catch (_e) {
      return json(400, { error: "invalid_json" });
    }

    const clean = String(body.username ?? "").trim().replace(/^@+/, "");
    if (!USERNAME_RE.test(clean)) {
      return json(400, { error: "invalid_username" });
    }
    const normalized = clean.toLowerCase();
    const admin = getServiceClient();

    // Reserved names (brand/system) are grantable only to a concrete account.
    const { data: reserved, error: reservedErr } = await admin
      .from("reserved_usernames")
      .select("reserved_for")
      .eq("username", normalized)
      .maybeSingle();
    if (reservedErr) {
      console.error("update-username reserved lookup failed", reservedErr);
      return json(500, { error: "lookup_failed" });
    }
    if (reserved && reserved.reserved_for !== user.id) {
      return json(409, { error: "username_reserved" });
    }

    const { data: candidate, error: candidateErr } = await admin
      .from("profiles")
      .select("id")
      .eq("normalized_username", normalized)
      .maybeSingle();
    if (candidateErr) {
      console.error("update-username candidate lookup failed", candidateErr);
      return json(500, { error: "lookup_failed" });
    }
    if (candidate && candidate.id !== user.id) {
      return json(409, { error: "username_taken" });
    }

    const { data: mine, error: mineErr } = await admin
      .from("profiles")
      .select("id, username, normalized_username")
      .eq("id", user.id)
      .maybeSingle();
    if (mineErr) {
      console.error("update-username own profile lookup failed", mineErr);
      return json(500, { error: "lookup_failed" });
    }
    if (!mine) return json(404, { error: "profile_not_found" });

    const newEmail = `${normalized}@hexshard.app`;
    const oldEmail = user.email ?? "";
    const oldMetadata = (user.user_metadata ?? {}) as Record<string, unknown>;
    const { error: authErr } = await admin.auth.admin.updateUserById(user.id, {
      email: newEmail,
      email_confirm: true,
      user_metadata: {
        ...oldMetadata,
        username: clean,
        normalized_username: normalized,
      },
    });
    if (authErr) {
      const msg = String(authErr.message ?? "").toLowerCase();
      if (msg.includes("already") || msg.includes("exists") || msg.includes("registered")) {
        return json(409, { error: "username_taken" });
      }
      console.error("update-username auth email update failed", authErr);
      return json(500, { error: "auth_update_failed" });
    }

    const { error: profileErr } = await admin
      .from("profiles")
      .update({ username: clean, normalized_username: normalized })
      .eq("id", user.id);
    if (profileErr) {
      const code = String((profileErr as { code?: string }).code ?? "");
      // Roll the auth email back so login keeps working with the old username.
      if (oldEmail) {
        try {
          await admin.auth.admin.updateUserById(user.id, {
            email: oldEmail,
            email_confirm: true,
            user_metadata: oldMetadata,
          });
        } catch (e) {
          console.error("update-username rollback failed", e);
        }
      }
      if (code === "23505") return json(409, { error: "username_taken" });
      console.error("update-username profile update failed", profileErr);
      return json(500, { error: "profile_update_failed" });
    }

    return json(200, { ok: true, username: clean });
  } catch (e) {
    console.error("update-username error", e);
    return json(500, { error: "internal_error" });
  }
}

if (Deno.env.get("HEXSHARD_SKIP_SERVE") !== "1") {
  serve(handler);
}
