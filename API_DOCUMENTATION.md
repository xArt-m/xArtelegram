# xA Sh 2.1.3 — Shad API documentation & capability matrix

xA Sh talks to the **Shad** messenger API directly (no Telegram MTProto).
The protocol below was reconstructed by cross-checking several independent
public reference implementations (Python `shadism`, PHP
`shad-serializer-laravel`, `HoseanRC/shad-api`, `ArseinShad`). Their crypto
(`transformV6` Atbash decode, passphrase derivation, AES-256-CBC, zero IV)
is byte-identical between the Python and PHP implementations, which is good
evidence — but **no live Shad account was available in the build
environment**, so nothing is "proven" until it is exercised on a real
authorized account. Status classes:

- **VERIFIED** — cross-checked in ≥2 independent implementations with
  byte-identical algorithms/schemas.
- **DOCUMENTED-BUT-UNTESTED** — present in references, not yet run live.
- **PARTIAL / UNKNOWN** — behavior unclear; implemented defensively or not at all.

## Wire protocol (VERIFIED against references)

- POST `https://{host}/`, JSON body. Hosts (failover list):
  `shadmessenger60.ir`, `shadmessenger145`, `shadmessenger40`,
  `shadmessenger23`, `shadmessenger57` (`*.iranlms.ir`).
