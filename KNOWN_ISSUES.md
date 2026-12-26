# xA Sh — known issues / honest status

1. **Live Shad wire format not yet proven on a real account.** The transport
   (`ShadWireCrypto`/`ShadClient`/`ShadAuth`/`ShadMedia`) now implements the v6 protocol
   cross-checked in independent reference implementations (Python + PHP crypto
   byte-identical). It still must be confirmed with a real authorized Shad account:
   host selection, registerDevice fields, two-step-login behavior and the exact upload
   headers are the most likely mismatch points. Errors are typed and surfaced, never faked.
   See `API_DOCUMENTATION.md` capability matrix.
2. **No compile run locally.** `javac`/Android SDK are unavailable in the sandbox; the
   GitHub Actions build is the compiler of record. New/rewritten Java was signature- and
   brace-checked against the existing codebase before pushing.
3. **Chat list binding status (corrected 2026-12-26, verified against the merged code).**
   The stock `DialogsActivity` IS fed by Shad data: `xart/ShadUnifiedAdapter` seeds one
   synthetic dialog per Shad conversation of every account (own `dialogId` space,
   persisted registry, history enrichment) and intercepts send/edit/delete/forward/
   reaction/typing so the operation runs on the owning account (`SendMessagesHelper`,
   `MessagesController`). What is still missing: a per-account filter/tab UI, and the
   owning-account indicator is currently a name suffix (`Name · …9225`, only when more
   than one account is connected) instead of a dedicated cell badge. None of this is
   device-verified yet.
4. **Bottom navigation** is now exactly Chats / Accounts / Settings (`MainTabsActivity`:
   positions 0/1/2, News & Calls tabs hidden and never added). Legacy News/Calls/Profile
   tab objects remain allocated but invisible to avoid breaking the fragile pager contract.
5. **Notifications** use per-account channels + deep-link extras and the existing
   `getUpdates` polling loop. If Shad offers a supported push/WebSocket channel, prefer
   it over polling (battery). No fake real-time claim is made.
6. **Stories/Calls/Contacts/Premium/Stars** UI entry points remain in the upstream source
   (reachable only through legacy Telegram paths), but they are removed from primary
   navigation. Full source removal is a follow-up cleanup.

7. **Login UI (fixed 2026-12-26, needs device verification).** Phases 4b/4c had
   replaced the stock Telegram `LoginActivity` with the hand-built
   `shadservice/ui/ShadLoginFragment` in 9 UI entry points. Those entry points are
   back on `LoginActivity`, whose Shad state machine (phone -> optional passkey ->
   code, via `ShadAuth`) is the intended flow. `ShadLoginFragment` is now dead code
   (not presented); removing the file is a separate low-risk step. See
   `HANDOFF/LOGIN_UI_RESTORE.md`.
8. **MTProto guard made unconditional.** It previously only blocked MTProto when a
   Shad account already existed, so a FRESH INSTALL could fire real Telegram
   requests from the login screen. Now every request on the shell account is
   completed locally with `TL_error 400 SHAD_SHELL_NO_MTPROTO`.
9. **Five Telegram-account-only entry points still open the Shad login screen**
   (`BillingController` Stars, `ActionIntroActivity` change-phone, `DialogsActivity`
   email suggestion, `LaunchActivity.openEmailSettings`, `PrivacySettingsActivity`
   change-email). They are NOT on the first-run/login path. Next step: disable them
   with a clear message instead of presenting a login screen.
