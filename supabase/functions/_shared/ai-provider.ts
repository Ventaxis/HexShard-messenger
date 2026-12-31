// Shared AI provider configuration + reasoning-capability model.
//
// One source of truth for both edge functions:
//   - ai-assistant: uses the configured provider to answer chat requests and
//     applies per-model reasoning levels;
//   - ai-models:    exposes the model → reasoning-levels map to the app and
//     refreshes it every 5 hours by probing the provider.
//
// Provider selection is env-driven (Supabase secrets, re-read per request):
//   AI_CHAT_URL  — full .../chat/completions URL or a base such as https://openrouter.ai/api/v1
//   AI_API_KEY   — provider key (falls back to GROQ_API_KEY)
//   AI_MODELS_VENTAXIS / AI_MODELS_HEXAGON / AI_MODELS_VISION — comma-separated chains
//   AI_SEND_REASONING_EFFORT=1|0 — force-enable/disable reasoning_effort for custom providers

export const DEFAULT_AI_CHAT_URL = "https://api.groq.com/openai/v1/chat/completions";

/** OpenAI-compatible chat-completions endpoint (AI_CHAT_URL / AI_BASE_URL, default Groq). */
export function resolveChatUrl(): string {
  const raw = (Deno.env.get("AI_CHAT_URL") ?? Deno.env.get("AI_BASE_URL") ?? "").trim();
  if (!raw) return DEFAULT_AI_CHAT_URL;
  const trimmed = raw.replace(/\/+$/, "");
  return /\/chat\/completions$/i.test(trimmed) ? trimmed : `${trimmed}/chat/completions`;
}

/** Provider API key: AI_API_KEY first, legacy GROQ_API_KEY as fallback. */
export function resolveApiKey(): string {
  return (Deno.env.get("AI_API_KEY") ?? Deno.env.get("GROQ_API_KEY") ?? "").trim();
}

export function isGroqEndpoint(url: string): boolean {
  try {
    return new URL(url).hostname === "api.groq.com";
  } catch (_e) {
    return false;
  }
}

// ---------------------------------------------------------------------------
// Provider endpoints: the configured provider (AI_CHAT_URL / AI_API_KEY) and
// the Groq backup used when that provider rejects the request at key level.
// ---------------------------------------------------------------------------

export interface ProviderEndpoint {
  id: "primary" | "groq";
  chatUrl: string;
  apiKey: string;
}

/** The provider explicitly configured through AI_CHAT_URL / AI_API_KEY (Groq by default). */
export function resolvePrimaryProvider(): ProviderEndpoint {
  return { id: "primary", chatUrl: resolveChatUrl(), apiKey: resolveApiKey() };
}

/**
 * Groq fallback for a third-party gateway (AI_CHAT_URL / AI_API_KEY set to
 * something other than Groq): a gateway rate-limit or key rejection must never
 * leave the user without an answer while the Groq key is healthy.
 * Absent when the primary already IS Groq or no separate Groq key exists.
 */
export function resolveGroqFallbackProvider(): ProviderEndpoint | null {
  const primary = resolvePrimaryProvider();
  if (isGroqEndpoint(primary.chatUrl)) return null;
  const key = (Deno.env.get("GROQ_API_KEY") ?? "").trim();
  if (!key || key === primary.apiKey) return null;
  return { id: "groq", chatUrl: DEFAULT_AI_CHAT_URL, apiKey: key };
}

// ---------------------------------------------------------------------------
// Model routing: per-persona parameters with a fallback chain (primary first).
// Temperature 2.0 previously flattened both personas into a bland average AND
// produced garbage tokens like <bf4> — creative writing needs ~0.7 here.
// ---------------------------------------------------------------------------

export interface ModelSpec {
  model: string;
  temperature: number;
  max_completion_tokens: number;
  top_p: number;
  reasoning_effort?: string;
  /**
   * Reasoning levels this model is known to accept ("low" | "medium" | "high").
   * Empty/absent = no reasoning_effort is sent for the model. The live map in
   * public.ai_model_capabilities (refreshed by the 5-hourly probe) overrides it.
   */
  reasoning_levels?: string[];
}

export const REASONING_LEVELS = ["low", "medium", "high"] as const;

