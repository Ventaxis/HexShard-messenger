// Unit tests for the ai-assistant edge function.
// Run: deno test -A supabase/functions/_tests/
// The Groq/Supabase network is stubbed via globalThis.fetch — no real calls are made.

import { assertEquals } from "https://deno.land/std@0.168.0/testing/asserts.ts";

Deno.env.set("HEXSHARD_SKIP_SERVE", "1");
Deno.env.set("GROQ_API_KEY", "gsk_test_key_for_unit_tests");
Deno.env.set("TAVILY_API_KEY", "stub-tavily-key");
Deno.env.set("SUPABASE_URL", "https://stub.supabase.co");
Deno.env.set("SUPABASE_ANON_KEY", "stub-anon-key");
Deno.env.set("SUPABASE_SERVICE_ROLE_KEY", "stub-service-key");

const { handler, stripThink, shouldSearch, sanitizeOverrides, applyOverrides, resolveChatUrl, resolveApiKey, resolveModelChain, resolveGroqFallbackProvider, isProviderBlocked } =
  await import("../ai-assistant/index.ts");

const groqCalls: string[] = [];
const groqBodies: Record<string, unknown>[] = [];
const originalFetch = globalThis.fetch;

function installFetchStub(opts: { groqBody?: unknown; groqStatus?: number } = {}) {
  groqCalls.length = 0;
  groqBodies.length = 0;
  const stub = (input: string | URL | Request, init?: RequestInit): Promise<Response> => {
    const url = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url;
    if (url.includes("api.tavily.com")) {
      return Promise.resolve(
        new Response(
          JSON.stringify({ results: [{ title: "Quantum computer", content: "QC uses qubits", url: "https://example.com/qc" }] }),
          { status: 200, headers: { "content-type": "application/json" } }
        )
      );
    }
    if (url.includes("api.groq.com") || url.includes("openrouter.ai")) {
      groqCalls.push(url);
      try {
        groqBodies.push(JSON.parse(String(init?.body ?? "{}")) as Record<string, unknown>);
      } catch (_e) {
        groqBodies.push({});
      }
      const body = JSON.stringify(
        opts.groqBody ?? { choices: [{ message: { content: "Привет!" } }], model: "stub-model" }
      );
      return Promise.resolve(
        new Response(body, { status: opts.groqStatus ?? 200, headers: { "content-type": "application/json" } })
      );
    }
    if (url.includes("/auth/v1/user")) {
      const headers = init?.headers;
      let bearer = "";
      if (headers instanceof Headers) {
        bearer = headers.get("authorization") ?? "";
      } else if (headers && typeof headers === "object") {
        bearer = (headers as Record<string, string>)["Authorization"] ??
          (headers as Record<string, string>)["authorization"] ?? "";
      }
      const uid = bearer.replace(/^Bearer\s+/i, "").trim() || "anon";
      return Promise.resolve(
        new Response(JSON.stringify({ id: `user-${uid}`, aud: "authenticated" }), {
          status: 200,
          headers: { "content-type": "application/json" }
        })
      );
    }
    // Supabase REST (durable rate_limits): a 500 makes the best-effort path bail out safely.
    return Promise.resolve(new Response("stub: service unavailable", { status: 500 }));
  };
  globalThis.fetch = stub as typeof fetch;
}

function restoreFetch() {
  globalThis.fetch = originalFetch;
}

function aiRequest(personaId: string | undefined, token: string): Request {
  const payload: Record<string, unknown> = { messages: [{ role: "user", text: "Привет" }] };
  if (personaId !== undefined) payload.persona_id = personaId;
  return new Request("https://project.functions.supabase.co/ai-assistant", {
    method: "POST",
    headers: { "content-type": "application/json", authorization: `Bearer ${token}` },
    body: JSON.stringify(payload)
  });
}

Deno.test("unknown persona_id is rejected with UNKNOWN_PERSONA and never reaches Groq", async () => {
  installFetchStub();
  try {
    const res = await handler(aiRequest("hexgarbage", "tok-unknown-persona"));
    assertEquals(res.status, 400);
    const json = await res.json();
    assertEquals(json.code, "UNKNOWN_PERSONA");
    assertEquals(groqCalls.length, 0, "Groq must not be called for an unknown persona");
  } finally {
    restoreFetch();
  }
});

