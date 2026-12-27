// Unit tests for AI model reasoning capabilities (ai-models edge function and
// the shared ai-provider module). All network is stubbed via globalThis.fetch.

import { assertEquals } from "https://deno.land/std@0.168.0/testing/asserts.ts";

Deno.env.set("HEXSHARD_SKIP_SERVE", "1");
Deno.env.set("HEXSHARD_DISABLE_AI_PROBE", "1");
Deno.env.set("GROQ_API_KEY", "gsk_test_key_for_unit_tests");
Deno.env.set("TAVILY_API_KEY", "stub-tavily-key");
Deno.env.set("SUPABASE_URL", "https://stub.supabase.co");
Deno.env.set("SUPABASE_ANON_KEY", "stub-anon-key");
Deno.env.set("SUPABASE_SERVICE_ROLE_KEY", "stub-service-key");

const {
  CAPABILITIES_TTL_MS,
  applyOverrides,
  buildCapabilitiesPayload,
  capabilitiesFromDefaults,
  defaultReasoningLevels,
  levelsForModel,
  probeModelCapabilities,
  resolveModelChain,
  runCapabilitiesProbe,
} = await import("../_shared/ai-provider.ts");
const { handler } = await import("../ai-models/index.ts");

const originalFetch = globalThis.fetch;

function jsonResponse(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), { status, headers: { "content-type": "application/json" } });
}

// --- Static defaults -------------------------------------------------------

Deno.test("default reasoning levels differ per model family", () => {
  assertEquals(defaultReasoningLevels("openai/gpt-oss-120b"), ["low", "medium", "high"]);
  assertEquals(defaultReasoningLevels("qwen/qwen3.8-27b"), ["low", "high"]);
  assertEquals(defaultReasoningLevels("meta-llama/llama-4-scout-17b-16e-instruct"), []);
  assertEquals(defaultReasoningLevels("some-unknown-model"), [], "unknown models get no levels until probed");
});

Deno.test("default chains give HexShard AI and Ventaxis AI their own level sets", () => {
  const hexagon = resolveModelChain("hexagon")[0];
  const ventaxis = resolveModelChain("ventaxis")[0];
  assertEquals(hexagon.model, "qwen/qwen3.8-27b");
  assertEquals(ventaxis.model, "openai/gpt-oss-120b");
  assertEquals(hexagon.reasoning_levels, ["low", "high"]);
  assertEquals(ventaxis.reasoning_levels, ["low", "medium", "high"]);
  assertEquals(hexagon.reasoning_levels!.includes("medium"), false);
  assertEquals(ventaxis.reasoning_levels!.includes("medium"), true);
});

Deno.test("capabilities payload reports per-persona levels and staleness", () => {
  const payload = buildCapabilitiesPayload({}, null, 1_000_000);
  assertEquals(payload.stale, true, "no probe yet → stale");
  assertEquals(payload.personas.hexagon.primary_model, "qwen/qwen3.8-27b");
  assertEquals(payload.personas.hexagon.reasoning_levels, ["low", "high"]);
  assertEquals(payload.personas.ventaxis.primary_model, "openai/gpt-oss-120b");
  assertEquals(payload.personas.ventaxis.reasoning_levels, ["low", "medium", "high"]);

  const now = 1_000_000 + 60_000;
  const fresh = buildCapabilitiesPayload(
    { "qwen/qwen3.8-27b": { reasoning_levels: ["low"], available: true } },
    new Date(1_000_000).toISOString(),
    now,
  );
  assertEquals(fresh.stale, false);
  assertEquals(fresh.personas.hexagon.reasoning_levels, ["low"], "stored capabilities override the defaults");
  assertEquals(fresh.personas.ventaxis.reasoning_levels, ["low", "medium", "high"]);

  const expired = buildCapabilitiesPayload({}, new Date(1_000_000).toISOString(), 1_000_000 + CAPABILITIES_TTL_MS + 1);
  assertEquals(expired.stale, true, "a map older than 5 hours is stale");
});

Deno.test("levelsForModel prefers stored capabilities and falls back to defaults", () => {
  const map = { "openai/gpt-oss-120b": { reasoning_levels: ["low"], available: true } };
  assertEquals(levelsForModel(map, "openai/gpt-oss-120b"), ["low"]);
  assertEquals(levelsForModel(map, "qwen/qwen3.8-27b"), ["low", "high"]);
  const defaults = capabilitiesFromDefaults();
  assertEquals(defaults["qwen/qwen3.8-27b"].reasoning_levels, ["low", "high"]);
});

Deno.test("strict override application respects probed capabilities", () => {
  const gptOss = resolveModelChain("ventaxis")[0];
  const qwen = resolveModelChain("hexagon")[0];
  const high = { temperature: null, reasoningEffort: "high" as const, extraInstructions: "" };
  const medium = { ...high, reasoningEffort: "medium" as const };
  assertEquals(applyOverrides(qwen, medium, ["low", "high"]).reasoning_effort, "low", "medium is rejected by qwen, default stays");
  assertEquals(applyOverrides(qwen, high, ["low", "high"]).reasoning_effort, "high");
  assertEquals(applyOverrides(gptOss, medium, ["low", "high"]).reasoning_effort, "high", "probed caps drop medium, default stays");
  assertEquals("reasoning_effort" in applyOverrides(qwen, high, []), false);
});

// --- Probe -----------------------------------------------------------------

