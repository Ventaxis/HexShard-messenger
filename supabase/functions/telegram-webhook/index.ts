import { serve } from "https://deno.land/std@0.168.0/http/server.ts";
import { getServiceClient } from "../_shared/supabaseClient.ts";

function constantTimeEqual(a: string, b: string): boolean {
  if (a.length !== b.length) {
    return false;
  }
  let diff = 0;
  for (let i = 0; i < a.length; i++) {
    diff |= a.charCodeAt(i) ^ b.charCodeAt(i);
  }
  return diff === 0;
}

async function sha256Hex(text: string): Promise<string> {
  const encoder = new TextEncoder();
  const data = encoder.encode(text);
  const hash = await crypto.subtle.digest("SHA-256", data);
  return Array.from(new Uint8Array(hash))
    .map((b) => b.toString(16).padStart(2, "0"))
    .join("");
}

function isUuidTest(value: string): boolean {
  return /^[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}$/i.test(value);
}

// Challenge minting rate limit per Telegram chat: /start <account uuid> mints a challenge
// for any existing profile, so without a cap one chat could spam rows for every known UUID.
const CHALLENGE_MINT_WINDOW_MS = 5 * 60 * 1000;
const CHALLENGE_MINT_LIMIT = 3;
const challengeMintTimes = new Map<string, number[]>();

// UUID probing rate limit: the already-linked guard answers differently for
// "linked to you" / "linked to another" / "unlinked", which is a link-state
// enumeration oracle if unthrottled (appsec review 2026-11-15).
const UUID_PROBE_WINDOW_MS = 5 * 60 * 1000;
const UUID_PROBE_LIMIT = 10;
const uuidProbeTimes = new Map<string, number[]>();

function escapeHtml(text: string): string {
  return text.replace(/[&<>"']/g, (c) =>
    ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c] ?? c)
  );
}

