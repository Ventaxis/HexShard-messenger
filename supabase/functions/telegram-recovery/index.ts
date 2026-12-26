import { serve } from "https://deno.land/std@0.168.0/http/server.ts";
import { corsHeaders } from "../_shared/cors.ts";
import { getServiceClient } from "../_shared/supabaseClient.ts";

async function sha256Hex(text: string): Promise<string> {
  const encoder = new TextEncoder();
  const data = encoder.encode(text);
  const hash = await crypto.subtle.digest("SHA-256", data);
  return Array.from(new Uint8Array(hash))
    .map((b) => b.toString(16).padStart(2, "0"))
    .join("");
}

const USERNAME_RE = /^[a-zA-Z0-9_]{3,32}$/;

function jsonResponse(status: number, body: Record<string, unknown>): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { ...corsHeaders, "Content-Type": "application/json" },
  });
}

// The username-triggered request must not be an account-existence oracle:
// every outcome for a well-formed username (unknown account, no Telegram link,
// rate-limited, ticket sent, transient DB/bot error) returns this identical
// response. Only the linked chat learns from Telegram that a code was issued.
function recoveryRequestedResponse(): Response {
  return jsonResponse(200, { requested: true });
}

/**
 * Username-triggered recovery request used by the app's "Forgot password?"
 * flow. Looks up the linked Telegram chat for the username and sends the same
 * single-use 10-minute bearer ticket the bot's /recover command mints. The
 * account is never named back to the caller and all outcomes are uniform.
 */
async function handleTicketRequest(
  supabase: ReturnType<typeof getServiceClient>,
  rawUsername: string,
): Promise<Response> {
  if (!USERNAME_RE.test(rawUsername)) {
    return jsonResponse(400, { error: "Invalid username format" });
  }

  const botToken = (
    Deno.env.get("TELEGRAM_BOT_TOKEN") ||
    Deno.env.get("BOT_TOKEN") ||
    Deno.env.get("HEXSHARD_TELEGRAM_BOT_TOKEN")
  )?.trim();
  if (!botToken) {
    // Uniform failure for every username: no existence signal.
    console.error("Telegram bot token is not configured for recovery requests");
    return jsonResponse(503, { error: "Recovery service is temporarily unavailable" });
  }

  try {
    const normalized = rawUsername.toLowerCase();
    const { data: profile, error: profileErr } = await supabase
      .from("profiles")
      .select("id")
      .eq("normalized_username", normalized)
      .maybeSingle();
    if (profileErr || !profile?.id) {
      return recoveryRequestedResponse();
    }

    const { data: link, error: linkErr } = await supabase
      .from("telegram_links")
      .select("telegram_user_id")
      .eq("account_id", profile.id)
      .eq("verified", true)
      .maybeSingle();
    if (linkErr || !link?.telegram_user_id) {
      return recoveryRequestedResponse();
    }
    const telegramUserId = link.telegram_user_id;

    // Same durable mint rate limit as the bot's /recover command.
    const windowStart = new Date(Date.now() - 5 * 60 * 1000).toISOString();
    const { count: minted, error: countErr } = await supabase
      .from("account_recovery_tickets")
      .select("*", { count: "exact", head: true })
      .eq("telegram_user_id", telegramUserId)
      .gt("created_at", windowStart);
    if (countErr || (minted ?? 0) >= 3) {
      return recoveryRequestedResponse();
    }

    // Invalidate prior unused tickets, then mint a fresh single-use one.
    await supabase
      .from("account_recovery_tickets")
      .update({ is_used: true })
      .eq("telegram_user_id", telegramUserId)
      .eq("is_used", false);

    const ticketBytes = new Uint8Array(24);
    crypto.getRandomValues(ticketBytes);
    const ticketId = Array.from(ticketBytes).map((b) => b.toString(16).padStart(2, "0")).join("");
    const ticketHash = await sha256Hex(ticketId);
    const ticketExpires = new Date(Date.now() + 10 * 60 * 1000).toISOString();
    const { error: ticketErr } = await supabase.from("account_recovery_tickets").insert({
      // ticket_id is only a non-secret row identifier; the bearer exists only as hash.
      ticket_id: crypto.randomUUID(),
      account_id: profile.id,
      telegram_user_id: telegramUserId,
      ticket_hash: ticketHash,
      is_used: false,
      expires_at: ticketExpires,
    });
    if (ticketErr) {
      console.error("Failed to mint recovery ticket for request");
      return recoveryRequestedResponse();
    }

    try {
      const tgResp = await fetch(`https://api.telegram.org/bot${botToken}/sendMessage`, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({
          chat_id: telegramUserId,
          text: "🔑 <b>Восстановление пароля HexShard</b>\n\n" +
            `Код: <code>${ticketId}</code>\n` +
            "Действителен 10 минут и одноразовый. Введите его в HexShard на экране входа и задайте новый пароль.\n" +
            "<i>Single-use password reset code. Never share it with anyone.</i>",
          parse_mode: "HTML",
        }),
      });
      if (!tgResp.ok) {
        console.warn("Telegram sendMessage failed for recovery request:", tgResp.status);
      }
      tgResp.body?.cancel().catch(() => {});
    } catch (_e) {
      console.error("Telegram sendMessage error for recovery request");
    }
  } catch (_e) {
    // Any unexpected error stays indistinguishable from "not sent".
    console.error("telegram-recovery request mode error");
  }
  return recoveryRequestedResponse();
}

