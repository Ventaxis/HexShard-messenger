// Unit tests for the moderation-admin edge function.
// Run: deno test -A supabase/functions/_tests/
// All network (Supabase Auth / PostgREST) is stubbed via globalThis.fetch —
// no real calls, no real secrets.

import { assertEquals } from "https://deno.land/std@0.168.0/testing/asserts.ts";

Deno.env.set("HEXSHARD_SKIP_SERVE", "1");
Deno.env.set("SUPABASE_URL", "https://stub.supabase.co");
Deno.env.set("SUPABASE_ANON_KEY", "stub-anon-key");
Deno.env.set("SUPABASE_SERVICE_ROLE_KEY", "stub-service-key");

const ADMIN_ID = "11111111-1111-4111-8111-111111111111";
const ADMIN2_ID = "33333333-3333-4333-8333-333333333333";
const NON_ADMIN_ID = "22222222-2222-4222-8222-222222222222";
const REPORT_ID = "44444444-4444-4444-8444-444444444444";
const ACTION_ID = "55555555-5555-4555-8555-555555555555";

Deno.env.set("MODERATION_ADMIN_IDS", `${ADMIN_ID}, ${ADMIN2_ID.toUpperCase()}`);

const { handler } = await import("../moderation-admin/index.ts");

const originalFetch = globalThis.fetch;

type Call = {
  url: string;
  method: string;
  body: Record<string, unknown> | undefined;
  headers: Record<string, string>;
};

type StubOpts = {
  reports?: Record<string, unknown>[];
  count?: number;
  singleReport?: Record<string, unknown> | null;
  rpcResult?: unknown;
  rpcError?: { status: number; body: Record<string, unknown> };
  dbError?: boolean;
};

function jsonResponse(body: unknown, status = 200, extra: Record<string, string> = {}): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "content-type": "application/json", ...extra },
  });
}

function reportRow(overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    id: REPORT_ID,
    reporter_id: "66666666-6666-4666-8666-666666666666",
    target_user_id: "77777777-7777-4777-8777-777777777777",
    message_id: null,
    reason: "spam",
    details: "PII-SECRET-DETAIL",
    status: "open",
    created_at: "2026-12-27T10:00:00.000Z",
    ...overrides,
  };
}

function rpcOk(status = "actioned"): Record<string, unknown> {
  return {
    report: reportRow({ status }),
    previous_status: "open",
    action_id: ACTION_ID,
  };
}

function installStub(opts: StubOpts = {}): Call[] {
  const calls: Call[] = [];

  globalThis.fetch = ((input: string | URL | Request, init?: RequestInit): Promise<Response> => {
    const url = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url;
    const method = (init?.method ?? "GET").toUpperCase();
    let body: Record<string, unknown> | undefined;
    if (init?.body) {
      try {
        body = JSON.parse(String(init.body));
      } catch {
        body = undefined;
      }
    }
    const headers: Record<string, string> = {};
    if (init?.headers) {
      for (const [k, v] of new Headers(init.headers as HeadersInit).entries()) {
        headers[k.toLowerCase()] = v;
      }
    }
    calls.push({ url, method, body, headers });

    if (url.includes("/auth/v1/user")) {
      const token = (headers["authorization"] ?? "").replace(/^Bearer\s+/i, "").trim();
      if (token === "admin-token") return Promise.resolve(jsonResponse({ id: ADMIN_ID }));
      if (token === "second-admin-token") return Promise.resolve(jsonResponse({ id: ADMIN2_ID }));
      if (token === "non-admin-token") return Promise.resolve(jsonResponse({ id: NON_ADMIN_ID }));
      return Promise.resolve(jsonResponse({ msg: "invalid JWT" }, 401));
    }

    if (url.includes("/rest/v1/content_reports")) {
      if (opts.dbError) {
        // Error text deliberately contains PII-like text: the function must
        // neither log it nor echo it to the client.
        return Promise.resolve(
          jsonResponse({ code: "XX000", message: "db down: PII-SECRET-DETAIL", details: "PII-SECRET-DETAIL" }, 500),
        );
      }
      if (method === "GET") {
        if (url.includes("id=eq.")) {
          return Promise.resolve(jsonResponse(opts.singleReport ?? null));
        }
        const rows = opts.reports ?? [];
        const total = opts.count ?? rows.length;
        const range = rows.length > 0 ? `0-${rows.length - 1}/${total}` : `*/${total}`;
        return Promise.resolve(jsonResponse(rows, 200, { "content-range": range }));
      }
      return Promise.resolve(jsonResponse({ message: "unexpected content_reports method" }, 500));
    }

    if (url.includes("/rest/v1/rpc/moderation_set_report_status")) {
      if (opts.rpcError) {
        return Promise.resolve(jsonResponse(opts.rpcError.body, opts.rpcError.status));
      }
      return Promise.resolve(jsonResponse(opts.rpcResult ?? rpcOk()));
    }

    return Promise.resolve(jsonResponse({ message: "unexpected stub call" }, 500));
  }) as typeof fetch;

  return calls;
}