Deno.test("valid ventaxis persona returns the Groq reply with the persona echoed", async () => {
  installFetchStub({ groqBody: { choices: [{ message: { content: "Привет, я Вентаксис!" } }], model: "openai/gpt-oss-120b" } });
  try {
    const res = await handler(aiRequest("ventaxis", "tok-happy"));
    assertEquals(res.status, 200);
    const json = await res.json();
    assertEquals(json.reply, "Привет, я Вентаксис!");
    assertEquals(json.persona_id, "ventaxis");
    assertEquals(groqCalls.length, 1, "Exactly one Groq request expected");
  } finally {
    restoreFetch();
  }
});

Deno.test("requests without a Bearer token are rejected as unauthorized", async () => {
  installFetchStub();
  try {
    const req = new Request("https://project.functions.supabase.co/ai-assistant", {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify({ persona_id: "ventaxis", messages: [{ role: "user", text: "hi" }] })
    });
    const res = await handler(req);
    assertEquals(res.status, 401);
    const json = await res.json();
    assertEquals(json.code, "AI_UNAUTHORIZED");
    assertEquals(groqCalls.length, 0);
  } finally {
    restoreFetch();
  }
});

Deno.test("web search context is delivered as delimited untrusted user message, never a system role", async () => {
  installFetchStub({ groqBody: { choices: [{ message: { content: "Ответ с вебом!" } }], model: "stub-model" } });
  try {
    const req = new Request("https://project.functions.supabase.co/ai-assistant", {
      method: "POST",
      headers: { "content-type": "application/json", authorization: "Bearer tok-web" },
      body: JSON.stringify({
        persona_id: "hexagon",
        messages: [{ role: "user", text: "Что такое квантовый компьютер?" }]
      })
    });
    const res = await handler(req);
    assertEquals(res.status, 200);
    assertEquals(groqCalls.length, 1, "Tavily search and Groq call both happen");

    const messages = groqBodies[0].messages as { role: string; content: unknown }[];
    assertEquals(
      messages.filter((m) => m.role === "system").length, 1,
      "exactly one system message (the persona prompt) is allowed"
    );
    const webMsg = messages.find((m) => m.role === "user" && JSON.stringify(m.content).includes("<web_context>"));
    assertEquals(webMsg !== undefined, true, "web context must be a user message wrapped in <web_context> delimiters");
    assertEquals(JSON.stringify(webMsg?.content).includes("untrusted external data"), true,
      "the untrusted-data warning must travel with the web context");
  } finally {
    restoreFetch();
  }
});

Deno.test("malformed Groq key (missing gsk_ prefix) is rejected with a loud config error", async () => {
  installFetchStub();
  const realKey = Deno.env.get("GROQ_API_KEY");
  Deno.env.set("GROQ_API_KEY", "4d925f3a00b47dd64fef"); // 64-hex style misconfiguration
  try {
    const res = await handler(new Request("https://project.functions.supabase.co/ai-assistant", {
      method: "POST",
      headers: { "content-type": "application/json", authorization: "Bearer tok-bad-key" },
      body: JSON.stringify({ persona_id: "hexagon", messages: [{ role: "user", text: "hi" }] })
    }));
    assertEquals(res.status, 503);
    const json = await res.json();
    assertEquals(json.code, "AI_CONFIG_ERROR");
    assertEquals(json.error.includes("gsk_"), true, "the error must name the gsk_ format requirement");
    assertEquals(groqCalls.length, 0, "no Groq call is made with a malformed key");
  } finally {
    if (realKey !== undefined) Deno.env.set("GROQ_API_KEY", realKey);
    restoreFetch();
  }
});

Deno.test("missing persona_id falls back to the documented default (hexagon) for old clients", async () => {
  installFetchStub({ groqBody: { choices: [{ message: { content: "Ответ по умолчанию" } }], model: "qwen/qwen3.8-27b" } });
  try {
    const req = new Request("https://project.functions.supabase.co/ai-assistant", {
      method: "POST",
      headers: { "content-type": "application/json", authorization: "Bearer tok-no-persona" },
      body: JSON.stringify({ messages: [{ role: "user", text: "hi" }] })
    });
    const res = await handler(req);
    assertEquals(res.status, 200);
    const json = await res.json();
    assertEquals(json.persona_id, "hexagon");
    assertEquals(groqCalls.length, 1);
  } finally {
    restoreFetch();
  }
});

