// Unit tests for send-push edge function (S-10 content-free FCM payload).
// Run: deno test -A supabase/functions/_tests/
import { assertEquals } from "https://deno.land/std@0.168.0/testing/asserts.ts";

Deno.env.set("HEXSHARD_SKIP_SERVE", "1");
Deno.env.set("SUPABASE_URL", "https://stub.supabase.co");
Deno.env.set("SUPABASE_ANON_KEY", "stub-anon-key");
Deno.env.set("SUPABASE_SERVICE_ROLE_KEY", "stub-service-key");

async function testServiceAccountJson(): Promise<string> {
  const pair = await crypto.subtle.generateKey(
    {
      name: "RSASSA-PKCS1-v1_5",
      modulusLength: 2048,
      publicExponent: new Uint8Array([1, 0, 1]),
      hash: "SHA-256",
    },
    true,
    ["sign", "verify"],
  ) as CryptoKeyPair;
  const der = new Uint8Array(await crypto.subtle.exportKey("pkcs8", pair.privateKey));
  let bin = "";
  for (const b of der) bin += String.fromCharCode(b);
  const lines = btoa(bin).match(/.{1,64}/g) ?? [];
  const pem = `-----BEGIN PRIVATE KEY-----\n${lines.join("\n")}\n-----END PRIVATE KEY-----\n`;
  return JSON.stringify({
    project_id: "test-project",
    client_email: "push-test@test-project.iam.gserviceaccount.com",
    private_key: pem,
  });
}

Deno.env.set("FCM_SERVICE_ACCOUNT_JSON", await testServiceAccountJson());

const { handler } = await import("../send-push/index.ts");

const CALLER_ID = "11111111-1111-4111-8111-111111111111";
const RECIPIENT_ID = "22222222-2222-4222-8222-222222222222";
const originalFetch = globalThis.fetch;

type Call = {
  url: string;
  method: string;
  body: Record<string, unknown> | undefined;
  headers: Record<string, string>;
};

type StubOptions = {
  auth?: { id: string } | null;
  rateLimit?: boolean;
  devices?: Record<string, unknown> | null;
  rpcError?: boolean;
  rpcReject?: boolean;
  fcmOk?: boolean;
};

function stubFetch(opts: StubOptions = {}) {
  const calls: Call[] = [];
  const json = (body: unknown, status = 200) =>
    new Response(JSON.stringify(body), { status, headers: { "content-type": "application/json" } });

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
      if (opts.auth === null) return Promise.resolve(json({ error: "unauthorized" }, 401));
      return Promise.resolve(json(opts.auth ?? { id: CALLER_ID }));
    }
    if (url.includes("/rest/v1/rpc/check_and_record_push_rate_limit")) {
      if (opts.rpcReject) return Promise.reject(new Error("network down"));
      if (opts.rpcError) return Promise.resolve(json({ message: "rpc failed" }, 500));
      return Promise.resolve(json(opts.rateLimit ?? true));
    }
    if (url.includes("/rest/v1/devices")) {
      const rows = opts.devices === null
        ? []
        : [opts.devices === undefined ? { fcm_token: "device-token-1", platform: "android" } : opts.devices];
      return Promise.resolve(json(rows));
    }
    if (url.includes("oauth2.googleapis.com/token")) {
      return Promise.resolve(json({ access_token: "ya29.test-token" }));
    }
    if (url.includes("fcm.googleapis.com/v1/projects/test-project/messages:send")) {
      return Promise.resolve(
        opts.fcmOk === false
          ? new Response("upstream error", { status: 500 })
          : json({ name: "projects/test-project/messages/1" })
      );
    }
    return Promise.resolve(json({ message: "unexpected call" }, 500));
  }) as typeof fetch;

  return calls;
}

function pushRequest(body: unknown, withAuth = true): Request {
  return new Request("https://stub.supabase.co/functions/v1/send-push", {
    method: "POST",
    headers: {
      ...(withAuth ? { Authorization: "Bearer user-token" } : {}),
      "Content-Type": "application/json",
    },
    body: JSON.stringify(body),
  });
}

