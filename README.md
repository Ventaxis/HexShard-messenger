# HexShard Messenger

<div align="center">

[![Build HexShard](https://github.com/Ventaxis/HexShard-messenger/actions/workflows/build.yml/badge.svg?branch=main-fixed)](https://github.com/Ventaxis/HexShard-messenger/actions/workflows/build.yml)
[![Release](https://img.shields.io/github/v/release/Ventaxis/HexShard-messenger?style=flat-square&label=release)](https://github.com/Ventaxis/HexShard-messenger/releases)
[![Platform](https://img.shields.io/badge/Platform-Android-brightgreen)](#)
[![Language](https://img.shields.io/badge/Kotlin%20%2B%20TypeScript-blue)](#)
[![Security](https://img.shields.io/badge/Security-audited%20%2B%20tracked-8A2BE2)](docs/SECURITY.md)
[![License](https://img.shields.io/badge/License-MIT-green)](LICENSE)

### **HexShard. Мессенджер, который не знает о тебе ничего.**

**The messenger that knows nothing about you.**

Privacy-first Android messenger: end-to-end encryption with hardware-bound keys,
encrypted local storage, anonymous virtual identities, and a Supabase backend that
only ever sees ciphertext and minimal metadata.

**[📥 Download the latest APK](https://github.com/Ventaxis/HexShard-messenger/releases/latest)**

</div>

---

## What's inside

| | Feature | How it's real |
|---|---|---|
| 🔒 | **End-to-End Encryption** | ECDH P-256 + AES-256-GCM + ECDSA SHA-256; private keys are **non-exportable, hardware-bound** (Android Keystore). Fail-closed: no exportable key, no backup |
| 🧬 | **Encrypted at rest** | SQLCipher (AES-256) local database + EncryptedSharedPreferences, account-scoped |
| 🕵️ | **Minimal third-party surface** | No analytics, no telemetry, no ads — Supabase backend; Firebase Cloud Messaging carries data-only notification pings with only the ping kind (`{ kind }`, never message text, sender or recipient IDs — chat names are resolved locally from the encrypted database), and Google Play Services is used only for FCM and optional location sharing |
| 📞 | **+999 virtual numbers** | Anonymous identities without a phone number or SIM |
| 📨 | **Durable outbox** | Messages survive crashes, offline gaps and retries; idempotent delivery with tombstones |
| 🛡️ | **Signature quarantine** | Messages failing peer-signature verification are withheld (content never displayed) and marked unverified |
| 🤖 | **AI personas** | Ventaxis AI & HexShard AI served by server-governed edge functions on an OpenAI-compatible LLM provider (default Groq; the provider URL, key and model chains are switchable via Supabase secrets `AI_CHAT_URL`, `AI_API_KEY`, `AI_MODELS_VENTAXIS/HEXAGON/VISION` without an app update); each assistant has its **own** settings (temperature, reasoning level, extra instructions) and its own set of reasoning levels — the `ai-models` function probes which `reasoning_effort` values each model accepts at most once per 5 hours (`ai_model_capabilities`), and the UI offers only those levels; strict persona validation, per-user quotas |
| 📡 | **Realtime sync** | Supabase WebSockets with paginated catch-up, per-page cursor checkpointing and token-refresh queueing |
| 📞 | **1:1 P2P calls** | Audio-only WebRTC calls over private Supabase Realtime topics, with microphone foreground service, CallStyle notification, full-screen incoming intent and notification actions; STUN only (no TURN), no video yet |
| 🚫 | **Block & report** | Server-enforced blocking (`blocked_users` + RLS + RPC + trigger guards: DIRECT chats, GROUP deny-send, messages and push), in-app reporting from the chat list, chat header, message long-press and peer profile (reason + up to 500 characters of details; a specific message can be reported from a DIRECT chat), a "Blocked" list in Settings, and an admin moderation edge function with an append-only audit log |
| 💬 | **Chat UX: reactions, replies, mute & archive** | One-tap emoji reactions under message bubbles (one reaction per user per message via `add_message_reaction` / `remove_message_reaction` RPCs, mirrored to all members in real time, 20 distinct reactions per message cap); per-member chat controls: mute (suppresses message push alerts), archive (collapsible archive section in the chat list) and mark-as-unread, persisted through `set_conversation_settings`; quoted replies with metadata (tap to jump to the original), forward attribution, an "edited" marker and local-only delete-for-me carried inside the E2EE envelope; persistent per-chat drafts with a "Draft:" preview in the chat list; emoji panel; local plain-text chat export; peer typing indicator and online presence over the private call pair topic with a privacy toggle in Settings |
| 🔐 | **App lock & privacy shield** | Optional PIN (PBKDF2-HmacSHA256) + platform biometrics on launch/background, and a toggle for FLAG_SECURE screenshot/recents protection |
| 🔑 | **Password recovery** | Forgot-password flow via single-use Telegram recovery ticket to a new password, revoking sessions; requires a linked Telegram account |
| 📎 | **Encrypted media** | Images, video, voice notes and files encrypted end-to-end (streaming AES-GCM, strict MIME allow-list); avatars and profile backgrounds are public by design |
| ✅ | **Safety number** | Out-of-band key verification derived from both identity keys; follows the served outbound key and warns on key change |
| ✈️ | **Telegram linking** | Optional @HexShardBot linking via a 6-digit challenge, and unlinking |
| 🔄 | **Self-update & themes** | SHA-256 + pinned release-certificate verified APK updates from the official GitHub release; 4 crystal themes (dark/light) and 4 launcher icons |

## Architecture

- **Client**: 100% Kotlin, single Activity, Jetpack Compose (Material 3), Room + SQLCipher (`sqlcipher-android` 4.22.0), manual Dagger `AppComponent`, CameraX, zxing, WebRTC 1.3.10; Android 12+ (minSdk 31 — hardware ECDH key agreement in Keystore); 64-bit native libraries are 16 KB page-size aligned
- **Backend**: 15 Deno edge functions — Telegram bot webhook + linking (challenge/verify/unlink) and recovery tickets + password reset, virtual numbers (reserve/confirm), AI proxy with quota, AI model capability probing, data-only push pings (kind only), account deletion, username update with login-email sync, developer mode, moderation admin (`moderation-admin`: JWT + allowlist, report list/get/update, audit log)
- **Database**: PostgreSQL with strict RLS — every RPC is `auth.uid()`-checked; recovery uses dedicated single-use tickets
- **CI/CD**: every push and PR to `main-fixed` runs unit tests (Robolectric) + edge-function tests (Deno); every `v*` tag (checked against `versionName` and a positive `versionCode`) auto-publishes a GitHub Release with an installable APK

## Security

Security is tracked, audited and honest — see [docs/SECURITY.md](docs/SECURITY.md) for the
full posture, the verified strengths and every known trade-off (nothing is silently ignored).

Highlights: hardware-key fail-closed design · HMAC integrity before GCM decryption ·
TOFU peer-key pinning with quarantine · webhook secrets compared as SHA-256 digests ·
single-use atomic challenges · independent security audits with no CRITICAL/HIGH findings.

## Testing

- `app/src/test` — 32 JUnit/Robolectric suites (crypto safety, vault preservation, safety number, sync cursors, MIME/legacy attachment policy, AI pipeline, call signaling, virtual number identity, deletion, moderation repository, message reactions, message payload envelope, chat list index, chat drafts, chat text utils)
- `supabase/functions/_tests` — 125 Deno tests for the edge functions (persona validation, webhook auth, recovery tickets, password reset, surface push payload, username update, account deletion, developer mode, rate limits, moderation admin, AI model capabilities)
- Both suites run in CI on pushes/PRs to `main-fixed` and before every release

## License

This project is licensed under the [MIT License](LICENSE).

Copyright (c) 2026 Ventaxis (Ventaxis Corp)