function req(
  body: unknown,
  opts: { token?: string | null; method?: string; rawBody?: string } = {},
): Request {
  const method = opts.method ?? "POST";
  const token = opts.token === undefined ? "admin-token" : opts.token;
  const headers: Record<string, string> = {};
  if (token !== null) headers["Authorization"] = `Bearer ${token}`;
  const hasBody = method !== "GET" && method !== "OPTIONS";
  if (hasBody) headers["Content-Type"] = "application/json";
  const raw = opts.rawBody !== undefined ? opts.rawBody : JSON.stringify(body);
  return new Request("https://stub.supabase.co/functions/v1/moderation-admin", {
    method,
    headers,
    body: hasBody ? raw : undefined,
  });
}

async function withCapturedConsole<T>(fn: () => Promise<T>): Promise<{ result: T; logs: string }> {
  const lines: string[] = [];
  const methods = ["log", "info", "warn", "error", "debug"] as const;
  const original: Record<string, unknown> = {};
  for (const m of methods) {
    original[m] = (console as unknown as Record<string, unknown>)[m];
    (console as unknown as Record<string, unknown>)[m] = (...args: unknown[]) => {
      lines.push(
        args.map((a) => {
          if (typeof a === "string") return a;
          try {
            return JSON.stringify(a);
          } catch {
            return String(a);
          }
        }).join(" "),
      );
    };
  }
  try {
    const result = await fn();
    return { result, logs: lines.join("\n") };
  } finally {
    for (const m of methods) (console as unknown as Record<string, unknown>)[m] = original[m];
  }
}

Deno.test("moderation-admin handles CORS preflight and rejects non-POST methods", async () => {
  const calls = installStub();
  const preflight = await handler(
    new Request("https://stub.supabase.co/functions/v1/moderation-admin", { method: "OPTIONS" }),
  );
  assertEquals(preflight.status, 200);

  const getRes = await handler(req({ action: "list" }, { method: "GET" }));
  assertEquals(getRes.status, 405);
  assertEquals((await getRes.json()).error, "method_not_allowed");
  assertEquals(calls.length, 0);
});

Deno.test("moderation-admin rejects a missing Authorization header without network calls", async () => {
  const calls = installStub();
  const res = await handler(req({ action: "list" }, { token: null }));
  assertEquals(res.status, 401);
  assertEquals((await res.json()).error, "unauthorized");
  assertEquals(calls.length, 0);
});

Deno.test("moderation-admin rejects an invalid JWT with 401", async () => {
  const calls = installStub();
  const res = await handler(req({ action: "list" }, { token: "invalid-token" }));
  assertEquals(res.status, 401);
  assertEquals((await res.json()).error, "unauthorized");
  assertEquals(calls.some((c) => c.url.includes("/rest/v1/")), false);
});

Deno.test("moderation-admin rejects an authenticated non-admin user with 403", async () => {
  const calls = installStub();
  const res = await handler(req({ action: "list" }, { token: "non-admin-token" }));
  assertEquals(res.status, 403);
  assertEquals((await res.json()).error, "forbidden");
  assertEquals(calls.some((c) => c.url.includes("/rest/v1/")), false);
});