export async function handler(req: Request): Promise<Response> {
  // Allow GET for webhook health checks
  if (req.method === "GET") {
    return new Response(
      JSON.stringify({ status: "ok", service: "hexshard-telegram-webhook", timestamp: new Date().toISOString() }),
      { status: 200, headers: { "Content-Type": "application/json" } }
    );
  }

  if (req.method !== "POST") {
    return new Response("Method Not Allowed", { status: 405 });
  }

  // 1. Validate Telegram webhook secret token
  const expectedSecret = (Deno.env.get("TELEGRAM_WEBHOOK_SECRET") || Deno.env.get("WEBHOOK_SECRET"))?.trim();
  const receivedSecret = req.headers.get("x-telegram-bot-api-secret-token")?.trim();

  if (expectedSecret) {
    // Compare SHA-256 digests so the comparison leaks no length information about the secret.
    const receivedDigest = await sha256Hex(receivedSecret || "");
    const expectedDigest = await sha256Hex(expectedSecret);
    if (!constantTimeEqual(receivedDigest, expectedDigest)) {
      console.warn("Unauthorized webhook request: missing or mismatched X-Telegram-Bot-Api-Secret-Token");
      return new Response("Unauthorized", { status: 401 });
    }
  } else {
    // Fail-closed even in test environments: a stray APP_ENV=test secret in prod
    // would otherwise unauthenticate the entire webhook (appsec review 2026-11-15).
    console.warn("Unauthorized webhook request: TELEGRAM_WEBHOOK_SECRET is not configured on server");
    return new Response("Unauthorized: Webhook secret not configured", { status: 401 });
  }

  // 2. Validate Telegram Bot Token
  const botToken = (
    Deno.env.get("TELEGRAM_BOT_TOKEN") ||
    Deno.env.get("BOT_TOKEN") ||
    Deno.env.get("HEXSHARD_TELEGRAM_BOT_TOKEN")
  )?.trim();

  if (!botToken) {
    console.error("TELEGRAM_BOT_TOKEN is not configured in Supabase Edge Functions secrets");
    return new Response(
      JSON.stringify({ error: "TELEGRAM_BOT_TOKEN not configured" }),
      { status: 500, headers: { "Content-Type": "application/json" } }
    );
  }

  // 3. Parse incoming webhook payload
  let body: any;
  try {
    body = await req.json();
  } catch (_e) {
    return new Response("Bad Request: Invalid JSON", { status: 400 });
  }

  const updateId = body?.update_id;
  const callbackQuery = body?.callback_query;
  const message = body?.message || body?.edited_message;
  if (!message && !callbackQuery) {
    // Non-text message or update type (e.g. inline query, reaction); acknowledge with 200
    return new Response("OK", { status: 200 });
  }

  // Inline-keyboard presses arrive as callback_query updates: the action rides in
  // .data, the target chat in callback_query.message.chat.
  const isCallback = Boolean(callbackQuery);
  const chatType: string | undefined = isCallback ? callbackQuery.message?.chat?.type : message.chat?.type;
  const rawText: string = isCallback ? String(callbackQuery.data ?? "").trim() : String(message.text ?? "").trim();
  const chatId = isCallback ? callbackQuery.message?.chat?.id : message.chat?.id;
  const telegramUserId = isCallback ? callbackQuery.from?.id : message.from?.id;
  const telegramUsername = message?.from?.username ?? "";

  if (!chatId || !telegramUserId) {
    return new Response("OK", { status: 200 });
  }

  // F009: Strict check - only process verifications in private direct messages with the bot
  if (chatType && chatType !== "private") {
    // Avoid sending verification codes into groups or channels
    if (!isCallback) {
      try {
        await fetch(`https://api.telegram.org/bot${botToken}/sendMessage`, {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify({
            chat_id: chatId,
            text: "⚠️ <b>HexShard Messenger:</b> Пожалуйста, откройте личные сообщения с ботом (@HexShardBot) для подтверждения аккаунта.",
            parse_mode: "HTML",
          }),
        });
      } catch (_e) {}
    }
    return new Response("OK", { status: 200 });
  }

  const supabase = getServiceClient();

  // F008: Deduplicate incoming updates using telegram_processed_updates —
  // covers BOTH text messages and inline-button presses.
  if (updateId != null) {
    const { error: insErr } = await supabase
      .from("telegram_processed_updates")
      .insert({ update_id: updateId });
    if (insErr && (insErr.code === "23505" || insErr.message?.includes("duplicate"))) {
      console.log(`Update ${updateId} already processed; skipping to prevent duplicate processing`);
      return new Response("OK", { status: 200 });
    }
  }

  const sendTgMessage = async (msg: string, replyMarkup?: unknown) => {
    try {
      const resp = await fetch(`https://api.telegram.org/bot${botToken}/sendMessage`, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({
          chat_id: chatId,
          text: msg,
          parse_mode: "HTML",
          ...(replyMarkup ? { reply_markup: replyMarkup } : {}),
        }),
      });
      if (!resp.ok) {
        const errText = await resp.text();
        console.error("Failed to send message via Telegram Bot API:", resp.status, errText);
      }
    } catch (e) {
      console.error("Network error when calling Telegram Bot API:", e);
    }
  };

  const answerCallback = async (callbackQueryId: string) => {
    try {
      await fetch(`https://api.telegram.org/bot${botToken}/answerCallbackQuery`, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ callback_query_id: callbackQueryId }),
      });
    } catch (_e) {}
  };

  const fetchVerifiedLink = async () => {
    const { data } = await supabase
      .from("telegram_links")
      .select("*")
      .eq("telegram_user_id", telegramUserId)
      .eq("verified", true)
      .maybeSingle();
    return data ?? null;
  };

  const mainMenuKeyboard = {
    inline_keyboard: [
      [
        { text: "📋 Статус привязки", callback_data: "menu:status" },
        { text: "🆘 Восстановить вход", callback_data: "menu:recover" },
      ],
      [
        { text: "🔓 Отвязать Telegram", callback_data: "menu:unlink" },
      ],
    ],
  };

  const sendLinkStatus = async () => {
    const link = await fetchVerifiedLink();
    if (!link) {
      await sendTgMessage(
        "📋 <b>Статус:</b> Telegram <b>не привязан</b> к аккаунту HexShard.\n\n" +
        "Чтобы привязать: открой HexShard → Настройки → «Открыть @HexShardBot» и следуй шагам.\n\n" +
        "<i>Not linked to any HexShard account yet.</i>",
        mainMenuKeyboard
      );
      return;
    }
    let username = "";
    try {
      const { data: profile } = await supabase
        .from("profiles")
        .select("username")
        .eq("id", link.account_id)
        .maybeSingle();
      username = profile?.username ?? "";
    } catch (_e) {}
    const safeUsername = escapeHtml(username);
    await sendTgMessage(
      "📋 <b>Статус привязки</b>\n\n" +
      `✅ Telegram <b>привязан</b> к аккаунту HexShard${safeUsername ? `: <b>@${safeUsername}</b>` : ""}\n` +
      `🆔 Telegram ID: <code>${telegramUserId}</code>\n\n` +
      "Коды приходят <b>только</b> при привязке аккаунта — повторная отправка ID новый код не выдаст.\n\n" +
      "<i>Linked and verified. Codes are only sent during linking.</i>",
      mainMenuKeyboard
    );
  };

  const sendUnlinkConfirm = async () => {
    const link = await fetchVerifiedLink();
    if (!link) {
      await sendTgMessage("Нечего отвязывать: Telegram <b>не привязан</b> к аккаунту HexShard.");
      return;
    }
    await sendTgMessage(
      "⚠️ <b>Отвязать Telegram от аккаунта HexShard?</b>\n\n" +
      "После отвязки восстановление входа через бота (/recover) работать <b>не будет</b>, пока ты не привяжешь аккаунт заново.",
      {
        inline_keyboard: [
          [
            { text: "🔓 Да, отвязать", callback_data: "unlink:yes" },
            { text: "❌ Отмена", callback_data: "unlink:no" },
          ],
        ],
      }
    );
  };

  // ---- Inline keyboard callbacks ----
  if (isCallback) {
    const action = rawText;
    if (action === "menu:status" || action === "menu:id") {
      await sendLinkStatus();
    } else if (action === "menu:recover") {
      await sendTgMessage(
        "🆘 <b>Восстановление входа</b>\n\n" +
        "Отправь команду <code>/recover</code> — бот выдаст одноразовый код на 10 минут.\n" +
        "Введи его в HexShard на экране входа."
      );
    } else if (action === "menu:unlink") {
      await sendUnlinkConfirm();
    } else if (action === "unlink:yes") {
      const link = await fetchVerifiedLink();
      if (link) {
        await supabase
          .from("telegram_links")
          .delete()
          .eq("telegram_user_id", telegramUserId)
          .eq("verified", true);
        // SECURITY: invalidate any outstanding recovery ticket for this Telegram identity
        // so a ticket minted before /unlink cannot be redeemed afterwards.
        await supabase
          .from("account_recovery_tickets")
          .update({ is_used: true })
          .eq("telegram_user_id", telegramUserId)
          .eq("is_used", false);
        await sendTgMessage(
          "🔓 <b>Telegram отвязан</b> от аккаунта HexShard.\n\n" +
          "Восстановление через бота больше не работает. Привязать заново: HexShard → Настройки → «Открыть @HexShardBot»."
        );
      } else {
        await sendTgMessage("Нечего отвязывать: Telegram <b>не привязан</b>.");
      }
    } else if (action === "unlink:no") {
      await sendTgMessage("👌 <b>Отменено</b> — ничего не изменилось.");
    }
    await answerCallback(callbackQuery.id);
    return new Response("OK", { status: 200 });
  }

  // Textless private messages (photos, stickers) carry no command — drop silently
  // instead of answering every sticker with the welcome card.
  if (!rawText) {
    return new Response("OK", { status: 200 });
  }

  // Account recovery (S-7): a user who still has a verified Telegram link but lost app
  // access requests a one-time recovery ticket from the bot. The ticket is a 24-byte
  // bearer secret stored only as SHA-256, bound to the linked account, and consumed by
  // telegram-recovery — this flow never touches linking challenges (telegram_challenges).
  if (rawText === "/recover" || rawText.startsWith("/recover ")) {
    const { data: recoveryLink } = await supabase
      .from("telegram_links")
      .select("account_id")
      .eq("telegram_user_id", telegramUserId)
      .eq("verified", true)
      .maybeSingle();

    if (!recoveryLink) {
      await sendTgMessage(
        "⚠️ <b>К этому Telegram не привязан подтверждённый аккаунт HexShard.</b>\n\n<i>No verified HexShard account is linked to this Telegram identity.</i>"
      );
      return new Response("OK", { status: 200 });
    }

    // Durable mint rate limit: max 3 recovery tickets per 5 minutes per Telegram identity.
    const recoveryWindowStart = new Date(Date.now() - 5 * 60 * 1000).toISOString();
    const { count: recoveryMinted } = await supabase
      .from("account_recovery_tickets")
      .select("*", { count: "exact", head: true })
      .eq("telegram_user_id", telegramUserId)
      .gt("created_at", recoveryWindowStart);
    if ((recoveryMinted ?? 0) >= 3) {
      await sendTgMessage(
        "⏳ <b>Слишком много запросов восстановления.</b> Пожалуйста, подождите несколько минут.\n\n<i>Too many recovery requests. Please wait a few minutes.</i>"
      );
      return new Response("OK", { status: 200 });
    }

    // Invalidate prior unused tickets, then mint a fresh single-use one.
    await supabase
      .from("account_recovery_tickets")
      .update({ is_used: true })
      .eq("telegram_user_id", telegramUserId)
      .eq("is_used", false);

    const ticketBytes = new Uint8Array(24);
    crypto.getRandomValues(ticketBytes);
    const ticketId = Array.from(ticketBytes).map((b) => b.toString(16).padStart(2, "0")).join("");
    const ticketHash = await sha256Hex(ticketId);
    const ticketExpires = new Date(Date.now() + 10 * 60 * 1000).toISOString();
    const { error: ticketErr } = await supabase.from("account_recovery_tickets").insert({
      // ticket_id is only a non-secret row identifier; the bearer exists only as hash.
      ticket_id: crypto.randomUUID(),
      account_id: recoveryLink.account_id,
      telegram_user_id: telegramUserId,
      ticket_hash: ticketHash,
      is_used: false,
      expires_at: ticketExpires,
    });
    if (ticketErr) {
      console.error("Failed to mint recovery ticket:", ticketErr);
      await sendTgMessage("❌ <b>Не удалось создать тикет восстановления.</b> Попробуйте позже.");
      return new Response("OK", { status: 200 });
    }
    await sendTgMessage(
      "🔑 <b>Тикет восстановления аккаунта HexShard</b>\n\n" +
      `Код: <code>${ticketId}</code>\n` +
      "Действителен 10 минут и одноразовый. Введите его в HexShard на экране входа.\n" +
      "<i>Никому не передавайте этот код — он даёт доступ к вашему аккаунту.</i>"
    );
    return new Response("OK", { status: 200 });
  }

  // ---- Simple commands: discoverable UI for everything the bot can do ----
  if (rawText === "/help") {
    await sendTgMessage(
      "🤖 <b>HexShard Auth Bot</b> — привязка аккаунта и восстановление входа.\n\n" +
      "<b>Команды:</b>\n" +
      "/status — привязан ли Telegram и к кому\n" +
      "/id — мой Telegram ID и статус привязки\n" +
      "/recover — одноразовый код для входа в HexShard\n" +
      "/unlink — отвязать Telegram от аккаунта\n" +
      "/help — это меню\n\n" +
      "<b>Как привязать аккаунт:</b> HexShard → Настройки → «Открыть @HexShardBot» → жми «Запустить».\n\n" +
      "Коды приходят <b>только при привязке</b>. Просто присланный ID уже привязанного аккаунта код не выдаёт.",
      mainMenuKeyboard
    );
    return new Response("OK", { status: 200 });
  }

  if (rawText === "/id" || rawText === "/status") {
    await sendLinkStatus();
    return new Response("OK", { status: 200 });
  }

  if (rawText === "/unlink") {
    await sendUnlinkConfirm();
    return new Response("OK", { status: 200 });
  }

  // 4. Extract token / challenge ID
  let tokenParam = "";
  if (rawText.startsWith("/start")) {
    const match = rawText.match(/^\/start(?:[=\s_]+(\S+))?/i);
    tokenParam = match?.[1]?.trim() || "";
  } else if (/^[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}$/i.test(rawText)) {
    // Direct UUID sent by user
    tokenParam = rawText;
  } else if (/^[a-f0-9]{24,64}$/i.test(rawText)) {
    // Direct hex challenge token sent by user
    tokenParam = rawText;
  }

  // Owner fix 2026-11-15: sending the account ID of an ALREADY linked account used
  // to mint a fresh code every time, so «коды приходят постоянно» and the user could
  // never tell whether linking succeeded. The verified link is authoritative.
  // SECURITY: apply the guard to BOTH token forms. A hex challenge id resolves to
  // an account_id just like a UUID does; skipping it let an already-linked account
  // be re-minted a code through its challenge id.
  if (isUuidTest(tokenParam) || /^[a-f0-9]{24,64}$/i.test(tokenParam)) {
    const nowMs = Date.now();
    const probes = (uuidProbeTimes.get(String(telegramUserId)) ?? [])
      .filter((t) => nowMs - t < UUID_PROBE_WINDOW_MS);
    if (probes.length >= UUID_PROBE_LIMIT) {
      await sendTgMessage(
        "⏳ <b>Слишком много запросов.</b> Пожалуйста, подождите несколько минут."
      );
      return new Response("OK", { status: 200 });
    }
    probes.push(nowMs);
    uuidProbeTimes.set(String(telegramUserId), probes);

    // Resolve the account this token refers to (UUID directly, hex via challenge row).
    let guardAccountId = isUuidTest(tokenParam) ? tokenParam : "";
    if (!guardAccountId) {
      const { data: tokenChallenge } = await supabase
        .from("telegram_challenges")
        .select("account_id")
        .eq("challenge_id", tokenParam)
        .maybeSingle();
      if (tokenChallenge?.account_id) guardAccountId = String(tokenChallenge.account_id);
    }
    if (guardAccountId) {
      const { data: linkByAccount } = await supabase
        .from("telegram_links")
        .select("*")
        .eq("account_id", guardAccountId)
        .eq("verified", true)
        .maybeSingle();
      if (linkByAccount) {
        if (String(linkByAccount.telegram_user_id) === String(telegramUserId)) {
          await sendTgMessage(
            "✅ Этот аккаунт HexShard <b>уже привязан</b> именно к этому Telegram.\n\n" +
            "Новый код не нужен — всё работает. Проверить: /status",
            mainMenuKeyboard
          );
        } else {
          await sendTgMessage(
            "⛔️ Этот аккаунт HexShard уже привязан к <b>другому Telegram</b>.\n\n" +
            "Если это твой аккаунт — отвяжи его в том Telegram (/unlink) и попробуй снова."
          );
        }
        return new Response("OK", { status: 200 });
      }
      const { data: linkByTelegram } = await supabase
        .from("telegram_links")
        .select("*")
        .eq("telegram_user_id", telegramUserId)
        .eq("verified", true)
        .maybeSingle();
      if (linkByTelegram) {
        await sendTgMessage(
          "ℹ️ Этот Telegram <b>уже привязан</b> к другому аккаунту HexShard.\n\n" +
          "Один Telegram = один аккаунт. Чтобы привязать другой аккаунт — сначала /unlink.",
          mainMenuKeyboard
        );
        return new Response("OK", { status: 200 });
      }
    }
  }

  if (!tokenParam) {
    await sendTgMessage(
      "👋 <b>HexShard Auth Bot (@HexShardBot)</b>\n\n" +
      "Этот бот привязывает Telegram к аккаунту HexShard и помогает восстановить вход.\n\n" +
      "Для привязки: открой <b>HexShard Messenger</b> → Настройки → <b>«Открыть @HexShardBot»</b> → жми «Запустить».\n\n" +
      "Команды: /status, /id, /recover, /unlink, /help\n\n" +
      "<i>Verification codes are only sent during account linking.</i>",
      mainMenuKeyboard
    );
    return new Response("OK", { status: 200 });
  }

  // 5. Locate challenge in database
  // Step A: Search by challenge_id
  let targetChallenge: any = null;

  const { data: challengeById, error: errById } = await supabase
    .from("telegram_challenges")
    .select("*")
    .eq("challenge_id", tokenParam)
    .maybeSingle();

  if (!errById && challengeById) {
    targetChallenge = challengeById;
  }

  // Step B: If not found, check if tokenParam is an account_id (UUID)
  const isUuid = /^[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}$/i.test(tokenParam);
  if (!targetChallenge && isUuid) {
    const { data: challengeByAccount } = await supabase
      .from("telegram_challenges")
      .select("*")
      .eq("account_id", tokenParam)
      .eq("is_used", false)
      .gt("expires_at", new Date().toISOString())
      .order("created_at", { ascending: false })
      .limit(1)
      .maybeSingle();

    if (challengeByAccount) {
      targetChallenge = challengeByAccount;
    } else {
      // Step C: Check if account exists in profiles; if so, dynamically create a challenge
      const { data: profile } = await supabase
        .from("profiles")
        .select("id")
        .eq("id", tokenParam)
        .maybeSingle();

      if (profile) {
        const nowMs = Date.now();
        const stamps = (challengeMintTimes.get(String(telegramUserId)) ?? [])
          .filter((t) => nowMs - t < CHALLENGE_MINT_WINDOW_MS);
        if (stamps.length >= CHALLENGE_MINT_LIMIT) {
          await sendTgMessage(
            "⏳ <b>Слишком много запросов кода.</b>\n\nПожалуйста, подождите несколько минут перед повторной попыткой.\n\n<i>Too many code requests. Please wait a few minutes and try again.</i>"
          );
          return new Response("OK", { status: 200 });
        }
        stamps.push(nowMs);
        challengeMintTimes.set(String(telegramUserId), stamps);

        const randomBytes = new Uint8Array(24);
        crypto.getRandomValues(randomBytes);
        const dynamicChallengeId = Array.from(randomBytes).map((b) => b.toString(16).padStart(2, "0")).join("");
        const dynamicExpires = new Date(Date.now() + 5 * 60 * 1000).toISOString();

        const { data: newChallenge, error: createErr } = await supabase
          .from("telegram_challenges")
          .insert({
            challenge_id: dynamicChallengeId,
            account_id: profile.id,
            expires_at: dynamicExpires,
            attempts: 0,
            max_attempts: 5,
            is_used: false,
          })
          .select("*")
          .single();

        if (!createErr && newChallenge) {
          targetChallenge = newChallenge;
        }
      }
    }
  }

  if (!targetChallenge) {
    await sendTgMessage(
      "⚠️ <b>Ссылка верификации не найдена или недействительна.</b>\n\n" +
      "Пожалуйста, создайте новую ссылку в приложении HexShard Messenger.\n\n" +
      "<i>Verification link was not found or is invalid. Please request a new code in HexShard.</i>"
    );
    return new Response("OK", { status: 200 });
  }

  // 6. Check challenge state
  if (targetChallenge.is_used) {
    await sendTgMessage(
      "⚠️ <b>Эта ссылка уже была использована.</b>\n\n" +
      "Для повторной привязки или обновления запросите новый код в приложении HexShard.\n\n" +
      "<i>This verification link has already been used. Please generate a new one.</i>"
    );
    return new Response("OK", { status: 200 });
  }

  if (new Date(targetChallenge.expires_at) < new Date()) {
    await sendTgMessage(
      "⏱️ <b>Срок действия ссылки истек.</b>\n\n" +
      "Запросите новый код в приложении HexShard Messenger.\n\n" +
      "<i>This verification link has expired. Please request a new code in HexShard.</i>"
    );
    return new Response("OK", { status: 200 });
  }

  if (targetChallenge.attempts >= targetChallenge.max_attempts) {
    await sendTgMessage(
      "⚠️ <b>Превышено максимальное число попыток ввода кода.</b>\n\n" +
      "Пожалуйста, сгенерируйте новый запрос в приложении HexShard.\n\n" +
      "<i>Maximum verification attempts exceeded. Please generate a new challenge.</i>"
    );
    return new Response("OK", { status: 200 });
  }

  // 7. Generate cryptographically secure 6-digit code
  const randomBuffer = new Uint32Array(1);
  crypto.getRandomValues(randomBuffer);
  const codeNumber = 100000 + (randomBuffer[0] % 900000);
  const codeString = codeNumber.toString();
  const codeHash = await sha256Hex(codeString);

  // Extend expiration for a full 5 minutes from code delivery
  const codeExpiresAt = new Date(Date.now() + 5 * 60 * 1000).toISOString();

  // 8. Update challenge with Telegram identity, hashed code, and refreshed expiry
  const { error: updateError } = await supabase
    .from("telegram_challenges")
    .update({
      telegram_user_id: telegramUserId,
      telegram_username: telegramUsername || null,
      code_hash: codeHash,
      // Do NOT reset attempts to 0: preserve attempts count to prevent brute-force attacks via repeated /start
      attempts: targetChallenge.attempts,
      expires_at: codeExpiresAt,
    })
    .eq("challenge_id", targetChallenge.challenge_id)
    .eq("is_used", false);

  if (updateError) {
    console.error("Database error while updating telegram challenge:", updateError);
    await sendTgMessage("❌ Ошибка обработки верификации на сервере. Пожалуйста, попробуйте еще раз.");
    return new Response("OK", { status: 200 });
  }

  // 9. Deliver verification code to user in Telegram
  await sendTgMessage(
    `🔐 <b>HexShard Messenger — Код подтверждения</b>\n\n` +
    `Ваш 6-значный код: <code>${codeString}</code>\n\n` +
    `Введите этот код в приложении HexShard для завершения привязки Telegram.\n` +
    `⏱️ Код действует 5 минут.\n\n` +
    `<i>Your verification code is: <code>${codeString}</code> (expires in 5 minutes).</i>`
  );

  return new Response("OK", { status: 200 });
}

// Do not bind a port when imported for unit tests; the handler is called directly there.
if (Deno.env.get("HEXSHARD_SKIP_SERVE") !== "1") {
  serve(handler);
}
