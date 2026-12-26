// Unit tests for the reset-password edge function and the username-triggered
// recovery request branch in telegram-recovery.
// Run: deno test -A supabase/functions/_tests/
// Supabase REST / Auth admin / Telegram Bot API are stubbed via globalThis.fetch.

import { assertEquals } from "https://deno.land/std@0.168.0/testing/asserts.ts";

Deno.env.set("HEXSHARD_SKIP_SERVE", "1");
Deno.env.set("SUPABASE_URL", "https://stub.supabase.co");
Deno.env.set("SUPABASE_ANON_KEY", "stub-anon-key");
Deno.env.set("SUPABASE_SERVICE_ROLE_KEY", "stub-service-key");

const { handler } = await import("../reset-password/index.ts");
const { handler: recoveryHandler } = await import("../telegram-recovery/index.ts");

const originalFetch = globalThis.fetch;

const GOOD_TICKET = "a".repeat(48);
const ACCOUNT_ID = "11111111-1111-1111-1111-111111111111";
const TG_ID = 987654321;

type Call = { url: string; method: string; body: any };

function json(obj: unknown, status = 200, headers: Record<string, string> = {}): Response {
  return new Response(JSON.stringify(obj), {
    status,
    headers: { "content-type": "application/json", ...headers },
  });
}

async function sha256Hex(text: string): Promise<string> {
  const data = new TextEncoder().encode(text);
  const hash = await crypto.subtle.digest("SHA-256", data);
  return Array.from(new Uint8Array(hash)).map((b) => b.toString(16).padStart(2, "0")).join("");
}

function ticketRow(overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    ticket_id: crypto.randomUUID(),
    account_id: ACCOUNT_ID,
    telegram_user_id: TG_ID,
    ticket_hash: "x".repeat(64),
    is_used: false,
    expires_at: new Date(Date.now() + 10 * 60 * 1000).toISOString(),
    ...overrides,
  };
}

function validBody(overrides: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    ticket_id: GOOD_TICKET,
    username: "Alice",
    new_password: "newPassw0rd!",
    ...overrides,
  };
}

function resetRequest(body: unknown, method = "POST"): Request {
  return new Request("https://stub.supabase.co/functions/v1/reset-password", {
    method,
    headers: { "content-type": "application/json" },
    body: method === "GET" ? undefined : JSON.stringify(body),
  });
}

interface StubOpts {
  ticket?: Record<string, unknown> | null;
  link?: Record<string, unknown> | null;
  profile?: Record<string, unknown> | null;
  /** Rows returned by the conditional ticket PATCH; null/[] simulates a lost CAS race. */
  consumeRows?: unknown[] | null;
  adminFail?: boolean;
  rpcFail?: boolean;
}

function installStub(opts: StubOpts = {}): Call[] {
  const calls: Call[] = [];
  const ticket = "ticket" in opts ? opts.ticket : ticketRow();
  const link = "link" in opts
    ? opts.link
    : { account_id: ACCOUNT_ID, telegram_user_id: TG_ID, verified: true };
  const profile = "profile" in opts
    ? opts.profile
    : { id: ACCOUNT_ID, username: "Alice", normalized_username: "alice" };
  const consumeRows = "consumeRows" in opts
    ? opts.consumeRows
    : [{ ticket_hash: "x".repeat(64) }];

  globalThis.fetch = ((input: string | URL | Request, init?: RequestInit): Promise<Response> => {
    const url = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url;
    const method = (init?.method ?? "GET").toUpperCase();
    let body: any;
    if (init?.body) {
      try { body = JSON.parse(String(init.body)); } catch { body = undefined; }
    }
    calls.push({ url, method, body });

    if (url.includes("/rest/v1/account_recovery_tickets")) {
      if (method === "GET") return Promise.resolve(json(ticket));
      if (method === "PATCH") {
        if (url.includes("ticket_hash=eq.")) {
          return Promise.resolve(json(consumeRows ?? []));
        }
        // Sibling-ticket invalidation after a successful reset.
        return Promise.resolve(new Response(null, { status: 204 }));
      }
      return Promise.resolve(json({ message: "unexpected ticket method" }, 500));
    }
    if (url.includes("/rest/v1/telegram_links")) return Promise.resolve(json(link ?? null));
    if (url.includes("/rest/v1/profiles")) return Promise.resolve(json(profile ?? null));
    if (url.includes("/rest/v1/rpc/revoke_user_sessions")) {
      if (opts.rpcFail) return Promise.resolve(json({ message: "rpc failed" }, 500));
      return Promise.resolve(json(2));
    }
    if (url.includes("/auth/v1/admin/users/") && method === "PUT") {
      if (opts.adminFail) {
        return Promise.resolve(json({ code: "unexpected_failure", message: "boom" }, 500));
      }
      return Promise.resolve(json({ id: ACCOUNT_ID }));
    }
    return Promise.resolve(json({ message: "stub" }, 500));
  }) as typeof fetch;

  return calls;
}

