// Unit tests for update-username edge function.
// Run: deno test -A supabase/functions/_tests/
import { assertEquals } from "https://deno.land/std@0.168.0/testing/asserts.ts";

Deno.env.set("HEXSHARD_SKIP_SERVE", "1");
Deno.env.set("SUPABASE_URL", "https://stub.supabase.co");
Deno.env.set("SUPABASE_ANON_KEY", "stub-anon-key");
Deno.env.set("SUPABASE_SERVICE_ROLE_KEY", "stub-service-key");

const { handler } = await import("../update-username/index.ts");

const originalFetch = globalThis.fetch;
const authOk = {
  id: "user-1",
  email: "oldname@hexshard.app",
  user_metadata: { username: "oldname", display_name: "Old" },
};

type Call = { url: string; method: string; body?: Record<string, unknown> };

function stubFetch(map: (url: string, method: string, body?: Record<string, unknown>) => Response | undefined) {
  const calls: Call[] = [];
  globalThis.fetch = ((input: string | URL | Request, init?: RequestInit): Promise<Response> => {
    const url = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url;
    const method = (init?.method ?? "GET").toUpperCase();
    let body: Record<string, unknown> | undefined;
    if (init?.body) {
      try { body = JSON.parse(String(init.body)); } catch { body = undefined; }
    }
    calls.push({ url, method, body });
    const out = map(url, method, body);
    if (out) return Promise.resolve(out);
    return Promise.resolve(new Response("{}", { status: 200 }));
  }) as typeof fetch;
  return calls;
}

function req(body: unknown, withAuth = true): Request {
  return new Request("https://stub.supabase.co/functions/v1/update-username", {
    method: "POST",
    headers: {
      ...(withAuth ? { Authorization: "Bearer user-token" } : {}),
      "Content-Type": "application/json",
    },
    body: JSON.stringify(body),
  });
}

Deno.test("update-username rejects an unauthenticated caller", async () => {
  stubFetch(() => undefined);
  const r = await handler(req({ username: "newname" }, false));
  assertEquals(r.status, 401);
});

Deno.test("update-username rejects an invalid username", async () => {
  stubFetch((url) => url.includes("/auth/v1/user") ? new Response(JSON.stringify(authOk), { status: 200 }) : undefined);
  const r = await handler(req({ username: "bad name!" }));
  assertEquals(r.status, 400);
  assertEquals((await r.json()).error, "invalid_username");
});

Deno.test("update-username rejects a taken username before touching auth", async () => {
  const calls = stubFetch((url) => {
    if (url.includes("/auth/v1/user")) return new Response(JSON.stringify(authOk), { status: 200 });
    if (url.includes("/reserved_usernames")) return new Response("null", { status: 200 });
    if (url.includes("/rest/v1/profiles") && url.includes("normalized_username=eq.")) {
      return new Response(JSON.stringify({ id: "other-user" }), { status: 200 });
    }
    return undefined;
  });
  const r = await handler(req({ username: "TakenName" }));
  assertEquals(r.status, 409);
  assertEquals((await r.json()).error, "username_taken");
  assertEquals(calls.some((c) => c.url.includes("/admin/users/")), false);
});

Deno.test("update-username rejects a reserved username", async () => {
  stubFetch((url) => {
    if (url.includes("/auth/v1/user")) return new Response(JSON.stringify(authOk), { status: 200 });
    if (url.includes("/reserved_usernames")) {
      return new Response(JSON.stringify({ reserved_for: "operator-user" }), { status: 200 });
    }
    return undefined;
  });
  const r = await handler(req({ username: "hexshard" }));
  assertEquals(r.status, 409);
  assertEquals((await r.json()).error, "username_reserved");
});

Deno.test("update-username changes auth email and profile together", async () => {
  const calls = stubFetch((url) => {
    if (url.includes("/auth/v1/user")) return new Response(JSON.stringify(authOk), { status: 200 });
    if (url.includes("/reserved_usernames")) return new Response("null", { status: 200 });
    if (url.includes("/rest/v1/profiles") && url.includes("normalized_username=eq.")) {
      return new Response("null", { status: 200 });
    }
    if (url.includes("/rest/v1/profiles") && url.includes("id=eq.user-1")) {
      return new Response(JSON.stringify({ id: "user-1", username: "oldname", normalized_username: "oldname" }), { status: 200 });
    }
    if (url.includes("/auth/v1/admin/users/user-1")) {
      return new Response(JSON.stringify({ id: "user-1" }), { status: 200 });
    }
    if (url.includes("/rest/v1/profiles")) return new Response(null, { status: 204 });
    return undefined;
  });
  const r = await handler(req({ username: "@NewName" }));
  assertEquals(r.status, 200);
  const j = await r.json();
  assertEquals(j.ok, true);
  assertEquals(j.username, "NewName");

  const adminCall = calls.find((c) => c.url.includes("/admin/users/user-1"));
  assertEquals(adminCall?.method, "PUT");
  assertEquals(adminCall?.body?.email, "newname@hexshard.app");
  assertEquals(adminCall?.body?.email_confirm, true);
  assertEquals((adminCall?.body?.user_metadata as Record<string, unknown>)?.username, "NewName");
  assertEquals((adminCall?.body?.user_metadata as Record<string, unknown>)?.display_name, "Old");

  const profilePatch = calls.find((c) => c.url.includes("/rest/v1/profiles") && c.method === "PATCH");
  assertEquals(profilePatch?.body?.username, "NewName");
  assertEquals(profilePatch?.body?.normalized_username, "newname");
});

Deno.test("update-username rolls auth email back when profile update fails", async () => {
  const calls = stubFetch((url, method) => {
    if (url.includes("/auth/v1/user")) return new Response(JSON.stringify(authOk), { status: 200 });
    if (url.includes("/reserved_usernames")) return new Response("null", { status: 200 });
    if (url.includes("/rest/v1/profiles") && url.includes("normalized_username=eq.")) return new Response("null", { status: 200 });
    if (url.includes("/rest/v1/profiles") && url.includes("id=eq.user-1") && method === "GET") {
      return new Response(JSON.stringify({ id: "user-1", username: "oldname", normalized_username: "oldname" }), { status: 200 });
    }
    if (url.includes("/auth/v1/admin/users/user-1")) {
      return new Response(JSON.stringify({ id: "user-1" }), { status: 200 });
    }
    if (url.includes("/rest/v1/profiles") && method === "PATCH") {
      return new Response(JSON.stringify({ code: "23505", message: "duplicate key" }), { status: 409 });
    }
    return undefined;
  });
  const r = await handler(req({ username: "newname" }));
  assertEquals(r.status, 409);
  const adminCalls = calls.filter((c) => c.url.includes("/admin/users/user-1"));
  assertEquals(adminCalls.length, 2);
  assertEquals(adminCalls[1].body?.email, "oldname@hexshard.app");
});

// Restore the original fetch even if a test assertion throws mid-flight.
Deno.test("restore fetch", () => {
  globalThis.fetch = originalFetch;
});