Deno.test("probeModelCapabilities detects accepted levels (low/high, no medium)", async () => {
  const seen: Record<string, unknown>[] = [];
  const fakeFetch = ((_input: string | URL | Request, init?: RequestInit) => {
    const body = JSON.parse(String(init?.body ?? "{}"));
    seen.push(body);
    if (body.reasoning_effort === "medium") return Promise.resolve(jsonResponse({ error: "bad request" }, 400));
    return Promise.resolve(jsonResponse({ choices: [{ message: { content: "pong" } }] }, 200));
  }) as typeof fetch;

  const cap = await probeModelCapabilities("qwen/qwen3.8-27b", {
    chatUrl: "https://api.groq.com/openai/v1/chat/completions",
    apiKey: "gsk_test",
    fetchImpl: fakeFetch,
  });
  assertEquals(cap, { reasoning_levels: ["low", "high"], available: true });
  assertEquals(seen.length, 4, "one baseline + one per level");
  assertEquals("reasoning_effort" in seen[0], false, "baseline has no reasoning_effort");
  assertEquals(seen[1].reasoning_effort, "low");
  assertEquals(seen[2].reasoning_effort, "medium");
  assertEquals(seen[3].reasoning_effort, "high");
});

Deno.test("probeModelCapabilities marks a missing model unavailable and never guesses on errors", async () => {
  const notFound = (() => Promise.resolve(jsonResponse({ error: "model_not_found" }, 404))) as typeof fetch;
  assertEquals(
    await probeModelCapabilities("gone/model", { chatUrl: "https://api.groq.com/openai/v1/chat/completions", apiKey: "gsk_test", fetchImpl: notFound }),
    { reasoning_levels: [], available: false },
  );
  const serverError = (() => Promise.resolve(jsonResponse({ error: "boom" }, 500))) as typeof fetch;
  assertEquals(
    await probeModelCapabilities("x/y", { chatUrl: "https://api.groq.com/openai/v1/chat/completions", apiKey: "gsk_test", fetchImpl: serverError }),
    null,
    "an inconclusive probe must not overwrite existing rows",
  );
});

Deno.test("runCapabilitiesProbe upserts probed rows and stamps the finished state", async () => {
  const upserted: Record<string, unknown>[] = [];
  let stateUpsert: Record<string, unknown> | null = null;
  const admin = {
    from(table: string) {
      return {
        upsert(rows: unknown, _opts?: unknown) {
          if (table === "ai_model_capabilities") upserted.push(...(rows as Record<string, unknown>[]));
          if (table === "ai_model_probe_state") stateUpsert = rows as Record<string, unknown>;
          return Promise.resolve({ error: null });
        },
      };
    },
  };
  const fakeFetch = ((_input: string | URL | Request, init?: RequestInit) => {
    const body = JSON.parse(String(init?.body ?? "{}"));
    const model = String(body.model ?? "");
    if (model.includes("llama-4")) {
      if (body.reasoning_effort) return Promise.resolve(jsonResponse({ error: "reasoning not supported" }, 400));
      return Promise.resolve(jsonResponse({ choices: [{ message: { content: "ok" } }] }, 200));
    }
    if (model.startsWith("qwen/") && body.reasoning_effort === "medium") {
      return Promise.resolve(jsonResponse({ error: "bad" }, 400));
    }
    return Promise.resolve(jsonResponse({ choices: [{ message: { content: "ok" } }] }, 200));
  }) as typeof fetch;

  const now = 2_000_000_000_000;
  const n = await runCapabilitiesProbe(admin, { fetchImpl: fakeFetch, now: () => now });
  assertEquals(n, 4, "all four chain models were probed");
  const byModel = Object.fromEntries(upserted.map((r) => [r.model, r]));
  assertEquals(byModel["openai/gpt-oss-120b"].reasoning_levels, ["low", "medium", "high"]);
  assertEquals(byModel["qwen/qwen3.8-27b"].reasoning_levels, ["low", "high"]);
  assertEquals(byModel["meta-llama/llama-4-scout-17b-16e-instruct"].reasoning_levels, []);
  assertEquals(byModel["meta-llama/llama-4-scout-17b-16e-instruct"].available, true);
  assertEquals(stateUpsert?.["last_finished_at"], new Date(now).toISOString());
});

// --- ai-models endpoint ----------------------------------------------------

Deno.test("ai-models returns 401 without a user JWT", async () => {
  const res = await handler(new Request("https://project.functions.supabase.co/ai-models", { method: "GET" }));
  assertEquals(res.status, 401);
});

Deno.test("ai-models serves the per-persona capability map to an authenticated user", async () => {
  globalThis.fetch = ((input: string | URL | Request) => {
    const url = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url;
    if (url.includes("/auth/v1/user")) return Promise.resolve(jsonResponse({ id: "user-1", aud: "authenticated" }, 200));
    if (url.includes("/rest/v1/ai_model_capabilities")) return Promise.resolve(jsonResponse([], 200));
    return Promise.resolve(jsonResponse({}, 200));
  }) as typeof fetch;
  try {
    const res = await handler(new Request("https://project.functions.supabase.co/ai-models", {
      method: "POST",
      headers: { authorization: "Bearer tok-user-1", "content-type": "application/json" },
      body: "{}",
    }));
    assertEquals(res.status, 200);
    const body = await res.json();
    assertEquals(body.ok, true);
    assertEquals(body.stale, true);
    assertEquals(body.personas.hexagon.reasoning_levels, ["low", "high"]);
    assertEquals(body.personas.ventaxis.reasoning_levels, ["low", "medium", "high"]);
    assertEquals(body.ttl_seconds, Math.floor(CAPABILITIES_TTL_MS / 1000));
  } finally {
    globalThis.fetch = originalFetch;
  }
});
