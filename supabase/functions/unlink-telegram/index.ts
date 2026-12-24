import { serve } from "https://deno.land/std@0.168.0/http/server.ts";
import { corsHeaders } from "../_shared/cors.ts";
import { getAuthenticatedUser, getServiceClient } from "../_shared/supabaseClient.ts";

/**
 * Unlinks the caller's own Telegram link (telegram_links.account_id = auth.uid()).
 * Needed when the Telegram chat is still bound to an old HexShard account and the
 * bot refuses to link another one until /unlink is done in that old chat.
 */
serve(async (req: Request) => {
  if (req.method === "OPTIONS") {
    return new Response("ok", { headers: corsHeaders });
  }
  if (req.method !== "POST") {
    return new Response(JSON.stringify({ error: "Method Not Allowed" }), {
      status: 405,
      headers: { ...corsHeaders, "Content-Type": "application/json" },
    });
  }

  try {
    const user = await getAuthenticatedUser(req);
    if (!user) {
      return new Response(JSON.stringify({ error: "Unauthorized" }), {
        status: 401,
        headers: { ...corsHeaders, "Content-Type": "application/json" },
      });
    }

    const supabase = getServiceClient();
    const { data: link } = await supabase
      .from("telegram_links")
      .select("telegram_user_id")
      .eq("account_id", user.id)
      .maybeSingle();

    if (!link) {
      return new Response(JSON.stringify({ ok: true, unlinked: false }), {
        status: 200,
        headers: { ...corsHeaders, "Content-Type": "application/json" },
      });
    }

    const tgId = link.telegram_user_id;
    const { error: delError } = await supabase
      .from("telegram_links")
      .delete()
      .eq("account_id", user.id);
    if (delError) {
      console.error("unlink-telegram delete failed", delError);
      return new Response(JSON.stringify({ error: "Database error" }), {
        status: 500,
        headers: { ...corsHeaders, "Content-Type": "application/json" },
      });
    }

    // Same as /unlink in the bot: outstanding recovery tickets for this Telegram die too.
    await supabase
      .from("account_recovery_tickets")
      .update({ is_used: true })
      .eq("telegram_user_id", tgId)
      .eq("is_used", false);

    return new Response(JSON.stringify({ ok: true, unlinked: true }), {
      status: 200,
      headers: { ...corsHeaders, "Content-Type": "application/json" },
    });
  } catch (e) {
    console.error("unlink-telegram error", e);
    return new Response(JSON.stringify({ error: "Internal error" }), {
      status: 500,
      headers: { ...corsHeaders, "Content-Type": "application/json" },
    });
  }
});