Deno.test("send-push sends a content-free payload (kind only) to FCM", async () => {
  const calls = stubFetch();
  try {
    const r = await handler(pushRequest({
      recipient: RECIPIENT_ID,
      kind: "message",
      from: "Spoofed Name",
      fromName: "Spoofed Name",
    }));
    assertEquals(r.status, 200);
    assertEquals(await r.json(), { ok: true, delivered: true });

    // No sender profile lookup: nothing in the payload can be spoofed and the
    // server does not need a display name anymore.
    assertEquals(calls.some((c) => c.url.includes("/rest/v1/profiles")), false);

    const rpc = calls.find((c) => c.url.includes("/rpc/check_and_record_push_rate_limit"));
    assertEquals(rpc?.body, { p_caller: CALLER_ID, p_recipient: RECIPIENT_ID });

    const fcmCalls = calls.filter((c) => c.url.includes("fcm.googleapis.com"));
    assertEquals(fcmCalls.length, 1);
    const fcmBody = fcmCalls[0].body as { message: Record<string, unknown> };
    assertEquals(fcmBody.message.token, "device-token-1");
    assertEquals(fcmBody.message.data, { kind: "message" });
    assertEquals(Object.keys(fcmBody.message.data as Record<string, unknown>), ["kind"]);
    assertEquals("notification" in fcmBody.message, false);
    assertEquals((fcmBody.message.android as Record<string, unknown>).priority, "normal");

    const raw = JSON.stringify(fcmBody);
    for (const forbidden of ["fromUid", "fromName", "recipient", "Spoofed", CALLER_ID, RECIPIENT_ID]) {
      assertEquals(raw.includes(forbidden), false, `FCM payload must not contain ${forbidden}`);
    }
  } finally {
    globalThis.fetch = originalFetch;
  }
});

Deno.test("send-push sets high priority for calls without extra data", async () => {
  const calls = stubFetch();
  try {
    const r = await handler(pushRequest({ recipient: RECIPIENT_ID, kind: "call" }));
    assertEquals(r.status, 200);
    const fcm = calls.find((c) => c.url.includes("fcm.googleapis.com"));
    const fcmBody = fcm?.body as { message: Record<string, unknown> };
    assertEquals(fcmBody.message.data, { kind: "call" });
    assertEquals((fcmBody.message.android as Record<string, unknown>).priority, "high");
  } finally {
    globalThis.fetch = originalFetch;
  }
});

Deno.test("send-push returns 429 when the rate limiter denies the ping", async () => {
  const calls = stubFetch({ rateLimit: false });
  try {
    const r = await handler(pushRequest({ recipient: RECIPIENT_ID, kind: "message" }));
    assertEquals(r.status, 429);
    assertEquals((await r.json()).error, "Too many requests");
    assertEquals(calls.some((c) => c.url.includes("/rest/v1/devices")), false);
    assertEquals(calls.some((c) => c.url.includes("fcm.googleapis.com")), false);
  } finally {
    globalThis.fetch = originalFetch;
  }
});

Deno.test("send-push fails closed with 503 when the rate-limit RPC errors", async () => {
  const calls = stubFetch({ rpcError: true });
  try {
    const r = await handler(pushRequest({ recipient: RECIPIENT_ID, kind: "message" }));
    assertEquals(r.status, 503);
    assertEquals((await r.json()).error, "Rate limiter unavailable");
    assertEquals(calls.some((c) => c.url.includes("/rest/v1/devices")), false);
    assertEquals(calls.some((c) => c.url.includes("fcm.googleapis.com")), false);
  } finally {
    globalThis.fetch = originalFetch;
  }
});

Deno.test("send-push fails closed with 503 when the rate-limit RPC request throws", async () => {
  const calls = stubFetch({ rpcReject: true });
  try {
    const r = await handler(pushRequest({ recipient: RECIPIENT_ID, kind: "message" }));
    assertEquals(r.status, 503);
    assertEquals((await r.json()).error, "Rate limiter unavailable");
    assertEquals(calls.some((c) => c.url.includes("fcm.googleapis.com")), false);
  } finally {
    globalThis.fetch = originalFetch;
  }
});

Deno.test("send-push returns ok without calling FCM when the recipient has no token", async () => {
  const calls = stubFetch({ devices: { fcm_token: "", platform: "android" } });
  try {
    const r = await handler(pushRequest({ recipient: RECIPIENT_ID, kind: "message" }));
    assertEquals(r.status, 200);
    assertEquals(await r.json(), { ok: true, delivered: true });
    assertEquals(calls.some((c) => c.url.includes("oauth2.googleapis.com")), false);
    assertEquals(calls.some((c) => c.url.includes("fcm.googleapis.com")), false);
  } finally {
    globalThis.fetch = originalFetch;
  }
});

Deno.test("send-push rejects an unauthenticated caller with 401", async () => {
  const calls = stubFetch();
  try {
    const r = await handler(pushRequest({ recipient: RECIPIENT_ID, kind: "message" }, false));
    assertEquals(r.status, 401);
    assertEquals((await r.json()).error, "Authentication required");
    assertEquals(calls.some((c) => c.url.includes("/rpc/check_and_record_push_rate_limit")), false);
    assertEquals(calls.some((c) => c.url.includes("fcm.googleapis.com")), false);
  } finally {
    globalThis.fetch = originalFetch;
  }
});

// Restore the original fetch even if a test assertion throws mid-flight.
Deno.test("restore fetch", () => {
  globalThis.fetch = originalFetch;
});