Deno.test("reset-password changes the password after CAS-consuming the ticket and revokes sessions", async () => {
  const calls = installStub();
  try {
    const res = await handler(resetRequest(validBody()));
    assertEquals(res.status, 200);
    assertEquals(await res.json(), { ok: true });

    const expectedHash = await sha256Hex(GOOD_TICKET);
    const ticketRead = calls.find((c) => c.method === "GET" && c.url.includes("/rest/v1/account_recovery_tickets"));
    assertEquals(!!ticketRead, true);
    assertEquals(ticketRead?.url.includes(`ticket_hash=eq.${expectedHash}`), true, "lookup must use SHA-256 digest");
    assertEquals(ticketRead?.url.includes(GOOD_TICKET), false, "plaintext ticket must never be sent to the DB");

    const consumeIdx = calls.findIndex((c) =>
      c.method === "PATCH" && c.url.includes("/rest/v1/account_recovery_tickets") &&
      c.url.includes("ticket_hash=eq.")
    );
    assertEquals(consumeIdx >= 0, true, "ticket must be CAS-consumed");
    const consume = calls[consumeIdx];
    assertEquals(consume.url.includes("is_used=eq.false"), true, "single-use must be a conditional update");
    assertEquals(consume.body.is_used, true);
    assertEquals(consume.body.used_for, "password_reset");

    const adminIdx = calls.findIndex((c) => c.method === "PUT" && c.url.includes(`/auth/v1/admin/users/${ACCOUNT_ID}`));
    assertEquals(adminIdx > consumeIdx, true, "password update must happen after ticket consumption");
    assertEquals(calls[adminIdx].body?.password, "newPassw0rd!");

    const rpcIdx = calls.findIndex((c) => c.url.includes("/rest/v1/rpc/revoke_user_sessions"));
    assertEquals(rpcIdx > adminIdx, true, "sessions must be revoked after the password change");
    assertEquals(calls[rpcIdx].body?.p_user_id, ACCOUNT_ID);
  } finally {
    globalThis.fetch = originalFetch;
  }
});

Deno.test("reset-password rejects a too-short or too-long password before consuming the ticket", async () => {
  for (const badPassword of ["short", "x".repeat(129)]) {
    const calls = installStub();
    try {
      const res = await handler(resetRequest(validBody({ new_password: badPassword })));
      assertEquals(res.status, 400);
      assertEquals((await res.json()).error, "invalid_password");
      assertEquals(calls.some((c) => c.url.includes("/account_recovery_tickets")), false);
      assertEquals(calls.some((c) => c.url.includes("/auth/v1/admin/users/")), false);
    } finally {
      globalThis.fetch = originalFetch;
    }
  }
});

Deno.test("reset-password rejects an unknown ticket without touching auth", async () => {
  const calls = installStub({ ticket: null });
  try {
    const res = await handler(resetRequest(validBody()));
    assertEquals(res.status, 404);
    assertEquals((await res.json()).error, "ticket_not_found");
    assertEquals(calls.some((c) => c.method === "PATCH"), false);
    assertEquals(calls.some((c) => c.url.includes("/auth/v1/admin/users/")), false);
  } finally {
    globalThis.fetch = originalFetch;
  }
});