Deno.test("moderation-admin fails closed when MODERATION_ADMIN_IDS is empty or invalid", async () => {
  const previous = Deno.env.get("MODERATION_ADMIN_IDS");
  try {
    for (const badValue of ["", "not-a-uuid", " , , "]) {
      Deno.env.set("MODERATION_ADMIN_IDS", badValue);
      const calls = installStub();
      const res = await handler(req({ action: "list" }));
      assertEquals(res.status, 503);
      assertEquals((await res.json()).error, "moderation_not_configured");
      assertEquals(calls.length, 0, "must not touch auth or DB when the allowlist is unusable");
    }
  } finally {
    if (previous === undefined) Deno.env.delete("MODERATION_ADMIN_IDS");
    else Deno.env.set("MODERATION_ADMIN_IDS", previous);
  }
});

Deno.test("moderation-admin rejects invalid JSON and non-object bodies", async () => {
  installStub();
  for (const rawBody of ["{", "[]", "null", "\"str\""]) {
    const res = await handler(req(undefined, { rawBody }));
    assertEquals(res.status, 400);
  }
});

Deno.test("moderation-admin rejects unknown actions and unexpected fields", async () => {
  installStub();

  for (const body of [{}, { action: "drop_table" }, { action: 42 }]) {
    const res = await handler(req(body));
    assertEquals(res.status, 400);
    assertEquals((await res.json()).error, "unknown_action");
  }

  const res = await handler(req({ action: "list", select: "*", details: "x" }));
  assertEquals(res.status, 400);
  assertEquals((await res.json()).error, "unexpected_field");
});

Deno.test("moderation-admin rejects oversized bodies with 413", async () => {
  installStub();
  const bigNote = "x".repeat(17000);
  const res = await handler(req({ action: "update", report_id: REPORT_ID, status: "actioned", note: bigNote }));
  assertEquals(res.status, 413);
  assertEquals((await res.json()).error, "payload_too_large");
});

Deno.test("moderation-admin list filters by status and applies pagination", async () => {
  const rows = [reportRow()];
  const calls = installStub({ reports: rows, count: 7 });

  const res = await handler(req({ action: "list", status: "open", limit: 10, offset: 20 }));
  assertEquals(res.status, 200);
  const body = await res.json();
  assertEquals(body.reports.length, 1);
  assertEquals(body.reports[0].id, REPORT_ID);
  assertEquals(body.count, 7);
  assertEquals(body.status, "open");
  assertEquals(body.limit, 10);
  assertEquals(body.offset, 20);

  const listCall = calls.find((c) => c.method === "GET" && c.url.includes("/rest/v1/content_reports"));
  assertEquals(!!listCall, true);
  const url = new URL(listCall!.url);
  assertEquals(url.searchParams.get("status"), "eq.open");
  assertEquals(url.searchParams.get("order"), "created_at.desc");
  assertEquals(url.searchParams.get("limit"), "10");
  assertEquals(url.searchParams.get("offset"), "20");
  assertEquals(url.searchParams.get("select")?.includes("details"), true);
});

Deno.test("moderation-admin list supports status=all and validates pagination inputs", async () => {
  const calls = installStub({ reports: [], count: 0 });

  const allRes = await handler(req({ action: "list", status: "all" }));
  assertEquals(allRes.status, 200);
  const allBody = await allRes.json();
  assertEquals(allBody.status, "all");
  assertEquals(allBody.limit, 50);
  assertEquals(allBody.offset, 0);
  assertEquals(allBody.count, 0);

  const listCall = calls.find((c) => c.method === "GET" && c.url.includes("/rest/v1/content_reports"));
  const listUrl = new URL(listCall!.url);
  assertEquals(listUrl.searchParams.get("status"), null);
  assertEquals(listUrl.searchParams.get("order"), "created_at.desc");

  const badCases: Array<[Record<string, unknown>, string]> = [
    [{ action: "list", status: "deleted" }, "invalid_status"],
    [{ action: "list", limit: 0 }, "invalid_limit"],
    [{ action: "list", limit: 101 }, "invalid_limit"],
    [{ action: "list", limit: "10" }, "invalid_limit"],
    [{ action: "list", offset: -1 }, "invalid_offset"],
    [{ action: "list", offset: 1.5 }, "invalid_offset"],
  ];
  for (const [body, expectedError] of badCases) {
    const before = calls.filter((c) => c.url.includes("/rest/v1/content_reports")).length;
    const res = await handler(req(body));
    assertEquals(res.status, 400, JSON.stringify(body));
    assertEquals((await res.json()).error, expectedError);
    const after = calls.filter((c) => c.url.includes("/rest/v1/content_reports")).length;
    assertEquals(after, before, "validation must happen before querying the DB");
  }
});

