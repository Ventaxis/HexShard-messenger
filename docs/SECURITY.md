# Security posture — HexShard Messenger

Living document, updated after each audit round. Last audit round: **2026-12-25** (two review subagents: messenger flows + security; production Supabase inspected and converged with migrations). Earlier full audit: 2026-11-07 (two independent auditors: Android client, Supabase backend).

## Verified strengths

- E2EE: ECDH P-256 + AES-256-GCM (128-bit tag, 12-byte IV) + ECDSA SHA-256; v3 envelope with AAD context binding; HMAC integrity check runs **before** GCM decryption
- Hardware Keystore keys, non-exportable, fail-closed (`HardwareKeyNonExportableException`); PBKDF2 600k for backup derivation, constant-time HMAC compare, zeroize on buffers
- TOFU peer-key pinning with quarantine: messages failing signature verification are never shown, they raise a Security Alert
- Local storage: SQLCipher (AES-256) + EncryptedSharedPreferences, fail-closed on master-key failure (`SecurityException`, no plaintext fallback in production)
- Transport: HTTPS only (`usesCleartextTraffic="false"`), no trust-all SSL, no WebView, no JS bridges; QR content strictly validated (`^[a-zA-Z0-9_-]{32,2048}$`) and never opened as URL/intent
- Logging: production build mutes all Timber output; debug-only DebugTree; no tokens/JWT/decrypted payloads logged
- Edge functions: webhook secrets compared as SHA-256 digests (no length leak), single-use atomic challenges, strict persona validation
- No analytics, no telemetry, no ads — the server only ever sees ciphertext and opaque metadata. Push notifications use Firebase Cloud Messaging for content-free pings (FCM device token and ping kind only; message text never reaches Firebase), and optional location sharing uses Google Play Services' fused location provider on the device

## Known trade-offs (tracked, not silently ignored)

| ID | Finding | Severity | Decision |
|---|---|---|---|
| S-1 | Keystore keys are not bound to biometric/PIN (`setUserAuthenticationRequired(false)`) — anyone who unlocks the device can decrypt | MEDIUM | Deferred: requires BiometricPrompt UX in unlock/backup flows. Planned before public release (2.0.0) |
| S-2 | TOFU pins the first peer key with no out-of-band verification — first contact trusts the server | MEDIUM | Deferred: needs a safety-number comparison UI. Planned with S-1 |
| S-3 | No TLS certificate pinning (shared Supabase infrastructure makes upstream pinning fragile) — rogue-CA MITM could swap a peer key at first TOFU contact | MEDIUM | Accepted risk until a dedicated proxy/domain with pinned CA exists; mitigated by server-side RLS and signature quarantine |
| S-4 | Legacy raw-shared-secret attachment decryption fallback still reachable (pre-v3 items) | MEDIUM | Deferred: needs server-side version flag + migration window before removal |
| S-5 | PBKDF2 legacy 100k-iteration read fallback for old backups | LOW | Kept for backward compatibility of old backup reads; new backups use 600k |
| S-6 | Fine location permission for the location-sharing feature | LOW | Feature requires precise coordinates; re-evaluate if the feature scope changes |
| S-7 | Recovery and linking share `telegram_challenges`: a consumed recovery attempt burns the pending linking challenge and vice versa | MEDIUM | **Fixed in v1.5.0**: bot `/recover` mints one-time tickets into the service-only `account_recovery_tickets` table (SHA-256-hashed bearer id, account-bound, 10-min TTL); `telegram-recovery` consumes them via CAS and never touches linking challenges. Client recovery-UX (issuing a session after identity proof) is a separate product decision, not a security gap |
| S-8 | Challenge-minting rate limit (webhook `/start <uuid>`) is per-isolate in-memory; multi-isolate bypass possible | MEDIUM→LOW | Fixed in v1.4.0 as an in-window cap (3 mints / 5 min / chat). **v1.5.0**: `/recover` minting is durably limited (DB count query, 3 per 5 min per Telegram identity); `/start` minting keeps the in-memory cap because challenges are minted before a Telegram identity binds to the row — a durable guard there needs a schema change, tracked for the next migration round |
| S-9 | `profiles` (incl. public_key/signing_key) readable by all authenticated users via `USING (true)` policy | LOW | Accepted by design: a messenger needs peer-key discovery; only public material is exposed |

## Audit history

- **2026-11-07 (pre-1.4.0):** Android — no CRITICAL/HIGH, 4 MEDIUM (S-1..S-4), 3 LOW (S-5, S-6, backup-error-body logging → fixed same day). Backend — no CRITICAL/HIGH: delete-account ignores client-supplied ids and uses the JWT identity; all RPCs are `auth.uid()`-checked; 3 MEDIUM (S-7, S-8, recovery attempts TOCTOU → **fixed same day** via atomic CAS bump), 3 LOW (PostgREST id interpolation → **fixed same day** via regex guards; web-context system-role injection surface → **fixed same day** as delimited untrusted user message; S-9).
- **2026-12-25 (v1.17.7):** Production was found drifted from the repository: the 2026-12-23 migrations had never been applied (push rate limits, share-token hardening, service-role-only quota/dev RPCs, `reserved_usernames` table completely missing → every username rename failed with `lookup_failed`) and several edge functions ran stale code. All of it was converged via the Management API + function redeploys, and a round-2 migration added: `reserved_usernames` with a fixed `enforce_reserved_usernames` trigger (NULL `reserved_for` now blocks authenticated/anon claims), `protect_conversation_immutability` (clients cannot PATCH `type`/`current_sequence`/participants), attachment `storage_path` prefix validation + uniqueness, and server-side normalization of client-supplied `encryption_version=0`. Client-side: Keystore HMAC keygen now declares `DIGEST_SHA256` (new accounts were left keyless on OEM builds), key generation is split per-key, key caches can be force-refreshed after a failed decrypt, outbox/sync are resilient, FCM token is detached on logout, FileProvider paths narrowed, AI-backup import checks the envelope accountId, call signaling drops spoofed `fromUid`. `minSdk` raised to 31 (hardware ECDH key agreement, `PURPOSE_AGREE_KEY`, exists only from API 31). Not covered by this round: attachments remain unsigned (S-4 family), TOFU pinning choice unchanged (S-2), no on-device test was performed by the auditor.