Deno.test("reset-password rejects a malformed ticket", async () => {
  const calls = installStub();
  try {
    const res = await handler(resetRequest(validBody({ ticket_id: "not-a-hex-ticket" })));
    assertEquals(res.status, 400);
    assertEquals((await res.json()).error, "invalid_ticket_format");
    assertEquals(calls.length, 0);
  } finally {
    globalThis.fetch = originalFetch;
  }
});

Deno.test("reset-password rejects an expired ticket without consuming it", async () => {
  const calls = installStub({
    ticket: ticketRow({ expires_at: new Date(Date.now() - 60 * 1000).toISOString() }),
  });
  try {
    const res = await handler(resetRequest(validBody()));
    assertEquals(res.status, 400);
    assertEquals((await res.json()).error, "ticket_expired");
    assertEquals(calls.some((c) => c.method === "PATCH"), false);
    assertEquals(calls.some((c) => c.url.includes("/auth/v1/admin/users/")), false);
  } finally {
    globalThis.fetch = originalFetch;
  }
});

Deno.test("reset-password rejects an already used ticket", async () => {
  const calls = installStub({ ticket: ticketRow({ is_used: true }) });
  try {
    const res = await handler(resetRequest(validBody()));
    assertEquals(res.status, 400);
    assertEquals((await res.json()).error, "ticket_used");
    assertEquals(calls.some((c) => c.method === "PATCH"), false);
    assertEquals(calls.some((c) => c.url.includes("/auth/v1/admin/users/")), false);
  } finally {
    globalThis.fetch = originalFetch;
  }
});

Deno.test("reset-password rejects a replay that loses the CAS race (reused ticket)", async () => {
  const calls = installStub({ consumeRows: [] });
  try {
    const res = await handler(resetRequest(validBody()));
    assertEquals(res.status, 400);
    assertEquals((await res.json()).error, "ticket_used");
    assertEquals(calls.some((c) => c.url.includes("/auth/v1/admin/users/")), false);
  } finally {
    globalThis.fetch = originalFetch;
  }
});

Deno.test("reset-password rejects an unauthenticated call without a ticket", async () => {
  const calls = installStub();
  try {
    const res = await handler(resetRequest({ username: "Alice", new_password: "newPassw0rd!" }));
    assertEquals(res.status, 401);
    assertEquals((await res.json()).error, "unauthorized");
    assertEquals(calls.length, 0);
  } finally {
    globalThis.fetch = originalFetch;
  }
});

Deno.test("reset-password rejects non-POST methods", async () => {
  const calls = installStub();
  try {
    const res = await handler(resetRequest(undefined, "GET"));
    assertEquals(res.status, 405);
    assertEquals(calls.length, 0);
  } finally {
    globalThis.fetch = originalFetch;
  }
});

Deno.test("reset-password refuses when the Telegram link is no longer live", async () => {
  const calls = installStub({ link: null });
  try {
    const res = await handler(resetRequest(validBody()));
    assertEquals(res.status, 403);
    assertEquals((await res.json()).error, "telegram_not_linked");
    assertEquals(calls.some((c) => c.method === "PATCH"), false);
    assertEquals(calls.some((c) => c.url.includes("/auth/v1/admin/users/")), false);
  } finally {
    globalThis.fetch = originalFetch;
  }
});

Deno.test("reset-password rejects a username that does not match the ticket's account", async () => {
  const calls = installStub({
    profile: { id: ACCOUNT_ID, username: "Alice", normalized_username: "alice" },
  });
  try {
    const res = await handler(resetRequest(validBody({ username: "Bob" })));
    assertEquals(res.status, 400);
    assertEquals((await res.json()).error, "username_mismatch");
    assertEquals(calls.some((c) => c.method === "PATCH"), false);
    assertEquals(calls.some((c) => c.url.includes("/auth/v1/admin/users/")), false);
  } finally {
    globalThis.fetch = originalFetch;
  }
});

