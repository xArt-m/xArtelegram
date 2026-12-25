# Changelog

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