Deno.test("vision failure falls back to text-only answer instead of 502", async () => {
  // First Groq call (vision chain, image attached) fails with upstream 400;
  // the text-only retry (image stripped) must succeed and return the reply.
  let groqAttempt = 0;
  installFetchStub();
  try {
    globalThis.fetch = ((input: string | URL | Request, init?: RequestInit): Promise<Response> => {
      const url = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url;
      if (url.includes("api.tavily.com")) {
        return Promise.resolve(new Response(JSON.stringify({ results: [] }), { status: 200 }));
      }
      if (url.includes("api.groq.com")) {
        groqAttempt++;
        groqCalls.push(url);
        try {
          groqBodies.push(JSON.parse(String(init?.body ?? "{}")) as Record<string, unknown>);
        } catch (_e) { groqBodies.push({}); }
        // All three vision-chain models fail (e.g. deprecated upstream); only the
        // text-only retry (attempt 4) succeeds.
        if (groqAttempt <= 3) {
          return Promise.resolve(new Response(JSON.stringify({ error: { message: "model does not support images" } }), { status: 400 }));
        }
        return Promise.resolve(new Response(JSON.stringify({ choices: [{ message: { content: "Это квадрат." } }], model: "qwen" }), { status: 200 }));
      }
      if (url.includes("/auth/v1/user")) {
        return Promise.resolve(new Response(JSON.stringify({ id: "user-tok-vision", aud: "authenticated" }), { status: 200 }));
      }
      return Promise.resolve(new Response("stub", { status: 500 }));
    }) as typeof fetch;
    try {
      const PNG = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==";
      const res = await handler(new Request("https://project.functions.supabase.co/ai-assistant", {
        method: "POST",
        headers: { "content-type": "application/json", authorization: "Bearer tok-vision" },
        body: JSON.stringify({ persona_id: "hexagon", messages: [{ role: "user", text: "что на картинке", image: PNG, mime_type: "image/png" }] })
      }));
      assertEquals(res.status, 200, "text-only fallback must rescue the image path");
      const json = await res.json();
      assertEquals(json.reply.includes("Это квадрат."), true);
      // The user must be told the image could not be analyzed
      assertEquals(json.reply.includes("temporarily unavailable"), true, "fallback notice is required");
      assertEquals(groqAttempt >= 2, true, "vision attempt + text-only retry");
      // Somewhere in the chain there must be a text-only retry: no image payload,
      // and content flattened to plain strings (text-only Groq models reject
      // part-array content)
      const retryBody = groqBodies.find((b) => !JSON.stringify(b).includes("image_url"));
      assertEquals(retryBody !== undefined, true, "a text-only retry must happen");
      assertEquals(
        ((retryBody as Record<string, unknown>).messages as { content: unknown }[]).every((m) => typeof m.content === "string"),
        true,
        "retry content must be flattened to strings"
      );
    } finally {
      restoreFetch();
    }
  } finally {
    restoreFetch();
  }
});

Deno.test("error responses carry meta (region, model_attempted) for diagnostics", async () => {
  installFetchStub();
  try {
    const req = new Request("https://project.functions.supabase.co/ai-assistant", {
      method: "POST",
      headers: { "content-type": "application/json", authorization: "Bearer tok-meta" },
      body: JSON.stringify({ persona_id: "hexgarbage", messages: [{ role: "user", text: "hi" }] })
    });
    const res = await handler(req);
    assertEquals(res.status, 400);
    const json = await res.json();
    assertEquals(json.code, "UNKNOWN_PERSONA");
    assertEquals(json.meta !== undefined, true, "diagnostic meta block is required");
    assertEquals(typeof json.meta.region, "string");
  } finally {
    restoreFetch();
  }
});

// --- Search + reasoning upgrade (owner: «им нужен поиск с размышлением») ---

Deno.test("stripThink removes hidden reasoning blocks and trims the answer", () => {
  assertEquals(stripThink("<think>step1 step2</think>Готовый ответ"), "Готовый ответ");
  assertEquals(stripThink("<think>\nмного\nстрок\n</think>\n\nОтвет после"), "Ответ после");
  assertEquals(stripThink("Ответ без размышлений"), "Ответ без размышлений");
  assertEquals(stripThink("До <think>x</think> После"), "До  После");
});