/**
 * Static fallback for known model families. It only reflects the default
 * provider (Groq); custom models start with no levels until the probe confirms
 * them, so the app never offers a level the model did not accept.
 */
export function defaultReasoningLevels(model: string): string[] {
  const m = String(model ?? "").trim().toLowerCase();
  if (!m) return [];
  if (m.startsWith("openai/gpt-oss")) return ["low", "medium", "high"];
  if (m.startsWith("qwen/") || m.includes("qwen3")) return ["low", "high"];
  // vision-only llama models do not accept reasoning_effort
  if (m.startsWith("meta-llama/llama-4") || m.includes("llama-4")) return [];
  return [];
}

export const DEFAULT_MODEL_CHAINS: Record<string, ModelSpec[]> = {
  ventaxis: [
    // «поиск с размышлением»: the deep persona reasons at HIGH effort — slower
    // but materially smarter on technical and analytical questions.
    {
      model: "openai/gpt-oss-120b",
      temperature: 0.7,
      max_completion_tokens: 8192,
      top_p: 0.9,
      reasoning_effort: "high",
      reasoning_levels: ["low", "medium", "high"],
    },
    {
      model: "qwen/qwen3.8-27b",
      temperature: 0.8,
      max_completion_tokens: 4096,
      top_p: 0.95,
      reasoning_effort: "low",
      reasoning_levels: ["low", "high"],
    },
  ],
  hexagon: [
    {
      model: "qwen/qwen3.8-27b",
      temperature: 0.5,
      max_completion_tokens: 2048,
      top_p: 0.95,
      reasoning_effort: "low",
      reasoning_levels: ["low", "high"],
    },
    {
      model: "openai/gpt-oss-120b",
      temperature: 0.7,
      max_completion_tokens: 4096,
      top_p: 0.9,
      reasoning_effort: "low",
      reasoning_levels: ["low", "medium", "high"],
    },
  ],
  vision: [
    {
      model: "meta-llama/llama-4-scout-17b-16e-instruct",
      temperature: 0.5,
      max_completion_tokens: 2048,
      top_p: 0.95,
      reasoning_levels: [],
    },
    {
      model: "meta-llama/llama-4-maverick-17b-128e-instruct",
      temperature: 0.5,
      max_completion_tokens: 2048,
      top_p: 0.95,
      reasoning_levels: [],
    },
    // vision models unavailable -> graceful text-only answer from the primary model
    {
      model: "qwen/qwen3.8-27b",
      temperature: 0.6,
      max_completion_tokens: 2048,
      top_p: 0.95,
      reasoning_effort: "low",
      reasoning_levels: ["low", "high"],
    },
  ],
};

/**
 * Groq models for the fallback chain. Only models present in the live Groq
 * catalogue are listed. Groq retired its vision models, so the vision fallback
 * is empty: image turns degrade to the text-only retry pass on Groq instead.
 */
export const GROQ_FALLBACK_CHAINS: Record<string, ModelSpec[]> = {
  ventaxis: DEFAULT_MODEL_CHAINS.ventaxis,
  hexagon: DEFAULT_MODEL_CHAINS.hexagon,
  vision: [],
};

/**
 * Effective fallback chain for a persona/vision kind. AI_MODELS_<KIND>
 * (comma-separated, primary first) replaces the model names while keeping the
 * default sampling parameters of that chain. Unknown models get no
 * reasoning_levels until the capability probe confirms them.
 */
export function resolveModelChain(kind: string): ModelSpec[] {
  const defaults = DEFAULT_MODEL_CHAINS[kind] ?? DEFAULT_MODEL_CHAINS.hexagon;
  const raw = (Deno.env.get(`AI_MODELS_${kind.toUpperCase()}`) ?? "").trim();
  if (!raw) return defaults;
  const names = raw
    .split(",")
    .map((s) => s.trim())
    .filter((s) => s.length > 0 && s.length <= 200)
    .slice(0, 6);
  if (names.length === 0) return defaults;
  const template = defaults[0];
  return names.map((model) => {
    const known = defaults.find((d) => d.model === model);
    if (known) return { ...known };
    return {
      model,
      temperature: template.temperature,
      max_completion_tokens: template.max_completion_tokens,
      top_p: template.top_p,
      reasoning_levels: defaultReasoningLevels(model),
    };
  });
}

