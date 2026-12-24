# xA Sh — known issues / honest status

1. **Live Shad wire format unverified in this environment.** There is no Android SDK or
   real Shad account available here, so the APK is built by GitHub Actions and the Shad
   envelope (`ShadClient.Serializer`, `ShadAuth.parseLogin`, `ShadMedia` multipart layout)
   must be confirmed against a real account. The code is structured so this is a
   one-place fix. See `API_DOCUMENTATION.md`.
2. **No compile run locally.** `javac`/Android SDK are unavailable in the sandbox; the
   first GitHub Actions build is the compiler of record. New Java files were brace/
   syntax-checked and written against existing Telegram APIs only.
3. **Chat list / conversation screens** still render through Telegram's original
   `DialogsActivity` data path for the Telegram-derived UI shell; the Shad unified inbox
   (`UnifiedInbox`) is the account-aware data layer to bind into the chat list. Binding
   the full Telegram message-cell pipeline to Shad models is the next engineering step
   and must not be faked.
4. **Bottom navigation** is now exactly Chats / Accounts / Settings (`MainTabsActivity`:
   positions 0/1/2, News & Calls tabs hidden and never added). Legacy News/Calls/Profile
   tab objects remain allocated but invisible to avoid breaking the fragile pager contract.
5. **Notifications** use per-account channels + deep-link extras and the existing
   `getUpdates` polling loop. If Shad offers a supported push/WebSocket channel, prefer
   it over polling (battery). No fake real-time claim is made.
6. **Stories/Calls/Contacts/Premium/Stars** UI entry points remain in the upstream source
   (reachable only through legacy Telegram paths), but they are removed from primary
   navigation. Full source removal is a follow-up cleanup.