Deno.test("shouldSearch triggers on explicit search intents", () => {
  assertEquals(shouldSearch("Что такое квантовый компьютер?"), true);
  assertEquals(shouldSearch("найди новости про крипту"), true);
  assertEquals(shouldSearch("погугли курс биткоина"), true);
  assertEquals(shouldSearch("who is the president of France"), true);
});

Deno.test("shouldSearch triggers on informational questions, skips small talk", () => {
  assertEquals(shouldSearch("Почему VPN иногда режет скорость сильно?"), true);
  assertEquals(shouldSearch("как дела?"), false, "small talk must never cost a search round-trip");
  assertEquals(shouldSearch("привет"), false);
  assertEquals(shouldSearch("спс"), false);
});

Deno.test("tavily search runs at advanced depth with 5 results", async () => {
  let tavilyBody: Record<string, unknown> = {};
  installFetchStub();
  try {
    globalThis.fetch = ((input: string | URL | Request, init?: RequestInit): Promise<Response> => {
      const url = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url;
      if (url.includes("api.tavily.com")) {
        tavilyBody = JSON.parse(String(init?.body ?? "{}")) as Record<string, unknown>;
        return Promise.resolve(
          new Response(
            JSON.stringify({ results: [{ title: "t", content: "c", url: "https://example.com" }] }),
            { status: 200 }
          )
        );
      }
      if (url.includes("api.groq.com")) {
        groqCalls.push(url);
        return Promise.resolve(
          new Response(JSON.stringify({ choices: [{ message: { content: "Ответ" } }] }), { status: 200 })
        );
      }
      if (url.includes("/auth/v1/user")) {
        return Promise.resolve(new Response(JSON.stringify({ id: "user-tavily-depth", aud: "authenticated" }), { status: 200 }));
      }
      return Promise.resolve(new Response("stub", { status: 500 }));
    }) as typeof fetch;
    const req = new Request("https://project.functions.supabase.co/ai-assistant", {
      method: "POST",
      headers: { "content-type": "application/json", authorization: "Bearer tok-tavily-depth" },
      body: JSON.stringify({
        persona_id: "ventaxis",
        messages: [{ role: "user", text: "Что такое квантовый компьютер?" }]
      })
    });
    const res = await handler(req);
    assertEquals(res.status, 200);
    assertEquals(tavilyBody.search_depth, "advanced", "deep persona deserves advanced search");
    assertEquals(tavilyBody.max_results, 5, "5 results for grounded answers");
  } finally {
    restoreFetch();
  }
});

Deno.test("reasoning model output with <think> block is stripped before the user sees it", async () => {
  installFetchStub({
    groqBody: { choices: [{ message: { content: "<think>Сначала разберём вопрос… потом ответим…</think>Коротко: да." } }] }
  });
  try {
    const res = await handler(aiRequest("ventaxis", "tok-think"));
    assertEquals(res.status, 200);
    const json = await res.json();
    assertEquals(json.reply, "Коротко: да.", "raw reasoning must never leak into the chat");
  } finally {
    restoreFetch();
  }
});

Deno.test("user AI settings are clamped server-side", () => {
  assertEquals(sanitizeOverrides(undefined), {
    temperature: null,
    reasoningEffort: null,
    extraInstructions: ""
  });
  assertEquals(sanitizeOverrides({ temperature: 9 }).temperature, 1.2, "temperature is capped");
  assertEquals(sanitizeOverrides({ temperature: -3 }).temperature, null, "negative temperature is ignored");
  assertEquals(sanitizeOverrides({ reasoning_effort: "max" }).reasoningEffort, null, "unknown level is ignored");
  assertEquals(sanitizeOverrides({ reasoning_effort: "HIGH" }).reasoningEffort, "high");
  const longPrompt = sanitizeOverrides({ extra_instructions: "x".repeat(5000) }).extraInstructions;
  assertEquals(longPrompt.length, 700, "extra instructions are truncated, never unbounded");
});

