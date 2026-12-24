# Changelog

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