// Per-user tuning sent by the app. It can adjust style and depth, never model
// choice, identity or limits: every field is clamped here, server-side.
export interface AiOverrides {
  temperature: number | null;
  reasoningEffort: "low" | "medium" | "high" | null;
  extraInstructions: string;
}

const ALLOWED_REASONING = ["low", "medium", "high"];
export const MAX_EXTRA_INSTRUCTIONS = 700;

export function sanitizeOverrides(raw: any): AiOverrides {
  const out: AiOverrides = { temperature: null, reasoningEffort: null, extraInstructions: "" };
  if (!raw || typeof raw !== "object") return out;
  const t = Number(raw.temperature);
  if (Number.isFinite(t) && t >= 0) out.temperature = Math.min(1.2, t);
  const r = String(raw.reasoning_effort ?? "").toLowerCase().trim();
  if (ALLOWED_REASONING.includes(r)) out.reasoningEffort = r as AiOverrides["reasoningEffort"];
  const extra = typeof raw.extra_instructions === "string" ? raw.extra_instructions.trim() : "";
  if (extra) out.extraInstructions = extra.slice(0, MAX_EXTRA_INSTRUCTIONS);
  return out;
}

/**
 * Applies the user's tuning strictly against the levels the model accepts.
 *
 * A level the model does not support is NOT silently translated into another
 * one (the old medium→high rewrite): the model keeps its own default. When
 * authoritative capabilities are passed and contain no levels at all, any
 * default reasoning_effort is dropped so a non-reasoning model never receives
 * the field.
 */
export function applyOverrides(spec: ModelSpec, o: AiOverrides, availableLevels?: string[]): ModelSpec {
  const tuned: ModelSpec = { ...spec };
  if (o.temperature !== null) tuned.temperature = o.temperature;
  const levels = availableLevels ?? spec.reasoning_levels ?? defaultReasoningLevels(spec.model);
  if (availableLevels !== undefined && levels.length === 0) {
    delete tuned.reasoning_effort;
    return tuned;
  }
  if (o.reasoningEffort && levels.includes(o.reasoningEffort)) {
    tuned.reasoning_effort = o.reasoningEffort;
  }
  return tuned;
}

// ---------------------------------------------------------------------------
// Reasoning capabilities (public.ai_model_capabilities)
// ---------------------------------------------------------------------------

/** The capability map is refreshed at most once per 5 hours. */
export const CAPABILITIES_TTL_MS = 5 * 60 * 60 * 1000;

export interface ModelCapability {
  reasoning_levels: string[];
  available: boolean;
  probed_at?: string | null;
  provider_url?: string | null;
  probe_error?: string | null;
}

export type CapabilitiesMap = Record<string, ModelCapability>;

export function normalizeLevels(raw: unknown): string[] {
  if (!Array.isArray(raw)) return [];
  const out: string[] = [];
  for (const item of raw) {
    const s = String(item ?? "").trim().toLowerCase();
    if ((REASONING_LEVELS as readonly string[]).includes(s) && !out.includes(s)) out.push(s);
  }
  return out;
}

/** Live capabilities first, then the static fallback for known model families. */
export function levelsForModel(map: CapabilitiesMap, model: string): string[] {
  const cap = map[model];
  if (cap && Array.isArray(cap.reasoning_levels)) return cap.reasoning_levels.slice();
  return defaultReasoningLevels(model);
}

export function capabilitiesFromDefaults(): CapabilitiesMap {
  const models = new Set<string>();
  for (const kind of ["ventaxis", "hexagon", "vision"]) {
    for (const spec of resolveModelChain(kind)) models.add(spec.model);
  }
  const out: CapabilitiesMap = {};
  for (const model of models) {
    out[model] = { reasoning_levels: defaultReasoningLevels(model), available: true, probed_at: null };
  }
  return out;
}