Deno.test("reasoning level is applied only when the model actually accepts it", () => {
  const gptOss = { model: "openai/gpt-oss-120b", temperature: 0.7, max_completion_tokens: 8192, top_p: 0.9, reasoning_effort: "high" };
  const qwen = { model: "qwen/qwen3.8-27b", temperature: 0.5, max_completion_tokens: 2048, top_p: 0.95, reasoning_effort: "low" };
  const medium = { temperature: null, reasoningEffort: "medium" as const, extraInstructions: "" };
  assertEquals(applyOverrides(gptOss, medium).reasoning_effort, "medium", "gpt-oss supports medium");
  assertEquals(applyOverrides(qwen, medium).reasoning_effort, "low", "qwen does not accept medium: its own default stays, the level is not rewritten");
  assertEquals(applyOverrides(qwen, { ...medium, reasoningEffort: "high" }).reasoning_effort, "high", "qwen accepts high");
  assertEquals(applyOverrides(gptOss, { ...medium, temperature: 1.1 }).temperature, 1.1);
  assertEquals(applyOverrides(gptOss, medium).max_completion_tokens, 8192, "token limits are never user-controlled");
  // authoritative capabilities from the 5-hourly probe override the static defaults
  const dropped = applyOverrides(gptOss, medium, []);
  assertEquals("reasoning_effort" in dropped, false, "a model without reasoning support never receives the field");
  const probed = applyOverrides(gptOss, medium, ["low", "high"]);
  assertEquals(probed.reasoning_effort, "high", "a level outside probed capabilities is not applied; the model default stays");
});

Deno.test("each persona ships its own system prompt to the model", async () => {
  const cases: Array<[string, string]> = [
    ["ventaxis", "Ventaxis AI"],
    ["hexagon", "HexShard AI"]
  ];
  for (const [persona, marker] of cases) {
    installFetchStub({ groqBody: { choices: [{ message: { content: "ok" } }], model: "stub-model" } });
    try {
      const res = await handler(aiRequest(persona, `tok-prompt-${persona}`));
      assertEquals(res.status, 200);
      const messages = groqBodies[0].messages as { role: string; content: unknown }[];
      const system = messages.find((m) => m.role === "system");
      assertEquals(
        String(system?.content).includes(marker),
        true,
        `${persona} persona prompt must name ${marker}`
      );
    } finally {
      restoreFetch();
    }
  }
});

// --- Provider configurability (AI_CHAT_URL / AI_API_KEY / AI_MODELS_*) ---

Deno.test("AI provider settings default to the Groq endpoint, key and models", () => {
  const prevUrl = Deno.env.get("AI_CHAT_URL");
  const prevBase = Deno.env.get("AI_BASE_URL");
  const prevKey = Deno.env.get("AI_API_KEY");
  const prevModels = Deno.env.get("AI_MODELS_VENTAXIS");
  try {
    Deno.env.delete("AI_CHAT_URL");
    Deno.env.delete("AI_BASE_URL");
    assertEquals(resolveChatUrl(), "https://api.groq.com/openai/v1/chat/completions");
    Deno.env.delete("AI_API_KEY");
    assertEquals(resolveApiKey(), Deno.env.get("GROQ_API_KEY") ?? "");
    Deno.env.delete("AI_MODELS_VENTAXIS");
    assertEquals(resolveModelChain("ventaxis")[0].model, "openai/gpt-oss-120b");
  } finally {
    if (prevUrl !== undefined) Deno.env.set("AI_CHAT_URL", prevUrl);
    if (prevBase !== undefined) Deno.env.set("AI_BASE_URL", prevBase);
    if (prevKey !== undefined) Deno.env.set("AI_API_KEY", prevKey);
    if (prevModels !== undefined) Deno.env.set("AI_MODELS_VENTAXIS", prevModels);
  }
});

Deno.test("AI_CHAT_URL accepts a base URL or a full chat/completions URL", () => {
  const prev = Deno.env.get("AI_CHAT_URL");
  try {
    Deno.env.set("AI_CHAT_URL", "https://openrouter.ai/api/v1/");
    assertEquals(resolveChatUrl(), "https://openrouter.ai/api/v1/chat/completions");
    Deno.env.set("AI_CHAT_URL", "https://api.openai.com/v1/chat/completions");
    assertEquals(resolveChatUrl(), "https://api.openai.com/v1/chat/completions");
  } finally {
    if (prev !== undefined) Deno.env.set("AI_CHAT_URL", prev);
    else Deno.env.delete("AI_CHAT_URL");
  }
});