Deno.test("reset-password returns a generic error when the auth admin update fails", async () => {
  installStub({ adminFail: true });
  try {
    const res = await handler(resetRequest(validBody()));
    assertEquals(res.status, 500);
    const body = await res.json();
    assertEquals(body.error, "password_update_failed");
    assertEquals(JSON.stringify(body).includes("newPassw0rd!"), false);
  } finally {
    globalThis.fetch = originalFetch;
  }
});

Deno.test("reset-password still succeeds when best-effort session revocation fails", async () => {
  const calls = installStub({ rpcFail: true });
  try {
    const res = await handler(resetRequest(validBody()));
    assertEquals(res.status, 200);
    assertEquals(await res.json(), { ok: true });
    assertEquals(calls.some((c) => c.url.includes("/rest/v1/rpc/revoke_user_sessions")), true);
  } finally {
    globalThis.fetch = originalFetch;
  }
});

// --- Username-triggered request branch in telegram-recovery ---

function recoveryRequest(body: unknown): Request {
  return new Request("https://stub.supabase.co/functions/v1/telegram-recovery", {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify(body),
  });
}

interface RecoveryStubOpts {
  profile?: Record<string, unknown> | null;
  link?: Record<string, unknown> | null;
  mintedInWindow?: number;
}

function installRecoveryRequestStub(opts: RecoveryStubOpts = {}) {
  const calls: Call[] = [];
  const telegramMessages: string[] = [];
  const minted = opts.mintedInWindow ?? 0;

  globalThis.fetch = ((input: string | URL | Request, init?: RequestInit): Promise<Response> => {
    const url = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url;
    const method = (init?.method ?? "GET").toUpperCase();
    let body: any;
    if (init?.body) {
      try { body = JSON.parse(String(init.body)); } catch { body = undefined; }
    }
    calls.push({ url, method, body });

    if (url.includes("api.telegram.org") && url.includes("sendMessage")) {
      telegramMessages.push(String(body?.text ?? ""));
      return Promise.resolve(json({ ok: true }));
    }
    if (url.includes("/rest/v1/profiles")) return Promise.resolve(json(opts.profile ?? null));
    if (url.includes("/rest/v1/telegram_links")) return Promise.resolve(json(opts.link ?? null));
    if (url.includes("/rest/v1/account_recovery_tickets")) {
      if (method === "GET" || method === "HEAD") {
        const range = minted > 0 ? `0-${minted - 1}/${minted}` : "*/0";
        return Promise.resolve(json([], 200, { "content-range": range }));
      }
      if (method === "PATCH") return Promise.resolve(new Response(null, { status: 204 }));
      if (method === "POST") return Promise.resolve(json(body, 201));
    }
    return Promise.resolve(json({ message: "stub" }, 500));
  }) as typeof fetch;

  return { calls, telegramMessages };
}

Deno.test("telegram-recovery username request sends a single-use ticket to the linked Telegram chat", async () => {
  const prevToken = Deno.env.get("TELEGRAM_BOT_TOKEN");
  Deno.env.set("TELEGRAM_BOT_TOKEN", "stub-bot-token");
  const { calls, telegramMessages } = installRecoveryRequestStub({
    profile: { id: ACCOUNT_ID },
    link: { telegram_user_id: TG_ID, verified: true },
  });
  try {
    const res = await recoveryHandler(recoveryRequest({ username: "@Alice" }));
    assertEquals(res.status, 200);
    assertEquals(await res.json(), { requested: true });

    const insert = calls.find((c) => c.method === "POST" && c.url.includes("/rest/v1/account_recovery_tickets"));
    assertEquals(!!insert, true, "a recovery ticket must be minted");
    assertEquals(insert?.body?.account_id, ACCOUNT_ID);
    assertEquals(insert?.body?.telegram_user_id, TG_ID);
    assertEquals(insert?.body?.is_used, false);
    assertEquals(typeof insert?.body?.ticket_hash, "string");
    assertEquals(String(insert?.body?.ticket_hash).length, 64);

    const msg = telegramMessages.find((t) => t.includes("Восстановление пароля")) ?? "";
    const bearer = msg.match(/<code>([a-f0-9]{48})<\/code>/)?.[1] ?? "";
    assertEquals(bearer.length, 48, "bot must deliver the bearer ticket to its owner");
    assertEquals(await sha256Hex(bearer), insert?.body?.ticket_hash, "DB stores only the SHA-256 of the ticket");
  } finally {
    globalThis.fetch = originalFetch;
    if (prevToken === undefined) Deno.env.delete("TELEGRAM_BOT_TOKEN");
    else Deno.env.set("TELEGRAM_BOT_TOKEN", prevToken);
  }
});