export async function handler(req: Request): Promise<Response> {
  if (req.method === "OPTIONS") {
    return new Response("ok", { headers: corsHeaders });
  }

  try {
    let payload: any;
    try {
      payload = await req.json();
    } catch (_e) {
      return new Response(
        JSON.stringify({ error: "Invalid JSON payload" }),
        { status: 400, headers: { ...corsHeaders, "Content-Type": "application/json" } }
      );
    }

    const ticketId = payload?.ticket_id?.trim();
    const challengeId = payload?.challenge_id?.trim();
    const code = payload?.code?.toString().trim();

    const supabase = getServiceClient();

    // Username-triggered recovery request (P1-5): the app's "Forgot password?"
    // flow asks the server to send a single-use ticket to the linked Telegram
    // chat. Existing ticket/challenge verification branches below are untouched.
    const username = typeof payload?.username === "string"
      ? payload.username.trim().replace(/^@+/, "")
      : "";
    if (!ticketId && !challengeId && !code && username) {
      return await handleTicketRequest(supabase, username);
    }

    if (ticketId) {
      // S-7: recovery-ticket flow — consumes a one-time bearer ticket minted by the bot's
      // /recover command. Linking challenges (telegram_challenges) are never touched by
      // this path, so recovery can no longer burn a pending linking challenge.
      if (!/^[a-f0-9]{24,64}$/i.test(ticketId)) {
        return new Response(
          JSON.stringify({ error: "Invalid recovery ticket format" }),
          { status: 400, headers: { ...corsHeaders, "Content-Type": "application/json" } }
        );
      }
      // SECURITY: lookup by the SHA-256 digest, not by the plaintext ticket id — the
      // table only ever needs to store hashes (PRIVACY_POLICY/SECURITY claim hash-only).
      const inputTicketHash = await sha256Hex(ticketId.toLowerCase());
      const { data: ticket, error: ticketErr } = await supabase
        .from("account_recovery_tickets")
        .select("*")
        .eq("ticket_hash", inputTicketHash)
        .maybeSingle();
      if (ticketErr || !ticket) {
        return new Response(
          JSON.stringify({ error: "Recovery ticket not found" }),
          { status: 404, headers: { ...corsHeaders, "Content-Type": "application/json" } }
        );
      }
      if (ticket.is_used) {
        return new Response(
          JSON.stringify({ error: "This recovery ticket has already been used." }),
          { status: 400, headers: { ...corsHeaders, "Content-Type": "application/json" } }
        );
      }
      if (new Date(ticket.expires_at) < new Date()) {
        return new Response(
          JSON.stringify({ error: "This recovery ticket has expired." }),
          { status: 400, headers: { ...corsHeaders, "Content-Type": "application/json" } }
        );
      }
      // SECURITY: the ticket is only valid while the Telegram link is still live.
      // /unlink deletes the link row; a ticket minted before the unlink must not be
      // redeemable afterwards.
      const { data: liveLink } = await supabase
        .from("telegram_links")
        .select("account_id")
        .eq("account_id", ticket.account_id)
        .eq("telegram_user_id", ticket.telegram_user_id)
        .eq("verified", true)
        .maybeSingle();
      if (!liveLink) {
        return new Response(
          JSON.stringify({ error: "This Telegram account is no longer linked to the HexShard account." }),
          { status: 403, headers: { ...corsHeaders, "Content-Type": "application/json" } }
        );
      }
      const { data: usedRows, error: usedErr } = await supabase
        .from("account_recovery_tickets")
        .update({ is_used: true })
        .eq("ticket_hash", inputTicketHash)
        .eq("is_used", false)
        .select("ticket_hash");
      if (usedErr || !usedRows || usedRows.length === 0) {
        return new Response(
          JSON.stringify({ error: "This recovery ticket has already been used." }),
          { status: 400, headers: { ...corsHeaders, "Content-Type": "application/json" } }
        );
      }
      return new Response(
        JSON.stringify({ verified: true, account_id: ticket.account_id, method: "recovery_ticket" }),
        { status: 200, headers: { ...corsHeaders, "Content-Type": "application/json" } }
      );
    }

    // STRICT: Never allow recovery by arbitrary telegram_user_id. A valid challenge and 6-digit verification code are mandatory.
    if (!challengeId || !code || !/^\d{6}$/.test(code)) {
      return new Response(
        JSON.stringify({ error: "Challenge ID and valid 6-digit verification code are required for account recovery" }),
        { status: 400, headers: { ...corsHeaders, "Content-Type": "application/json" } }
      );
    }

    // Query challenge
    const { data: challenge, error } = await supabase
      .from("telegram_challenges")
      .select("*")
      .eq("challenge_id", challengeId)
      .maybeSingle();

    if (error || !challenge) {
      return new Response(
        JSON.stringify({ error: "Verification challenge not found" }),
        { status: 404, headers: { ...corsHeaders, "Content-Type": "application/json" } }
      );
    }

    if (challenge.is_used) {
      return new Response(
        JSON.stringify({ error: "This recovery challenge has already been used. Please request a new one." }),
        { status: 400, headers: { ...corsHeaders, "Content-Type": "application/json" } }
      );
    }

    if (new Date(challenge.expires_at) < new Date()) {
      return new Response(
        JSON.stringify({ error: "This recovery challenge has expired. Please initiate a new challenge." }),
        { status: 400, headers: { ...corsHeaders, "Content-Type": "application/json" } }
      );
    }

    if (challenge.attempts >= challenge.max_attempts) {
      return new Response(
        JSON.stringify({ error: "Maximum verification attempts exceeded for this challenge." }),
        { status: 429, headers: { ...corsHeaders, "Content-Type": "application/json" } }
      );
    }

    if (!challenge.telegram_user_id || !challenge.code_hash) {
      return new Response(
        JSON.stringify({ error: "Please start the Telegram bot first to receive your verification code." }),
        { status: 400, headers: { ...corsHeaders, "Content-Type": "application/json" } }
      );
    }

    // Verify code hash
    const inputHash = await sha256Hex(code);
    if (inputHash !== challenge.code_hash) {
      // Atomic CAS bump: increments only while the stored attempts still equals the value we
      // read AND stays below max_attempts. A parallel guess re-reads and retries, so the cap
      // can never be raced past (closes the TOCTOU of the old read-then-write).
      let currentAttempts = challenge.attempts as number;
      const maxAttempts = challenge.max_attempts as number;
      let bumped = false;
      for (let round = 0; round < 5 && currentAttempts < maxAttempts; round++) {
        const { data: bumpedRows, error: bumpErr } = await supabase
          .from("telegram_challenges")
          .update({ attempts: currentAttempts + 1 })
          .eq("challenge_id", challengeId)
          .eq("attempts", currentAttempts)
          .eq("is_used", false)
          .lt("attempts", maxAttempts)
          .select("attempts");
        if (bumpErr) break;
        if (bumpedRows && bumpedRows.length > 0) {
          currentAttempts = bumpedRows[0].attempts as number;
          bumped = true;
          break;
        }
        // Lost the CAS race — re-read the current counter and retry.
        const { data: fresh } = await supabase
          .from("telegram_challenges")
          .select("attempts")
          .eq("challenge_id", challengeId)
          .maybeSingle();
        if (!fresh) break;
        currentAttempts = fresh.attempts as number;
      }

      if (!bumped) {
        return new Response(
          JSON.stringify({ error: "Maximum verification attempts exceeded for this challenge." }),
          { status: 429, headers: { ...corsHeaders, "Content-Type": "application/json" } }
        );
      }

      return new Response(
        JSON.stringify({
          error: "Invalid verification code",
          attempts_remaining: Math.max(0, maxAttempts - currentAttempts),
        }),
        { status: 400, headers: { ...corsHeaders, "Content-Type": "application/json" } }
      );
    }

    // Mark challenge as consumed atomically
    const { data: updatedRows, error: updateErr } = await supabase
      .from("telegram_challenges")
      .update({ is_used: true })
      .eq("challenge_id", challengeId)
      .eq("is_used", false)
      .select("challenge_id");

    if (updateErr || !updatedRows || updatedRows.length === 0) {
      return new Response(
        JSON.stringify({ error: "This recovery challenge has already been used or expired." }),
        { status: 400, headers: { ...corsHeaders, "Content-Type": "application/json" } }
      );
    }

    // Retrieve verified account associated with this Telegram user
    const { data: link, error: linkErr } = await supabase
      .from("telegram_links")
      .select("account_id, verified")
      .eq("telegram_user_id", challenge.telegram_user_id)
      .eq("verified", true)
      .maybeSingle();

    if (linkErr || !link) {
      return new Response(
        JSON.stringify({ error: "No verified HexShard account linked with this verified Telegram identity" }),
        { status: 404, headers: { ...corsHeaders, "Content-Type": "application/json" } }
      );
    }

    return new Response(
      JSON.stringify({
        verified: true,
        account_id: link.account_id,
        message: "Telegram ownership verified successfully via secure server challenge",
      }),
      { status: 200, headers: { ...corsHeaders, "Content-Type": "application/json" } }
    );
  } catch (e) {
    console.error("Internal server error in telegram-recovery:", e);
    return new Response(
      JSON.stringify({ error: "Internal server error" }),
      { status: 500, headers: { ...corsHeaders, "Content-Type": "application/json" } }
    );
  }
}

// Do not bind a port when imported for unit tests; the handler is called directly there.
if (Deno.env.get("HEXSHARD_SKIP_SERVE") !== "1") {
  serve(handler);
}
