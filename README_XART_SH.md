# xA Sh (xArt Sh) 2.0.0

Independent multi-account **Shad Messenger** manager for Android (package `com.xart.sh.manager`, version `2.0.0` / code `105`).

The user interface, animations, theme engine (including Telegram `.attheme` theme files) and architecture are derived from the official Telegram Android open-source client (GPL-2.0-or-later). All networking in this application is **Shad** — there is no Telegram/MTProto connectivity, no Telegram account, and no Telegram server is contacted for messaging.

Support / questions: Telegram **@idofss**.

## Bottom navigation (exactly three)

1. **Chats** — unified inbox aggregating private conversations from every connected Shad account. Each conversation keeps its owning account; replies are always sent through that account.
2. **Accounts** — unlimited independent Shad accounts (no hardcoded 3-account limit). Each account has its own encrypted session, sync loop and notifications; one failing account never disconnects the others.
3. **Settings** — Telegram-style settings, including the encrypted saved two-step-verification vault.

No Stories, Calls, Contacts-social or new-channel tabs.

## Features implemented in the Shad layer

- `org.telegram.messenger.shad` — Shad transport (`ShadClient`), auth (`ShadAuth`: phone → code → 2FA), encrypted sessions (`ShadSession` + `ShadCrypto` via Android Keystore AES-GCM), unlimited account manager (`ShadAccountManager`), per-account update loops with dedup + exponential backoff (`ShadUpdates`), messaging (`ShadMessaging`: send/reply/forward/delete/edit/history/search), media upload/download (`ShadMedia`).
- `org.telegram.messenger.xart` — unified inbox (`UnifiedInbox`), Archive 1 / Archive 2 (`ArchiveManager`; archiving never deletes the Shad conversation), Persian/Arabic → English digit normalization + phone detection (`DigitNormalizer`), phone-based quick replies (`QuickRepliesManager`), general quick messages (`QuickMessagesManager`), encrypted 2FA vault (`TwoFactorVault`, never plaintext, never applied silently), per-account Android notifications with deep links (`XArtNotifications`).
- UI: `XArtAccountsActivity` (Accounts tab) and `XArtLoginActivity` (phone → code → 2FA) built on Telegram's `BaseFragment`/`SimpleActionBar` so `.attheme` themes apply app-wide.

## Honest limitations

The exact live Shad wire format (request serialization/encryption, exact auth field names) must be verified against a real Shad account — see `API_DOCUMENTATION.md` and `KNOWN_ISSUES.md`. Unsupported operations are reported as errors, never faked.

## Build

Trigger **Actions → Build xA Sh APK** (`.github/workflows/build.yml`) or run `./gradlew :TMessagesProj_App:assembleAfatDebug`. See `BUILD.md`.

## License

GPL-2.0-or-later (Telegram Android). Copyright notices of the original authors are preserved. See `LICENSE` in the upstream Telegram source and the notices in modified files.