Deno.test("telegram-recovery username request does not reveal whether a username exists or is linked", async () => {
  const prevToken = Deno.env.get("TELEGRAM_BOT_TOKEN");
  Deno.env.set("TELEGRAM_BOT_TOKEN", "stub-bot-token");
  try {
    for (const opts of [
      { profile: null }, // unknown username
      { profile: { id: ACCOUNT_ID }, link: null }, // existing account, no Telegram link
    ] as RecoveryStubOpts[]) {
      const { calls, telegramMessages } = installRecoveryRequestStub(opts);
      try {
        const res = await recoveryHandler(recoveryRequest({ username: "Alice" }));
        assertEquals(res.status, 200);
        assertEquals(await res.json(), { requested: true });
        assertEquals(telegramMessages.length, 0, "no Telegram message for unknown/unlinked accounts");
        assertEquals(
          calls.some((c) => c.method === "POST" && c.url.includes("/rest/v1/account_recovery_tickets")),
          false,
          "no ticket may be minted for unknown/unlinked accounts",
        );
      } finally {
        globalThis.fetch = originalFetch;
      }
    }
  } finally {
    if (prevToken === undefined) Deno.env.delete("TELEGRAM_BOT_TOKEN");
    else Deno.env.set("TELEGRAM_BOT_TOKEN", prevToken);
  }
});

Deno.test("telegram-recovery username request respects the rate limit silently", async () => {
  const prevToken = Deno.env.get("TELEGRAM_BOT_TOKEN");
  Deno.env.set("TELEGRAM_BOT_TOKEN", "stub-bot-token");
  const { calls, telegramMessages } = installRecoveryRequestStub({
    profile: { id: ACCOUNT_ID },
    link: { telegram_user_id: TG_ID, verified: true },
    mintedInWindow: 3,
  });
  try {
    const res = await recoveryHandler(recoveryRequest({ username: "Alice" }));
    assertEquals(res.status, 200);
    assertEquals(await res.json(), { requested: true });
    assertEquals(telegramMessages.length, 0);
    assertEquals(
      calls.some((c) => c.method === "POST" && c.url.includes("/rest/v1/account_recovery_tickets")),
      false,
    );
  } finally {
    globalThis.fetch = originalFetch;
    if (prevToken === undefined) Deno.env.delete("TELEGRAM_BOT_TOKEN");
    else Deno.env.set("TELEGRAM_BOT_TOKEN", prevToken);
  }
});

Deno.test("telegram-recovery username request rejects malformed usernames", async () => {
  const prevToken = Deno.env.get("TELEGRAM_BOT_TOKEN");
  Deno.env.set("TELEGRAM_BOT_TOKEN", "stub-bot-token");
  const { calls } = installRecoveryRequestStub();
  try {
    const res = await recoveryHandler(recoveryRequest({ username: "bad name!" }));
    assertEquals(res.status, 400);
    assertEquals(calls.length, 0);
  } finally {
    globalThis.fetch = originalFetch;
    if (prevToken === undefined) Deno.env.delete("TELEGRAM_BOT_TOKEN");
    else Deno.env.set("TELEGRAM_BOT_TOKEN", prevToken);
  }
});

// Restore the original fetch even if a test assertion throws mid-flight.
Deno.test("restore fetch", () => {
  globalThis.fetch = originalFetch;
});