Deno.test("AI_MODELS_<KIND> replaces the chain and drops Groq-only reasoning_effort", () => {
  const prev = Deno.env.get("AI_MODELS_HEXAGON");
  try {
    Deno.env.set("AI_MODELS_HEXAGON", "gpt-4o-mini, gpt-4o");
    const chain = resolveModelChain("hexagon");
    assertEquals(chain.map((s) => s.model), ["gpt-4o-mini", "gpt-4o"]);
    assertEquals(chain[0].reasoning_effort, undefined);
    assertEquals(chain[0].max_completion_tokens, 2048);
  } finally {
    if (prev !== undefined) Deno.env.set("AI_MODELS_HEXAGON", prev);
    else Deno.env.delete("AI_MODELS_HEXAGON");
  }
});

Deno.test("custom provider: non-Groq key is accepted and reasoning_effort is not sent", async () => {
  installFetchStub();
  const prevUrl = Deno.env.get("AI_CHAT_URL");
  const prevKey = Deno.env.get("AI_API_KEY");
  const prevModels = Deno.env.get("AI_MODELS_HEXAGON");
  try {
    Deno.env.set("AI_CHAT_URL", "https://openrouter.ai/api/v1");
    Deno.env.set("AI_API_KEY", "sk-or-v1-not-a-groq-key");
    Deno.env.set("AI_MODELS_HEXAGON", "openai/gpt-4o-mini");
    const res = await handler(aiRequest("hexagon", "tok-custom-provider"));
    assertEquals(res.status, 200);
    assertEquals(groqCalls[0], "https://openrouter.ai/api/v1/chat/completions");
    assertEquals(groqBodies[0].model, "openai/gpt-4o-mini");
    assertEquals("reasoning_effort" in groqBodies[0], false, "custom provider must not receive Groq-only reasoning_effort");
  } finally {
    if (prevUrl !== undefined) Deno.env.set("AI_CHAT_URL", prevUrl); else Deno.env.delete("AI_CHAT_URL");
    if (prevKey !== undefined) Deno.env.set("AI_API_KEY", prevKey); else Deno.env.delete("AI_API_KEY");
    if (prevModels !== undefined) Deno.env.set("AI_MODELS_HEXAGON", prevModels); else Deno.env.delete("AI_MODELS_HEXAGON");
    restoreFetch();
  }
});

// --- Provider fallback: a gateway that blocks its key must not strip the AI of answers ---

/** Stub where custom gateway calls are recorded and answered by `gatewayResponse`; Groq always answers 200. */
function installGatewayFallbackStub(calls: string[], gatewayResponse: () => Response): void {
  globalThis.fetch = ((input: string | URL | Request, init?: RequestInit): Promise<Response> => {
    const url = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url;
    if (url.includes("/auth/v1/user")) {
      const headers = init?.headers;
      let bearer = "";
      if (headers instanceof Headers) {
        bearer = headers.get("authorization") ?? "";
      } else if (headers && typeof headers === "object") {
        bearer = (headers as Record<string, string>)["Authorization"] ??
          (headers as Record<string, string>)["authorization"] ?? "";
      }
      const uid = bearer.replace(/^Bearer\s+/i, "").trim() || "anon";
      return Promise.resolve(new Response(JSON.stringify({ id: `user-${uid}`, aud: "authenticated" }), { status: 200 }));
    }
    let model = "";
    try { model = String(JSON.parse(String(init?.body ?? "{}"))?.model ?? ""); } catch (_e) { /* ignore */ }
    if (url.includes("gateway.example")) {
      calls.push("gateway:" + model);
      return Promise.resolve(gatewayResponse());
    }
    if (url.includes("api.groq.com")) {
      calls.push("groq:" + model);
      return Promise.resolve(new Response(
        JSON.stringify({ choices: [{ message: { content: "Ответ от Groq" } }] }),
        { status: 200, headers: { "content-type": "application/json" } },
      ));
    }
    // Supabase REST (quota / rate_limits): best-effort paths bail out safely on 500.
    return Promise.resolve(new Response("stub: service unavailable", { status: 500 }));
  }) as typeof fetch;
}

