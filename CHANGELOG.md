# Changelog

## 2.1.3 (205)
- Login works on device (2.1.2). This release fixes the "Deleted Account"
  display bug, unifies contacts, and removes Telegram dependence/branding
  from reachable UI paths:
- Names/profiles: getChats/getContacts now follow server pagination
  ({start_id}/has_continue/next_start_id, MAXRubika contract) instead of a
  single empty page. DM/group/channel display data is enriched from the
  persisted profile cache and, when still missing, from getUserInfo /
  getGroupInfo / getChannelInfo. Display names never fall back to empty
  (real identifiers only: username -> phone -> short GUID); a failed
  profile fetch is logged and is never shown as a deleted account.
- Contacts: per-account getContacts sync seeds every contact into the one
  shared inbox (existing conversations refreshed with the contact flag,
  never duplicated; sync failures leave state untouched).
- Direct connections only: all Shad HTTP (API, DC discovery, media
  upload/download) now uses Proxy.NO_PROXY — no device/system proxy or
  VPN is consulted for Shad traffic (MTProto shell guard from 2.1.0
  remains: zero MTProto requests once a Shad account exists).
- Branding: reachable login/contacts/notification strings now say xA Sh /
  Shad (en + fa), including the previously untranslated fa login-help text.
- Still NOT device-verified live: multi-account sync, contacts contents,
  name enrichment against real server payloads (needs the next device
  test). History pagination beyond the seeded page and incoming-media
  download/playback remain documented limitations (see API_DOCUMENTATION).

## 2.1.2 (204)
- Root-cause fix of the 2.1.1 device failure
  (``auth decryption failed; privParse=PatternSyntaxException``):
  ``ShadWireCrypto.parsePrivateKey`` used regexes
  ``-----BEGIN[^-----]*-----`` / ``-----END[^-----]*-----`` which throw
  PatternSyntaxException under Android's ICU regex engine. That one parser
  is shared by RSA-OAEP auth decryption AND RSA-SHA256 request signing, so
  every authenticated-path crypto operation was broken. Rewritten fully
  regex-free (manual PEM line handling). Other regexes in the auth path
  audited: phone normalization ``[^0-9]`` and server-JSON sanitize
  ``\s`` patterns were valid, but were still removed — the whole Shad auth
  path (phone normalization, server-JSON sanitize, PEM parsing) is now
  regex-free with zero Android ICU pattern dependency. Private-key
  parsing also accepts PKCS#1 (BEGIN RSA PRIVATE KEY) in addition to
  PKCS#8, both through the same regex-free PEM/DER handling.

## 2.1.1 (203)
- Hotfix after 2.1.0 device test: server now accepts signIn (PEM public-key fix
  confirmed working — INVALID INPUT gone), but auth-token decrypt/extract failed
  locally with PROTOCOL_MISMATCH. Added safe protocol diagnostics
  (ShadDiagnostics: stage/method/host/HTTP/content-type/field NAMES/lengths/
  statuses/algorithm attempt outcomes — never phone/code/token/key values),
  surfaced in the error dialog and files/shad_diagnostics.log.
- Auth extraction: all String-typed "auth" values (no coercion of null/object).
- Auth decrypt candidates: OAEP-SHA1/MGF1-SHA1 (reference primary),
  OAEP-SHA256 variants, PKCS1v15; inputs: lenient base64 (URL-safe/padding
  tolerant), transformV6, hex. Acceptance requires valid padding + printable
  token plaintext. Still never a fake login.

## 2.1.0 (202)
- **signIn root-cause fix:** `public_key` is now `transformV6(base64(PEM public key))`
  exactly like both maintained Shad reference clients. xA Sh ≤2.0.1 sent
  base64(DER), which the server rejected with INVALID INPUT at signIn even though
  sendCode worked. Fresh RSA keypair per handshake (no stale stored keys).
- Auth decryption probes (OAEP-SHA-1 primary; transform/OAEP-SHA-256/cleartext
  candidates, token-validated); failure = typed PROTOCOL_MISMATCH, never fake login.
- Typed error kinds end-to-end: INVALID_INPUT / CODE_IS_INVALID / CODE_EXPIRED /
  INVALID_PASSKEY / PROTOCOL_MISMATCH with distinct localized messages (en/fa).
- Real stock-UI operations on the owning Shad account: edit (text), delete
  (Global/Local), forward (same-account), reactions Add/Remove
  (actionOnMessageReaction), reply, seenChats read receipts, typing indicators.
  Pin/unpin stays unsupported (no Shad RPC in references) and fails honestly.
