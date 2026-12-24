// Unit tests for delete-account edge function.
// Run: deno test -A supabase/functions/_tests/
import { assertEquals } from "https://deno.land/std@0.168.0/testing/asserts.ts";

Deno.env.set("HEXSHARD_SKIP_SERVE", "1");
Deno.env.set("SUPABASE_URL", "https://stub.supabase.co");
Deno.env.set("SUPABASE_ANON_KEY", "stub-anon-key");
Deno.env.set("SUPABASE_SERVICE_ROLE_KEY", "stub-service-key");

const { handler } = await import("../delete-account/index.ts");

const authOk = { id: "user-1", email: "u@hexshard.app" };

type Call = { url: string; method: string; body: string };

function stubFetch(map: (url: string, method: string, body: string) => Response | undefined) {
  const calls: Call[] = [];
  globalThis.fetch = ((input: string | URL | Request, init?: RequestInit): Promise<Response> => {
    const url = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url;
    const method = (init?.method ?? "GET").toUpperCase();
    const body = init?.body ? String(init.body) : "";
    calls.push({ url, method, body });
    const out = map(url, method, body);
    if (out) return Promise.resolve(out);
    return Promise.resolve(new Response("{}", { status: 200 }));
  }) as typeof fetch;
  return calls;
}

function req(withAuth = true): Request {
  return new Request("https://stub.supabase.co/functions/v1/delete-account", {
    method: "POST",
    headers: withAuth ? { Authorization: "Bearer user-token" } : {},
  });
}

Deno.test("delete-account rejects unauthenticated callers", async () => {
  stubFetch(() => undefined);
  const r = await handler(req(false));
  assertEquals(r.status, 401);
});

Deno.test("delete-account removes owned chat-attachments objects", async () => {
  const calls = stubFetch((url, method) => {
    if (url.includes("/auth/v1/user")) return new Response(JSON.stringify(authOk), { status: 200 });
    if (url.includes("/storage/v1/object/list/")) return new Response("[]", { status: 200 });
    if (url.includes("/rest/v1/attachments") && method === "GET") {
      return new Response(JSON.stringify([
        { storage_path: "conv-1/a.bin" },
        { storage_path: "conv-2/b.bin" },
        { storage_path: "" },
      ]), { status: 200 });
    }
    if (url.includes("/storage/v1/object/chat-attachments") && method === "DELETE") {
      return new Response("[]", { status: 200 });
    }
    if (url.includes("/rest/v1/rpc/delete_user_account")) return new Response("null", { status: 200 });
    if (url.includes("/auth/v1/admin/users/user-1") && method === "DELETE") {
      return new Response("{}", { status: 200 });
    }
    return undefined;
  });
  const r = await handler(req());
  assertEquals(r.status, 200);
  const storageRemove = calls.find((c) => c.url.includes("/storage/v1/object/chat-attachments") && c.method === "DELETE");
  assertEquals(!!storageRemove, true);
  assertEquals(storageRemove?.body.includes("conv-1/a.bin"), true);
  assertEquals(storageRemove?.body.includes("conv-2/b.bin"), true);
  assertEquals(storageRemove?.body.includes('""'), false);
});

Deno.test("delete-account reports fallback cleanup failures instead of ignoring them", async () => {
  const calls = stubFetch((url, method) => {
    if (url.includes("/auth/v1/user")) return new Response(JSON.stringify(authOk), { status: 200 });
    if (url.includes("/storage/v1/object/list/")) return new Response("[]", { status: 200 });
    if (url.includes("/rest/v1/attachments") && method === "GET") return new Response("[]", { status: 200 });
    if (url.includes("/rest/v1/rpc/delete_user_account")) {
      return new Response(JSON.stringify({ message: "rpc failed" }), { status: 500 });
    }
    if (url.includes("/rest/v1/attachments") && method === "DELETE") {
      return new Response(JSON.stringify({ message: "delete failed" }), { status: 500 });
    }
    if (method === "DELETE") return new Response(null, { status: 204 });
    if (method === "PATCH") return new Response(null, { status: 204 });
    return undefined;
  });
  const r = await handler(req());
  assertEquals(r.status, 500);
  const j = await r.json();
  assertEquals(j.error, "Account cleanup failed");
  assertEquals(j.failed_steps.includes("attachments"), true);
  // The auth user must NOT be removed when DB cleanup reported failures.
  assertEquals(calls.some((c) => c.url.includes("/auth/v1/admin/users/user-1")), false);
});