Deno.test("moderation-admin get validates the id and returns 404 when missing", async () => {
  const calls = installStub({ singleReport: null });

  for (const reportId of ["123", "", null, "not-a-uuid"]) {
    const res = await handler(req({ action: "get", report_id: reportId }));
    assertEquals(res.status, 400);
    assertEquals((await res.json()).error, "invalid_report_id");
  }
  assertEquals(calls.some((c) => c.url.includes("/rest/v1/content_reports")), false);

  const missing = await handler(req({ action: "get", report_id: REPORT_ID }));
  assertEquals(missing.status, 404);
  assertEquals((await missing.json()).error, "report_not_found");
});

Deno.test("moderation-admin get returns a single report for an admin", async () => {
  const row = reportRow();
  const calls = installStub({ singleReport: row });

  const res = await handler(req({ action: "get", report_id: REPORT_ID.toUpperCase() }));
  assertEquals(res.status, 200);
  const body = await res.json();
  assertEquals(body.report.id, REPORT_ID);
  assertEquals(body.report.details, "PII-SECRET-DETAIL");

  const getCall = calls.find((c) => c.method === "GET" && c.url.includes("/rest/v1/content_reports"));
  assertEquals(!!getCall, true);
  assertEquals(getCall!.url.includes(`id=eq.${REPORT_ID}`), true);
});

Deno.test("moderation-admin update calls the atomic RPC with validated input", async () => {
  const calls = installStub({ rpcResult: rpcOk("actioned") });

  const res = await handler(
    req({ action: "update", report_id: REPORT_ID, status: "actioned", note: "  confirmed spam  " }),
  );
  assertEquals(res.status, 200);
  const body = await res.json();
  assertEquals(body.ok, true);
  assertEquals(body.report.status, "actioned");
  assertEquals(body.previous_status, "open");
  assertEquals(body.action_id, ACTION_ID);

  const rpcCall = calls.find((c) => c.url.includes("/rest/v1/rpc/moderation_set_report_status"));
  assertEquals(!!rpcCall, true);
  assertEquals(rpcCall!.method, "POST");
  assertEquals(rpcCall!.body, {
    p_report_id: REPORT_ID,
    p_admin_id: ADMIN_ID,
    p_status: "actioned",
    p_note: "confirmed spam",
  });
});

Deno.test("moderation-admin update validates report_id, status and note", async () => {
  const calls = installStub();

  const badCases: Array<[Record<string, unknown>, string]> = [
    [{ action: "update", report_id: "nope", status: "actioned" }, "invalid_report_id"],
    [{ action: "update", report_id: REPORT_ID }, "invalid_status"],
    [{ action: "update", report_id: REPORT_ID, status: "banned" }, "invalid_status"],
    [{ action: "update", report_id: REPORT_ID, status: "actioned", note: 42 }, "invalid_note"],
    [{ action: "update", report_id: REPORT_ID, status: "actioned", note: "x".repeat(2001) }, "invalid_note"],
  ];
  for (const [body, expectedError] of badCases) {
    const res = await handler(req(body));
    assertEquals(res.status, 400, JSON.stringify(body));
    assertEquals((await res.json()).error, expectedError);
  }
  assertEquals(calls.some((c) => c.url.includes("/rest/v1/rpc/")), false);
});