- MTProto guard: shell account 0 issues no MTProto requests once a Shad account
  exists; Shad transport stays independent direct HTTPS (no Telegram proxy).
- Old-server audit: only real Shad hosts remain (iranlms.ir messenger/DC-discovery,
  server-provided file hosts). No Rubika/third-party hosting endpoints.

## 2.0.1 (201)
- signIn INVALID INPUT root cause addressed: RSA keypair is now 2048-bit like the
  maintained Shad clients (server rejects 1024-bit keys at signIn validation).
- Login errors are now Shad-mapped messages (invalid input / network / server /
  invalid passkey) instead of generic Telegram error text; code-expired handled.
- Shad-only connectivity preflight before login requests: DC discovery refresh,
  sticky host dropped on failure so requests rotate across Shad servers.
  Telegram proxy/MTProto is never consulted for Shad traffic.


## 2.0.0 (200)
- Root-cause fix of the real-device login errors (INVALID INPUT / no phone_code_hash):
  sendCode now always sends pass_key (null when absent), parses the real server
  application status (SendPassKey -> password page with server hint, before any code),
  deep-searches phone_code_hash/auth, and handles CodeIsInvalid/CodeIsExpired.
- AES passphrase derivation aligned with the maintained Shad clients
  (naive chunk-shuffle transform; passphrase bytes as key); decryption probes kept.
- Server JSON sanitized for malformed "time":/,"size": numerics.
- Real DC discovery via https://shgetdcmess.iranlms.ir/ with built-in fallback hosts.
- Shad transport remains fully independent of Telegram proxy/MTProto settings.


## 1.07 (107)
- Replaced the handmade login screen (1.06 black screen) with the original Telegram
  LoginActivity UI driven by a server-driven Shad state machine
  (Phone -> Password-if-required -> Code). Same pages/animations/errors as stock.
- Bound the unified multi-account inbox into DialogsActivity via ShadUnifiedAdapter:
  all Shad accounts' conversations in one list, sorted by activity, unread counts,
  owner-account routing for sends; ChatActivity history seeded from real getMessages.
- Send path intercepted in SendMessagesHelper: sends (text + media upload) execute
  on the conversation's owning Shad account, appear after real server ack.
- Removed XArtLoginActivity entirely.


## 1.06 (106)
- Replaced the placeholder Shad transport with the real API v6 wire protocol
  (handshake/authenticated envelopes, transformV6, RSA sign/OAEP, host failover).
- Real login flow: sendCode -> signIn -> registerDevice; two-step via the documented
  pass_key restart (see capability matrix in API_DOCUMENTATION.md).
- Messaging RPCs (send/forward/edit/delete/seen/typing), chunked media upload
  (requestSendFile + UploadFile.ashx) and GetFile.ashx download.
- Per-account getChatsUpdates polling loops with dedup, backoff and INVALID_AUTH stop;
  loops restart automatically for saved accounts on app start.
- First-run gate now checks for a Shad account (XArtLoginActivity), not Telegram activation.
- Removed Telegram proxy settings rows and Stories (strip/FAB/hints/menu) from the UI.


## 1.05 (105) — xA Sh

- Rebranded to **xA Sh**, package `com.xart.sh.manager`, version `1.05`/`105`.
- New black/white compact "s" launcher icon on black background (adaptive + legacy mipmaps).
- Bottom navigation reduced to exactly **Chats / Accounts / Settings** (Stories, Calls,
  Contacts-social and Profile tabs removed from the bar).
- Added complete Shad backend layer (`org.telegram.messenger.shad`): HTTP transport,
  phone→code→2FA auth, encrypted sessions (Android Keystore AES-GCM), encrypted 2FA vault,
  unlimited independent multi-account manager, per-account update loops with dedup/backoff,
  send/reply/forward/delete/edit/history/search, media upload/download.
- Unified inbox aggregating all accounts' conversations with per-conversation account identity.
- Archive 1 & Archive 2 (never deletes the Shad conversation).
- Persian/Arabic digit normalization to English + phone-number detection/copy.
- Phone-based quick replies and general quick messages (unlimited templates).
- Per-account Android notifications with deep links.
- Support/questions/legal point to Telegram @idofss.
- GitHub Actions APK build (`xart-sh-apk` artifact).

Known limitations: see `KNOWN_ISSUES.md` and `API_DOCUMENTATION.md`.
