// HexShard AI model capabilities endpoint (Edge Function)
//
// Returns the per-model reasoning-level map for the app's AI settings:
//   GET  /functions/v1/ai-models
//   POST /functions/v1/ai-models
// Auth: user JWT (Authorization: Bearer ...), same as ai-assistant.
//
// The map lives in public.ai_model_capabilities and is refreshed at most once
// per 5 hours (CAPABILITIES_TTL_MS): when the stored rows are stale this
// handler claims the probe slot (atomic RPC ai_model_probe_claim) and runs the
// provider probe in the background (EdgeRuntime.waitUntil). Until the first
// probe finishes the response carries the static per-model defaults and
// stale=true. No AI quota or request cooldown is consumed here.
import { serve } from "https://deno.land/std@0.168.0/http/server.ts";
import { getAuthenticatedUser, getServiceClient } from "../_shared/supabaseClient.ts";
import {
  buildCapabilitiesPayload,
  loadCapabilitiesState,
  triggerProbeIfStale,
} from "../_shared/ai-provider.ts";

const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type",
  "Access-Control-Allow-Methods": "GET, POST, OPTIONS",
};

function json(status: number, body: Record<string, unknown>): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { ...corsHeaders, "Content-Type": "application/json" },
  });
}

export async function handler(req: Request): Promise<Response> {
  if (req.method === "OPTIONS") return new Response("ok", { headers: corsHeaders });
  if (req.method !== "GET" && req.method !== "POST") {
    return json(405, { error: "method_not_allowed" });
  }

  try {
    const user = await getAuthenticatedUser(req);
    if (!user) return json(401, { error: "unauthorized", code: "AI_UNAUTHORIZED" });

    const admin = getServiceClient();
    const state = await loadCapabilitiesState(admin);
    const payload = buildCapabilitiesPayload(state.map, state.probedAt, Date.now());
    // Best-effort: never blocks the response on a slow provider.
    await triggerProbeIfStale(admin, payload.stale);
    return json(200, payload);
  } catch (_e) {
    return json(500, { error: "internal_error" });
  }
}

// Do not bind a port when imported for unit tests; the handler is called directly there.
if (Deno.env.get("HEXSHARD_SKIP_SERVE") !== "1") {
  serve(handler);
}