/** Reads public.ai_model_capabilities; any error (e.g. table not created yet) → empty state. */
export async function loadCapabilitiesState(admin: any): Promise<{ map: CapabilitiesMap; probedAt: string | null }> {
  try {
    const { data, error } = await admin
      .from("ai_model_capabilities")
      .select("model, reasoning_levels, available, probed_at, provider_url, probe_error");
    if (error || !Array.isArray(data)) return { map: {}, probedAt: null };
    const map: CapabilitiesMap = {};
    let probedAt: string | null = null;
    for (const row of data) {
      const model = String(row?.model ?? "").trim();
      if (!model) continue;
      map[model] = {
        reasoning_levels: normalizeLevels(row.reasoning_levels),
        available: row.available !== false,
        probed_at: row.probed_at ?? null,
        provider_url: row.provider_url ?? null,
        probe_error: row.probe_error ?? null,
      };
      const ts = row.probed_at ? Date.parse(String(row.probed_at)) : NaN;
      if (Number.isFinite(ts) && (!probedAt || ts > Date.parse(probedAt))) probedAt = String(row.probed_at);
    }
    return { map, probedAt };
  } catch (_e) {
    return { map: {}, probedAt: null };
  }
}

/** JSON returned by the ai-models endpoint (and cached by the app for 5 hours). */
export function buildCapabilitiesPayload(map: CapabilitiesMap, probedAt: string | null, now: number = Date.now()) {
  const probedMs = probedAt ? Date.parse(probedAt) : NaN;
  const stale = !Number.isFinite(probedMs) || now - probedMs > CAPABILITIES_TTL_MS;
  const personas: Record<
    string,
    {
      primary_model: string;
      reasoning_levels: string[];
      models: { model: string; reasoning_levels: string[]; available: boolean }[];
    }
  > = {};
  const allModels = new Set<string>();
  for (const kind of ["hexagon", "ventaxis", "vision"]) {
    const chain = resolveModelChain(kind);
    const entries = chain.map((spec) => {
      const cap = map[spec.model];
      allModels.add(spec.model);
      return {
        model: spec.model,
        reasoning_levels: levelsForModel(map, spec.model),
        available: cap ? cap.available !== false : true,
      };
    });
    personas[kind] = {
      primary_model: entries[0]?.model ?? "",
      reasoning_levels: entries[0]?.reasoning_levels ?? [],
      models: entries,
    };
  }
  const models: Record<string, { reasoning_levels: string[]; available: boolean }> = {};
  for (const model of allModels) {
    const cap = map[model];
    models[model] = {
      reasoning_levels: levelsForModel(map, model),
      available: cap ? cap.available !== false : true,
    };
  }
  return {
    ok: true,
    probed_at: probedAt,
    stale,
    ttl_seconds: Math.floor(CAPABILITIES_TTL_MS / 1000),
    personas,
    models,
  };
}

// ---------------------------------------------------------------------------
// Capability probe: asks the provider which reasoning_effort values each model
// accepts. Runs at most once per 5 hours (claimed atomically in Postgres).
// ---------------------------------------------------------------------------

const PROBE_MAX_TOKENS = 16;
const PROBE_TIMEOUT_MS = 12000;

type ProbeOutcome = "ok" | "bad_request" | "not_found" | "uncertain";

async function probeChat(
  model: string,
  chatUrl: string,
  apiKey: string,
  reasoningEffort: string | null,
  fetchImpl: typeof fetch,
): Promise<ProbeOutcome> {
  const body: Record<string, unknown> = {
    model,
    messages: [{ role: "user", content: "ping" }],
    max_completion_tokens: PROBE_MAX_TOKENS,
  };
  if (reasoningEffort) body.reasoning_effort = reasoningEffort;
  try {
    const res = await fetchImpl(chatUrl, {
      method: "POST",
      headers: { "Authorization": `Bearer ${apiKey}`, "Content-Type": "application/json" },
      body: JSON.stringify(body),
      signal: AbortSignal.timeout(PROBE_TIMEOUT_MS),
    });
    try {
      await res.text();
    } catch (_e) { /* drain best-effort */ }
    if (res.status >= 200 && res.status < 300) return "ok";
    if (res.status === 404) return "not_found";
    if (res.status === 400 || res.status === 422) return "bad_request";
    return "uncertain";
  } catch (_e) {
    return "uncertain";
  }
}

/**
 * Probes one model: one baseline request without reasoning_effort, then one
 * per level ("low", "medium", "high"). Returns null when the outcome is
 * inconclusive (auth failure, rate limit, 5xx, network) so existing rows are
 * never overwritten by guesswork.
 */