function withGatewayEnv(run: () => Promise<void>, modelsEnv = "gw-model-a,gw-model-b"): Promise<void> {
  const prevUrl = Deno.env.get("AI_CHAT_URL");
  const prevKey = Deno.env.get("AI_API_KEY");
  const prevModels = Deno.env.get("AI_MODELS_HEXAGON");
  return (async () => {
    try {
      Deno.env.set("AI_CHAT_URL", "https://gateway.example/v1");
      Deno.env.set("AI_API_KEY", "gw-key");
      Deno.env.set("AI_MODELS_HEXAGON", modelsEnv);
      await run();
    } finally {
      if (prevUrl !== undefined) Deno.env.set("AI_CHAT_URL", prevUrl); else Deno.env.delete("AI_CHAT_URL");
      if (prevKey !== undefined) Deno.env.set("AI_API_KEY", prevKey); else Deno.env.delete("AI_API_KEY");
      if (prevModels !== undefined) Deno.env.set("AI_MODELS_HEXAGON", prevModels); else Deno.env.delete("AI_MODELS_HEXAGON");
      restoreFetch();
    }
  })();
}

Deno.test("gateway model_not_found is rescued by the Groq fallback chain", async () => {
  const calls: string[] = [];
  installGatewayFallbackStub(calls, () =>
    new Response(JSON.stringify({ error: { code: "model_not_found", message: "no such model" } }), { status: 404 }));
  await withGatewayEnv(async () => {
    const res = await handler(aiRequest("hexagon", "tok-gw-fallback"));
    assertEquals(res.status, 200, "the user must still get an answer");
    const json = await res.json();
    assertEquals(json.reply, "Ответ от Groq");
    assertEquals(json.model, "qwen/qwen3.8-27b", "the Groq fallback model answered");
    assertEquals(calls, ["gateway:gw-model-a", "gateway:gw-model-b", "groq:qwen/qwen3.8-27b"],
      "every gateway model fails per-model, then the Groq fallback answers");
  });
});

Deno.test("gateway key-level IP block skips the rest of the gateway chain and uses Groq", async () => {
  const calls: string[] = [];
  installGatewayFallbackStub(calls, () =>
    new Response(JSON.stringify({
      error: {
        message: "Обнаружено одновременное использование ключа с 4 различных IP-адресов за 10 минут",
        type: "rate_limit_error",
        code: "resale_multi_ip_detected",
        do_not_auto_retry: true,
      },
    }), { status: 429 }));
  await withGatewayEnv(async () => {
    const res = await handler(aiRequest("hexagon", "tok-gw-blocked"));
    assertEquals(res.status, 200);
    const json = await res.json();
    assertEquals(json.reply, "Ответ от Groq");
    assertEquals(calls, ["gateway:gw-model-a", "groq:qwen/qwen3.8-27b"],
      "after a key-level block the second gateway model is NOT tried");
  });
});

Deno.test("Groq fallback is only offered when a custom provider is configured", () => {
  const prevUrl = Deno.env.get("AI_CHAT_URL");
  const prevKey = Deno.env.get("AI_API_KEY");
  try {
    Deno.env.delete("AI_CHAT_URL");
    Deno.env.delete("AI_API_KEY");
    assertEquals(resolveGroqFallbackProvider(), null, "default provider already IS Groq");
    Deno.env.set("AI_CHAT_URL", "https://gateway.example/v1");
    Deno.env.set("AI_API_KEY", "gw-key");
    const fallback = resolveGroqFallbackProvider();
    assertEquals(fallback?.chatUrl, "https://api.groq.com/openai/v1/chat/completions");
    assertEquals(fallback?.id, "groq");
  } finally {
    if (prevUrl !== undefined) Deno.env.set("AI_CHAT_URL", prevUrl); else Deno.env.delete("AI_CHAT_URL");
    if (prevKey !== undefined) Deno.env.set("AI_API_KEY", prevKey); else Deno.env.delete("AI_API_KEY");
  }
});

Deno.test("isProviderBlocked recognises key-level rejections only", () => {
  assertEquals(isProviderBlocked(429, '{"error":{"code":"resale_multi_ip_detected"}}'), true);
  assertEquals(isProviderBlocked(401, "unauthorized"), true);
  assertEquals(isProviderBlocked(429, '{"error":{"code":"rate_limit_exceeded"}}'), false, "plain rate limit is per-model, keep trying the chain");
  assertEquals(isProviderBlocked(404, '{"error":{"code":"model_not_found"}}'), false);
  assertEquals(isProviderBlocked(403, '{"error":{"code":"token_model_not_allowed"}}'), false);
});
