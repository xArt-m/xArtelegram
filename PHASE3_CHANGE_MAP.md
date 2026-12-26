# Phase 3 change map — presented before coding (conditions 5, 6, 7)

Rule for this phase: **additive only.** No existing file is modified; nothing is
wired into the running app yet; the previous version and backup tag are untouched.
Every phase gets its own commit and a verifiable CI build.

## 1. New files (package `org.telegram.messenger.shadservice`)

| File | Responsibility | Evidence basis |
|---|---|---|
| `config/ShadServiceConfig.java` | DC discovery URL, wire `api_version:"6"`, client identity string, timeouts, page caps | Discovery host + UA string device-proven in 2.1.2 login |
| `diag/ShadDiagnostics.java` | Safe logging: stage + whitelisted fields only (method, host, HTTP code, field names, lengths, exception class). Never secrets | 2.1.2 audit whitelist |
| `errors/ShadException.java` | Typed failures (`NETWORK`, `INVALID_AUTH`, `PROTOCOL`, `INVALID_INPUT`, …) — no secret-bearing messages | Legacy typed kinds, rewritten |
| `crypto/WireCrypto.java` | v6 wire crypto: regex-free PEM parse (PKCS#8 + PKCS#1 CRT fallback), OAEP decrypt probes (named transforms only), passphrase derivation, AES-256-CBC encrypt, RSA-SHA256 sign, RSA-2048 keygen | Protocol facts §6a of audit; build lessons §6b (ICU ban, `RSAPrivateCrtKeySpec`, no `OAEPParameterSpec`) |
| `transport/ShadTransport.java` | DC discovery (30-min cache, rotation), authenticated request, outer+inner status validation, `Proxy.NO_PROXY` everywhere, timeouts | MAXRubika/legacy transport contract |
| `session/ShadSession.java` | Session data holder (`auth`, `guid`, private-key PEM, UA, phone) — never logged | v6 session shape |
| `session/SessionStore.java` | Storage **interface** (save/load/delete/list). Encrypted impl lands Phase 4 (needs `androidx.security-crypto`, absent today — adding deps is its own gated step) | SPEC §6 secure storage |
| `model/AppUser.java` | userGuid, first/last/name, username, bio, phone, verified, deleted, avatarUrl, onlineStatusType | shadism `types/user.py` field-by-field |
| `model/AppConversation.java` | accountId, objectGuid, kind (DM/GROUP/CHANNEL/BOT/SERVICE), title, peerUserGuid, username, phone, description, memberCount, unseenCount, avatarUrl, isDeleted, lastMessage | shadism `types/chat.py` + MAXRubika guid-prefix dispatch (u/b/c/g/s) |
| `model/AppContact.java` | accountId + user fields (server contacts are source of truth) | shadism unwrap `contact.user`; MAXRubika `getContacts` |
| `model/AppMessage.java` | accountId, chatGuid, messageId (String), authorGuid, text, type, replyToMessageId, edited, timeMillis (parsed only if server sends it), attachment (nullable), rawJson preserved | shadism `types/message.py` `from_dict` exactly |
| `model/AppAttachment.java` | fileId, accessHashRec, fileName, mimeType, sizeBytes, width, height — **nullable/-1 unless the server payload provides them** | Transport headers evidence; sub-fields Phase-7 device-gated, never invented |
| `model/AppReaction.java` | reactionId; count/isMine stay unset (-1/false) until Phase 7 evidence | `getAvailableReactions` exists; payload shape gated |
| `model/AppAccount.java` | Local account identity: localId, phoneNumber, ownUserGuid (once known), createdAt. No protocol fields assumed | SPEC §3/§7 account ownership |
| `sync/AccountRuntime.java` | **Per-account isolation unit** (see §3): own serial executor, own backoff/health state, explicit session reference. No static/global session state anywhere | Condition 6 |

## 2. Reusable as-is (not touched in Phase 3)
Entire Telegram UI layer (`ui/`), `AndroidX`/`org.json`/JCA platform APIs,
non-network natives (ffmpeg/lottie/image/sqlite). ~650 TLRPC-importing UI files are
*consumers of the presentation mapper* from Phase 5 onward — goal is backend removal,
not blind deletion (condition 1).

## 3. Files needing change — Phase 3: **none**
Integration starts Phase 4, each with its own presented change map:
`ApplicationLoader` (init order), `LaunchActivity`/`LoginActivity` (auth seam),
`ConnectionsManager` guard replacement, then controllers (Ph.5–8), then
Telegram-surface removal incl. manifest/FCM (Ph.9).

## 4. Forbidden to change in Phase 3
All existing files. Legacy `messenger/shad/` + `messenger/xart/` frozen as reference.
Backup tag `backup/pre-rebuild-v2.1.3` and app version (205/2.1.3) untouched —
Phase 3 changes no user-visible behavior.

## 5. Condition 6 — multi-account isolation design (enforced now, used later)
1. One `AccountRuntime` per account: single-thread executor → per-account ordering,
   zero cross-account queue contention.
2. Transport is stateless per request; the *caller's* session is passed explicitly.
   There is no "current session" global to leak between accounts.
3. Every model carries `accountId`; every dedupe key is `accountId|chatGuid|messageId`.
4. Adding an account creates a new runtime + poller; existing runtimes are not
   recreated, re-keyed, or blocked. A failing account backs off inside its own runtime.
5. Writes resolve the owning account from the conversation/message record — never
   from "currently selected account" UI state.
6. Unified views (inbox/contacts) are read-side merges over per-account data.

## 6. Condition 2 — Telegram network kill-switch design
- The new package imports **zero** tgnet/MTProto classes (grep-verifiable).
- Phase 4 gate: tgnet is never initialized when a Shad session exists; proxy
  settings are never applied; FCM Telegram path disabled in Phase 9.
- Verification (device, per phase): diagnostics record every host contacted
  (Shad DCs only) + tgnet request counter must stay 0. Build success alone never
  counts as network proof.

## 7. Condition 5 — model evidence discipline
No field without a cited source (table in §1). Nullable-until-evidenced fields
(`AppAttachment` sub-fields, `AppReaction.count/isMine`, message time) default to
unset and are populated only when a real server payload provides them.

## 8. Phase 3 acceptance gate
CI build green (debug+release+identity) **and** offline algorithm checks for the
crypto rewrite (RSA/AES roundtrips) pass. Live behavior is *not* claimed in Phase 3 —
first live gate is Phase 4 device login ×2 accounts.