Deno.test("moderation-admin update maps not-found and RPC failures", async () => {
  installStub({
    rpcError: { status: 404, body: { code: "P0002", message: "report not found" } },
  });
  const notFound = await handler(req({ action: "update", report_id: REPORT_ID, status: "dismissed" }));
  assertEquals(notFound.status, 404);
  assertEquals((await notFound.json()).error, "report_not_found");

  installStub({
    rpcError: { status: 400, body: { code: "22023", message: "invalid status" } },
  });
  const invalid = await handler(req({ action: "update", report_id: REPORT_ID, status: "dismissed" }));
  assertEquals(invalid.status, 400);
  assertEquals((await invalid.json()).error, "invalid_update");

  installStub({
    rpcError: { status: 500, body: { code: "42501", message: "service role only" } },
  });
  const failed = await handler(req({ action: "update", report_id: REPORT_ID, status: "dismissed" }));
  assertEquals(failed.status, 500);
  const failedBody = await failed.json();
  assertEquals(failedBody, { error: "update_failed" });
});

Deno.test("moderation-admin never logs report details, notes or raw DB errors", async () => {
  // list + get: response carries details to the authorized admin, logs do not.
  {
    const row = reportRow({ details: "PII-SECRET-DETAIL" });
    installStub({ reports: [row], count: 1, singleReport: row });
    const { logs } = await withCapturedConsole(async () => {
      const listRes = await handler(req({ action: "list" }));
      assertEquals(listRes.status, 200);
      await listRes.json();
      const getRes = await handler(req({ action: "get", report_id: REPORT_ID }));
      assertEquals(getRes.status, 200);
      await getRes.json();
    });
    assertEquals(logs.includes("PII-SECRET-DETAIL"), false);
  }

  // DB error whose message contains report text: response and logs stay clean.
  {
    installStub({ dbError: true });
    const { result, logs } = await withCapturedConsole(() => handler(req({ action: "list" })));
    assertEquals(result.status, 500);
    const text = JSON.stringify(await result.json());
    assertEquals(text, JSON.stringify({ error: "lookup_failed" }));
    assertEquals(text.includes("PII-SECRET-DETAIL"), false);
    assertEquals(logs.includes("PII-SECRET-DETAIL"), false);
  }

  // RPC error whose message contains the note/PII: response and logs stay clean.
  {
    installStub({
      rpcError: { status: 500, body: { code: "XX000", message: "PII-SECRET-NOTE PII-SECRET-DETAIL" } },
    });
    const { result, logs } = await withCapturedConsole(() =>
      handler(req({ action: "update", report_id: REPORT_ID, status: "actioned", note: "PII-SECRET-NOTE" }))
    );
    assertEquals(result.status, 500);
    const text = JSON.stringify(await result.json());
    assertEquals(text.includes("PII-SECRET-NOTE"), false);
    assertEquals(text.includes("PII-SECRET-DETAIL"), false);
    assertEquals(logs.includes("PII-SECRET-NOTE"), false);
    assertEquals(logs.includes("PII-SECRET-DETAIL"), false);
  }

  // Successful update: the moderator note is never logged.
  {
    installStub({ rpcResult: rpcOk("actioned") });
    const { result, logs } = await withCapturedConsole(() =>
      handler(req({ action: "update", report_id: REPORT_ID, status: "actioned", note: "PII-SECRET-NOTE" }))
    );
    assertEquals(result.status, 200);
    await result.json();
    assertEquals(logs.includes("PII-SECRET-NOTE"), false);
  }
});

Deno.test("moderation-admin rate limits an admin after the per-minute cap", async () => {
  installStub({ reports: [], count: 0 });
  for (let i = 0; i < 60; i++) {
    const res = await handler(req({ action: "list", status: "all" }, { token: "second-admin-token" }));
    assertEquals(res.status, 200, `request ${i + 1} should pass`);
    await res.json();
  }
  const limited = await handler(req({ action: "list", status: "all" }, { token: "second-admin-token" }));
  assertEquals(limited.status, 429);
  assertEquals((await limited.json()).error, "rate_limited");
});

// Restore the original fetch even if a test assertion throws mid-flight.
Deno.test("restore fetch", () => {
  globalThis.fetch = originalFetch;
});