- Inner payload: `{"client":{"app_name":"Main","app_version":"4.4.26",
  "platform":"Web","package":"web.shad.ir","lang_code":"fa"},
  "method":"<rpc>","input":{...}}`, AES-256-CBC encrypted (IV = 16 zero
  bytes, PKCS#7), base64 in `data_enc`.
- Key derivation: passphrase = auth chars `[16:24][0:8][24:32][8:16]`,
  digits +5 mod 10, lowercase letters +9; key = SHA-256(passphrase bytes).
  Handshake uses a random 32-char `tmp_session` the same way.
- Handshake envelope: `{"api_version":"6","tmp_session":...,"data_enc":...}`.
- Authenticated envelope: `{"api_version":"6","auth":transformV6(auth),
  "data_enc":...,"sign":RSA1024-PKCS1v15-SHA256(data_enc)}`
  (fallback sign: `sha256_hex(data_enc + base64(key))`).
- `transformV6` (decode_auth): digits `(13-d)%10`, uppercase
  `(29-(U-65))%26`, lowercase `(32-(l-97))%26`.
- Login: `sendCode{phone_number:"98"+subscriber, send_type:"SMS"}`
  → `phone_code_hash`; RSA-1024 keypair, public key sent as
  `transformV6(base64(X.509 SPKI))`; `signIn{phone_code, phone_number,
  phone_code_hash, public_key}` → `auth` encrypted RSA-OAEP(SHA-1) +
  `user.user_guid`; then `registerDevice{app_version:"WB_4.4.26",
  device_hash:<26 digits>, device_model:"Chrome 153", is_multi_account:false,
  lang_code:"fa", system_version:"Mac/iOS", token:"", token_type:"Web"}`.

## Capability matrix

| Capability | Status |
|---|---|
| Wire crypto (transformV6, key derivation, AES-CBC, RSA sign/OAEP) | VERIFIED (docs-level, 2 impls byte-identical) |
| Host failover (60/145/40/23/57) | DOCUMENTED-BUT-UNTESTED |
| Login: sendCode → signIn → registerDevice | DOCUMENTED-BUT-UNTESTED (needs live account); 2.1.0 fixed the `public_key` encoding root cause (see 2.1.0 section below) |
| Two-step passcode at login (`pass_key` on sendCode) | UNKNOWN — no reference implements OTP+password login; implemented as documented restart-with-pass_key flow, then a fresh code. Post-login RPCs exist: `setupTwoStepVerification`, `turnOffTwoStep`, `checkTwoStepPasscode` (documented, untested) |
| sendMessage (text, reply_to_message_id, file_inline) | DOCUMENTED-BUT-UNTESTED |
| forwardMessages, editMessage (text), deleteMessages (Global/Local), seenChats, sendChatActivity | IMPLEMENTED in 2.1.0 — wired into the stock Telegram UI operations with owning-account routing; DOCUMENTED-BUT-UNTESTED live |
| Reactions: `actionOnMessageReaction` Add/Remove (text emoji) | IMPLEMENTED in 2.1.0 (schema from maintained Shad client); DOCUMENTED-BUT-UNTESTED live. Custom-emoji/sticker reactions: UNSUPPORTED (no documented Shad equivalent), skipped honestly |
| Pin / unpin | UNSUPPORTED — no pin RPC exists in the inspected Shad references; stock pin actions fail honestly (never fake success) |
| MTProto on shell account 0 | BLOCKED since 2.1.0 once a Shad account exists: `ConnectionsManager.sendRequestInternal` completes immediately with a typed `SHAD_SHELL_NO_MTPROTO` error and performs no network I/O. Shad transport is independent direct HTTPS and never uses Telegram proxy settings |
| Reply | IMPLEMENTED (reply_to_message_id on owning account) — DOCUMENTED-BUT-UNTESTED live |
| getChats / getMessages (sort=FromMax) / getUserInfo / updateProfile / searchGlobalObjects | DOCUMENTED-BUT-UNTESTED |
| Media upload: requestSendFile → 128 KiB chunks to UploadFile.ashx (auth/file-id/access-hash-send/chunk-size/part-number/total-part) → access_hash_rec | DOCUMENTED-BUT-UNTESTED |
| Media download: GET GetFile.ashx with auth/file-id/access-hash-rec/start-index/last-index | DOCUMENTED-BUT-UNTESTED (one reference uses InternFile.ashx variant) |
| Updates: getChatsUpdates state polling, per-account loops, dedup, first-poll suppression, exponential backoff, stop on INVALID_AUTH | DOCUMENTED-BUT-UNTESTED |
| Push notifications | NONE — Shad has no push channel in the references; xA Sh polls in-process and posts local notifications. Background-killed app = no notifications until reopened. |
| Multiple accounts (dynamic local IDs, encrypted sessions at rest, restore on restart, per-account failure isolation) | Implemented locally (VERIFIED by local code inspection; live multi-account sync untested) |
| Telegram proxy UI | REMOVED (DataSettingsActivity rows disabled; screen unreachable from UI) |
| Telegram Stories | REMOVED (storiesEnabled=false, stories strip + FAB + hints hidden) |
| Archives (Archive 1/2, cross-account, local-only) | Implemented locally |
| Quick messages / quick replies (unlimited, local) | Implemented locally |
| Digit normalization for displayed phone numbers | Implemented locally (message bodies preserved verbatim) |
| Two-step credential vault | Implemented locally (Android Keystore AES-GCM; filled only on explicit tap during login) |

## Honest limitations

- **No live test yet.** The whole Shad transport is built from reference
  implementations. First real-account login may surface mismatches
  (host, registerDevice fields, two-step behavior). Failures are surfaced
  as typed errors (network / server / auth-expired / rate-limit / protocol),
  never as fake success.
- The app id is `com.xart.sh.manager`; the wire client identity follows the
  Shad Web client (`Main/4.4.26/Web/web.shad.ir`) exactly as the references
  send it, so the server sees a Web session.
- Delivery/read state is only shown where the server actually reports it
  (seen via `seenChats`); there is no simulated ticks system.

Support: Telegram **@idofss**.

## 1.07 changes

- **Login UI is now the original Telegram `LoginActivity`** (phone / password /
  code pages, same layout & animations, xArt "S" branding via existing launcher
  assets). The handmade `XArtLoginActivity` (the 1.06 black-screen suspect) was
  removed. `LoginActivity` runs a server-driven Shad state machine:
  Phone -> (Password if server demands) -> Code -> Session, using the same
  SlideViews and error dialogs as stock Telegram.
- **Unified Inbox is bound to the stock `DialogsActivity`** through
  `ShadUnifiedAdapter`: real Shad chats/messages (all accounts, sorted by last
  activity, unread counts, owner-account routing) are mapped to synthetic
  TLRPC display objects in shell account-0 storage. No MTProto traffic is
  generated for them. Opening a chat uses the stock `ChatActivity`; sending
  is intercepted in `SendMessagesHelper` and executed on the owning Shad
  account (including file upload for media sends).
- Statuses below remain honest: nothing is VERIFIED on a live account yet.

## 2.0.0 root-cause fixes (from real-device errors)

Real-device reports on 1.07: `ERROR GENERIC: INVALID INPUT` at the phone step and
`sendCode failed: no phone_code_hash in server response`. Root causes found by
diffing our transport against the maintained MAXRubika/shadism clients:

1. **pass_key field omitted** from sendCode when no password was given yet.
   MAXRubika always sends it (`null`). Fixed: always present.
2. **SendPassKey response unhandled**: for two-step accounts the server answers
   sendCode with application status `SendPassKey` (+ `hint_pass_key`) *before*
   any code exists — there is intentionally no phone_code_hash. Fixed with a
   dedicated `ShadAuth.SendCodeResult` model (never Telegram-shaped), typed
   `PASSWORD_REQUIRED`, and the server hint is shown on Telegram's password page.
3. **Passphrase transform**: ours was per-character-class; both maintained
   clients use the naive `((c-'a'+9)%26)+'a'` over chunk-shuffled auth. Aligned
   (per-class kept as a decrypt-probe candidate). Note the AES key is the
   passphrase *bytes* (32) in all implementations — not a SHA-256 of it.
4. **Malformed server JSON** (`"time":,`, `"size":,`) now sanitized like the
   reference clients before parsing.
5. **DC discovery implemented**: GET `https://shgetdcmess.iranlms.ir/` ->
   `data.API` map + `default_api(s)` priority, cached 30 min, built-in hosts as
   fallback (MAXRubika `Api.get_dcs` contract).
6. signIn application statuses handled explicitly: `CodeIsInvalid`,
   `CodeIsExpired`, `SendPassKey`.

Still DOCUMENTED-BUT-UNTESTED on a live account from the build environment
(no outbound route to iranlms.ir and no test account in the sandbox). The
device-side error dialogs now surface the raw server status, so any remaining
mismatch is diagnosable from the reported text alone.


## 2.1.0 — signIn root-cause fix, real operations, old-server/MTProto audit

**signIn root cause (device-confirmed symptom: sendCode OK, signIn = INVALID INPUT):**
the server validates `public_key` at signIn. Both maintained reference clients
(shadism `create_rsa_keys()`, MAXRubika `Cipher.create_keys()`) send
`transformV6(base64(PEM text of the SubjectPublicKeyInfo public key))` — they
base64-encode the PEM *text* (`-----BEGIN PUBLIC KEY-----...`). xA Sh ≤2.0.1 sent
`transformV6(base64(DER bytes))`, which the server rejects at signIn validation,
while sendCode (which does not involve the RSA key) succeeded. Fixed exactly:
`ShadWireCrypto.generateRsaKeys()` now PEM-encodes first. RSA size stays 2048
(MAXRubika; shadism uses 1024 — server acceptance of the size is device-unconfirmed
in both references, encoding is now identical in both). A fresh keypair is also
generated for every handshake now, so stale pre-2.1.0 stored keys can never be reused.

**Auth-decrypt robustness:** RSA-OAEP-SHA-1 primary (as references); documented
probe candidates afterwards (transformV6(auth), OAEP-SHA-256, cleartext 32-char),
accepted only if the plaintext looks like a Shad auth token. Exhaustion raises a
typed `PROTOCOL_MISMATCH` — never a fake login.

**Typed login errors (no masking):** `INVALID_INPUT`, `CODE_IS_INVALID`,
`CODE_EXPIRED`, `INVALID_PASSKEY`, `PASSWORD_REQUIRED`, `RATE_LIMIT`, `NETWORK`,
`SERVER`, `AUTH_EXPIRED`, `PROTOCOL_MISMATCH` are distinct end-to-end (enum →
`kindForStatus` → LoginActivity message). Sensitive values are never logged.

**Real operations wired into the stock UI (owning-account routing, no fake success):**
edit (text-only Shad schema; media-replacement edit is refused with a toast),
delete (Global/Local; local mirror only after server confirm), forward (same-account
only; cross-account skipped with toast), reactions Add/Remove, reply,
seenChats on seed/open/receive/send, sendChatActivity typing (throttled).
Pin/unpin: UNSUPPORTED (no Shad RPC in references) — see matrix.

**Old-hosting-server audit (2.1.0):** global source search finds only real Shad
infrastructure: `shadmessenger{60,145,40,23,57,2}.iranlms.ir` (built-in failover
hosts from references), `https://shgetdcmess.iranlms.ir/` (DC discovery),
server-provided upload/download hosts (`RequestSendFile` response /
`shadmessenger<dc_id>.iranlms.ir/GetFile.ashx`), and `web.shad.ir` as HTTP
Origin/Referer headers only (never a request target). No Rubika endpoints, no
third-party hosting/proxy dependency anywhere in the Shad layer.

**MTProto independence:** after the first Shad account is added, the shell
account issues zero MTProto requests (guard in ConnectionsManager); previously
the native engine init is untouched. Shad connectivity (HTTPS + DC discovery)
never consults Telegram proxy settings.

Still DOCUMENTED-BUT-UNTESTED live from the build environment (no route to
iranlms.ir, no test account): the 2.1.0 device test must confirm login + the
newly wired operations. Nothing above is marked VERIFIED beyond reference-level
cross-checking.

## 2.1.1 hotfix — post-signIn auth decrypt diagnostics

Device test of 2.1.0: sendCode OK, signIn accepted by the server (the PEM
`public_key` fix eliminated INVALID INPUT), but the client then failed with
PROTOCOL_MISMATCH while extracting/decrypting the returned `auth`. 2.1.1 adds
`ShadDiagnostics` (stage, method, host, HTTP code, content type, response
length, outer/inner JSON field NAMES, status/status_det, data_enc/auth
lengths, decrypt attempt outcomes by algorithm name — never any secret
values), expands decrypt candidates (lenient base64, transformV6, hex;
OAEP-SHA1 primary + OAEP-SHA256 + PKCS1 probes) and shows the safe summary in
the login error dialog. Live login success still requires the device test.

## 2.1.2 — ROOT CAUSE of the 2.1.1 PROTOCOL_MISMATCH: broken PEM regex

Device dialog (2.1.1): `auth decryption failed; privParse=PatternSyntaxException`.
`ShadWireCrypto.parsePrivateKey` cleaned PEM via
`replaceAll("-----BEGIN[^-----]*-----", "")` etc. Android's ICU-backed
`java.util.regex` rejects the `[^-----]` character class, so parsing ANY
private key threw PatternSyntaxException. The same parser backs
`decryptRsaOaep*` (signIn auth decrypt) and `rsaSignSha256` (every
authenticated request signature) — one bug broke the whole authenticated
crypto path, while sendCode/signIn server acceptance (no private-key use)
was unaffected. Fix: regex-free manual PEM parsing. Live login success
still requires the device test of 2.1.2.

## 2.1.3 — names, unified contacts, direct connections, branding

- **Deleted Account fix:** `getChats`/`getContacts` paginate with
  `{start_id}` + `has_continue`/`next_start_id` (MAXRubika contract);
  previously a single empty-input page was fetched. Peer profiles are
  cached persistently (accountId|guid) and enriched via `getUserInfo`
  (DM) / `getGroupInfo` / `getChannelInfo` when list payloads omit names.
  Empty display names can no longer reach the UI: real-identifier fallback
  username -> phone -> short GUID. Fetch failures are logged, never
  rendered as deleted accounts.
- **Unified contacts:** per-account `getContacts` sync seeds contacts into
  the one shared inbox (contact flag set; existing dialogs refreshed, not
  duplicated). The stock MTProto ContactsActivity tab is NOT rewired and
  remains empty in Shad mode — contacts surface through Chats/search.
- **Direct-only transport:** every Shad HTTP call (API, DC discovery,
  UploadFile/GetFile) uses `Proxy.NO_PROXY`; device proxy/VPN settings are
  never consulted. (If a network itself blocks iranlms.ir, that is a
  network-level restriction; the app reports it via typed NETWORK errors
  and diagnostics instead of masking it.)
- **Branding:** app label was already xA Sh; reachable login/contacts/
  notification strings rebranded en+fa. Unreachable legacy strings
  (payments/ads/gifts) were left untouched.
- **Known remaining limitations:** (1) older-history pagination — synthetic
  message IDs are assigned in insertion order, so prepending older pages
  needs an ID-scheme migration, deliberately not done blind; the seeded
  latest page (30 msgs/chat) is available. (2) Incoming media download/
  playback still needs a FileLoader-level intercept design + device
  verification; outgoing upload works through ShadMedia. (3) All 2.1.3
  behavior above is compile-verified only until the next device test.