export async function probeModelCapabilities(
  model: string,
  opts: { chatUrl?: string; apiKey?: string; fetchImpl?: typeof fetch } = {},
): Promise<{ reasoning_levels: string[]; available: boolean } | null> {
  const chatUrl = opts.chatUrl ?? resolveChatUrl();
  const apiKey = opts.apiKey ?? resolveApiKey();
  const fetchImpl = opts.fetchImpl ?? fetch;
  if (!apiKey) return null;

  const base = await probeChat(model, chatUrl, apiKey, null, fetchImpl);
  if (base === "not_found") return { reasoning_levels: [], available: false };
  if (base === "uncertain") return null;

  const supported: string[] = [];
  for (const level of REASONING_LEVELS) {
    const outcome = await probeChat(model, chatUrl, apiKey, level, fetchImpl);
    if (outcome === "ok") supported.push(level);
    else if (outcome === "not_found") return { reasoning_levels: [], available: false };
    else if (outcome === "uncertain") return null;
  }
  if (base === "bad_request" && supported.length === 0) return null;
  return { reasoning_levels: supported, available: true };
}

/**
 * Probes every model in the configured chains and upserts the rows into
 * public.ai_model_capabilities. Returns the number of models confirmed.
 */
export async function runCapabilitiesProbe(
  admin: any,
  opts: { fetchImpl?: typeof fetch; now?: () => number } = {},
): Promise<number> {
  const chatUrl = resolveChatUrl();
  const apiKey = resolveApiKey();
  if (!apiKey) return 0;
  const models = Array.from(
    new Set(
      [...resolveModelChain("ventaxis"), ...resolveModelChain("hexagon"), ...resolveModelChain("vision")]
        .map((spec) => spec.model),
    ),
  );
  const nowMs = (opts.now ?? Date.now)();
  const probedAt = new Date(nowMs).toISOString();
  const rows: Record<string, unknown>[] = [];
  for (const model of models) {
    const cap = await probeModelCapabilities(model, { chatUrl, apiKey, fetchImpl: opts.fetchImpl });
    if (!cap) continue; // inconclusive — keep the previous row untouched
    rows.push({
      model,
      reasoning_levels: cap.reasoning_levels,
      available: cap.available,
      provider_url: chatUrl,
      probed_at: probedAt,
      probe_error: null,
    });
  }
  if (rows.length === 0) return 0;
  try {
    const { error } = await admin.from("ai_model_capabilities").upsert(rows, { onConflict: "model" });
    if (error) return 0;
    await admin.from("ai_model_probe_state").upsert({ id: 1, last_finished_at: probedAt }, { onConflict: "id" });
    return rows.length;
  } catch (_e) {
    return 0;
  }
}

let lastProbeAttemptAt = 0;

/**
 * Atomically claims the right to run a probe (5-hour TTL). Uses the Postgres
 * RPC when the table exists; falls back to an in-isolate guard otherwise.
 */
export async function claimProbeSlot(admin: any, now: number = Date.now()): Promise<boolean> {
  try {
    const { data, error } = await admin.rpc("ai_model_probe_claim", {
      p_ttl_seconds: Math.floor(CAPABILITIES_TTL_MS / 1000),
    });
    if (!error && typeof data === "boolean") return data;
  } catch (_e) { /* fall through to the in-memory guard */ }
  if (now - lastProbeAttemptAt < CAPABILITIES_TTL_MS) return false;
  lastProbeAttemptAt = now;
  return true;
}

/** Starts a background probe when stale; safe to call from a request handler. */
export async function triggerProbeIfStale(admin: any, stale: boolean): Promise<boolean> {
  if (!stale) return false;
  if ((Deno.env.get("HEXSHARD_DISABLE_AI_PROBE") ?? "") === "1") return false;
  try {
    const claimed = await claimProbeSlot(admin);
    if (!claimed) return false;
    const task = runCapabilitiesProbe(admin).catch(() => 0);
    const edgeRuntime = (globalThis as any).EdgeRuntime;
    if (edgeRuntime && typeof edgeRuntime.waitUntil === "function") {
      edgeRuntime.waitUntil(task);
    } else {
      void task;
    }
    return true;
  } catch (_e) {
    return false;
  }
}
