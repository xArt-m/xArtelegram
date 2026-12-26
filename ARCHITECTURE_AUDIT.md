# Phase 1 — Full Repository Audit & Architecture Report

**Project:** X.Art Shad — unofficial Shad client on the public Telegram Android codebase
**Mandate (MASTER SPEC):** reuse the Telegram client's UI; replace the entire messaging
backend with a genuine Shad integration. No cosmetic rebrand, no fake data, no hidden
Telegram fallbacks. **This is a clean rebuild, not a continuation of the previous
implementation.**

**Previous version preservation:** tag `backup/pre-rebuild-v2.1.3` → commit `3248b00`
(xA Sh 2.1.3/205, parent `0e88786` = 2.1.2 login-verified-on-device build). The legacy
`shad/` + `xart/` islands are **quarantined**: preserved for reference, not extended.
Only two things carry into the new project, per instruction:
(a) verified Shad login/transport facts (§11), (b) previous build-error lessons (§12).

**Branch note:** this workspace session is pinned to branch `arena/6b861b20-xartelegram`;
the previous version + all history remain reachable there and via the backup tag above.
The rebuild lands as new packages + clean commits on top; nothing is overwritten.

---

## 1. Audit scope (SPEC §2) — findings summary

| # | Area | Finding |
|---|------|---------|
| 1 | Entry points | `ApplicationLoader` (process init) → `LaunchActivity` (shell, account switching) → `MainTabsActivity` (News/Chats/Contacts/Profile tabs) / `DialogsActivity`, `ChatActivity`, `LoginActivity`, `ContactsActivity`, `ProfileActivity`, `SettingsActivity` |
| 2 | Navigation | `BaseFragment`/`INavigationLayout` stack inside `LaunchActivity`; account switch recreates the shell per account index |
| 3 | Auth/accounts | `UserConfig` ×4 slots (`MAX_ACCOUNT_COUNT=4`), `AccountInstance` per slot; login state machine lives in `LoginActivity` (Phone → Code → Password) driven by MTProto `TLRPC.TL_auth_*` |
| 4 | MTProto networking | **Native**: `org.telegram.tgnet.ConnectionsManager` (Java facade) over JNI `TgNetWrapper.cpp`; `TMessagesProj/jni/` ≈ 251 MB (tgnet, openssl, ffmpeg, lottie, sqlite wrapper). All `sendRequest*` calls go through native MTProto |
| 5 | API models | `TLRPC.java` (~21k+ lines): every UI-facing object (`TL_user`, `TL_message`, `TL_chat`, `TL_peer`, `TL_fileLocation`…) is a Telegram protocol object |
| 6 | Controllers | `MessagesController` (24,000 lines — dialogs/users/chats caches, update handling), `MessagesStorage` (20,253 lines — SQLite per account at `files/account{N}/`), `SendMessagesHelper` (12,658), `ContactsController` (3,184), `MediaController`, `FileLoader` (1,974), `ImageLoader` (4,808), `NotificationsController` (6,506) |
| 7 | Contact sync | `ContactsController` — MTProto `contacts.getContacts`/import; Android contacts permission flow |
| 8 | Profile resolution | `MessagesController.getUser()` + `putUsers()` caches fed exclusively by MTProto responses |
| 9 | Groups/channels | `TLRPC.TL_chat`, `TL_channel`; management RPCs in `MessagesController` |
| 10 | Media | `FileLoader`/`ImageLoader` resolve `TL_fileLocation` → native tgnet file DCs; upload via `SendMessagesHelper` → MTProto `upload.saveFile` |
| 11 | Updates/sync | MTProto update streams via tgnet long-lived connections (`sendRequestTypedAndProcessUpdates`) → `MessagesController.processUpdates` |
| 12 | Notifications | `NotificationsController` + `GcmPushListenerService` (FirebaseMessagingService; `firebase-messaging` + `firebase-pnv` deps). Push payloads are Telegram-encrypted push blobs decrypted against MTProto auth keys |
| 13 | Background services | FCM service, `CallReceiver`, media/session services, `KeepAliveJob` etc. |
| 14 | Proxy/connection | tgnet proxy settings (`applyProxySettings`), DC auto-discovery inside native code; connection state = MTProto state |
| 15 | Local DB | Per-account SQLite (`MessagesStorage`), account dir `files/account{N}/`; schema is Telegram-shaped (`users`, `messages`, `dialogs`, `media_holes`…) |
| 16 | VoIP/calls | `org.telegram.messenger.voip` + `CallReceiver` — **no Shad equivalent exists → must be disabled/removed in Phase 9** |
| 17 | Reactions | `TLRPC.TL_messageReactions`; set via MTProto `messages.sendReaction` |
| 18 | Build | `compileSdk 36`, `minSdk 23`, NDK 27.2 + CMake (jni), namespace `org.telegram.messenger`, applicationId `com.xart.sh.manager`; CI `.github/workflows/build.yml` (debug always; signed release only with keystore secret; APK identity verify; artifact `xart-sh-apk`) |
| 19 | Secrets config | `TG_API_ID/TG_API_HASH` Gradle props → `BuildConfig` → `BuildVars.APP_ID/APP_HASH` (only consumed by MTProto login; must become inert/unused in Shad build) |
| 20 | Native libs | tgnet (MTProto) is the only networking native lib; image/ffmpeg/lottie/sqlite are reusable UI/media components |

## 2. Dependency map (UI → Telegram backend)

```
LaunchActivity ──► LoginActivity ──► MTProto auth (sendCode/signIn/signUp)      [REPLACE]
MainTabs/DialogsActivity ──► MessagesController ──► MessagesStorage (SQLite)    [REWIRE data source]
ChatActivity ──► MessagesController / SendMessagesHelper ──► tgnet MTProto      [REWIRE]
ContactsActivity ──► ContactsController ──► MTProto contacts + address book     [REWIRE]
ProfileActivity ──► MessagesController caches ──► MTProto user/chat info        [REWIRE]
Media viewers (PhotoViewer/VideoPlayer) ──► FileLoader/ImageLoader ──► tgnet    [REWIRE]
NotificationsController ──► FCM (Telegram push blobs)                           [REPLACE with polling]
SettingsActivity ──► ConnectionsManager proxy/DC UI                             [REMOVE Telegram pages]
VoIP activities ──► native VoIP                                                 [DISABLE — no Shad equivalent]
```

**Key structural truth:** in this fork the UI does not sit above a service interface —
`ChatActivity`/`DialogsActivity` consume `TLRPC` objects from `MessagesController`
caches directly, and `MessagesStorage` persists Telegram-shaped rows. A literal
"UI never touches TLRPC" end-state is therefore a multi-phase migration, executed
safely as: (1) build a real Shad service layer with its own app-level models;
(2) feed/replace the controller data sources behind the existing seams so every
screen renders **real Shad data**; (3) progressively move repositories in front of
controllers. At no phase is fake/synthetic data injected to make screens "look right".

## 3. Legacy Shad islands (quarantined — reference only)

| Package | Files | Role in old approach | Disposition |
|---|---|---|---|
| `org.telegram.messenger.shad` | `ShadClient` (719), `ShadAuth` (667), `ShadWireCrypto` (480), `ShadMedia` (461), `ShadModels` (456), `ShadMessaging` (388), `ShadUpdates` (263), `ShadConfig` (150), `ShadAccountManager` (141), `ShadSession` (139), `ShadDiagnostics` (104), `ShadCrypto` (87), `ShadAccount` (44) | Protocol v6 transport + synthetic models | **Protocol facts extracted (§11); code not carried over.** New transport rewritten in the service layer |
| `org.telegram.messenger.xart` | `ShadUnifiedAdapter` (1,283), `UnifiedInbox`, managers… | Synthetic TLRPC user/dialog generation ("shell account 0") feeding stock UI | **Discarded approach** (SPEC §3 forbids invented Telegram-shaped data) |
| Intercepts | `SendMessagesHelper`, `MessagesController`, `ConnectionsManager` guards | Operation rerouting + MTProto block | Replaced by service-layer wiring in Phases 5–9 |

## 4. Network destination audit (current reality)

Shad path (verified by source grep + device login on 2.1.2):
- `https://shgetdcmess.iranlms.ir/` — DC discovery
- `https://shadmessenger…iranlms.ir/` (+ discovered DC hosts) — API, `GetFile.ashx`/`UploadFile.ashx`
- `web.shad.ir` — string constant only (no requests)
- No other hosts. `t.me` matches are link-parsing false positives.

Telegram path (must reach **zero** in the rebuild): MTProto DCs via tgnet,
`telegram.org`/`t.me` services, FCM push transport. Phase 9 gate = device-side
diagnostics + the MTProto guard proving no tgnet request is ever issued once a
Shad session exists; tgnet kept compiled (UI/media native deps) but unreachable.

## 5. Target architecture (SPEC §3, adapted to this codebase)

New package **`org.telegram.messenger.shadservice`** (fresh code, not legacy ports):

```
transport/   ShadTransport (DC discovery, NO_PROXY, timeouts/backoff)
             WireCrypto (v6: AES-256-CBC zero-IV, RSA-OAEP auth decrypt, PKCS#1v15-SHA256 sign)
             SessionStore (encrypted storage; per-account)
auth/        AuthRepository (sendCode/signIn/passkey, typed errors, session lifecycle)
model/       AppUser Account Contact Conversation Message Attachment Reaction
             Group Channel Session ChatParticipant MessageStatus MediaFile
repo/        ConversationRepository  MessageRepository   ContactRepository
             UserRepository (cache + background refresh; Deleted only if server says so)
             MediaRepository (upload/download via Shad file endpoints)
sync/        SyncManager (per-account pollers, dedupe, recovery, independent backoff)
             UpdateEngine (incremental getChatsUpdates-equivalent behaviour per refs)
notify/      NotificationRepository (polling-driven, local notifications, grouping)
adapter/     TlrpcMapper — converts REAL Shad model data into the TLRPC objects the
             existing screens render (data is genuine; mapping is presentation only)
```

Rules: UI never calls transport directly · every record carries `accountId` ·
operations execute on the owning account · server-acked before UI-confirmed ·
no security check weakened · no secret ever logged (§11 logging whitelist).

## 6. Carried-over verified facts (the ONLY inheritance)

### 6a. Shad login/transport (device-verified login on 2.1.2; protocol v6)
- DC discovery: GET `https://shgetdcmess.iranlms.ir/` → `data.API` (+defaults), rotation, 30-min cache
- Wire v6: inner `{client, method, input}`, outer `api_version:"6"`; AES-256-CBC zero IV;
  passphrase chunks from decrypted auth `[16:24][0:8][24:32][8:16]` mapped `((c-'a'+9)%26)+'a'`;
  signature = RSA PKCS#1 v1.5 SHA-256 over `data_enc`; success requires inner `status`+`status_det` == OK
- `sendCode{phone_number, pass_key, send_type:"SMS"}` → `phone_code_hash` (deep-found);
  `SendPassKey` → password page → re-sendCode; `signIn{phone_number, phone_code, phone_code_hash, public_key}`
  → `auth` decrypted with client private key (OAEP-SHA1 primary; probes incl. OAEP-SHA256/PKCS#1v15)
- Phone normalize: `98…` digits, no `+`. Typed errors: CodeIsInvalid/CodeIsExpired/InvalidPassKey
- RPC contracts (MAXRubika/shadism-evidenced): `getChats{start_id}`+`has_continue`/`next_start_id`;
  `getContacts{start_id}` same; `getUserInfo{user_guid}`; `getGroupInfo`/`getChannelInfo`;
  `sendMessage{object_guid,rnd,text,reply_to_message_id?,file_inline?}`; forward/edit/delete;
  `actionOnMessageReaction{…,action:Add|Remove}`; `seenChats`; `sendChatActivity`;
  `getMessages{sort:FromMax,limit,max_id?}`; upload `requestSendFile`→chunks→`/UploadFile.ashx`;
  download `GetFile.ashx`. **Pin/unpin: no RPC in references → unsupported, declared.**
- Updates: per-account polling (`getChatsUpdates`, 1.5s base → 30s backoff, state recovery) —
  no server-push mechanism found in references; do not invent one (§10 of SPEC)

### 6b. Build-error lessons (from previous builds — mandatory reading for all phases)
1. **Android ICU regex is hostile**: `[^-----]` char classes in PEM regexes threw
   `PatternSyntaxException` and broke the whole login (2.1.1 device-proven). → Shad path
   must be **regex-free**; any regex needs device-representative validation.
2. `RSAPrivateKeySpec` has no 8-arg constructor → use `RSAPrivateCrtKeySpec` (2.1.2 compile fix).
3. `OAEPParameterSpec` is **absent** from this compile SDK's android.jar → named OAEP
   transformations only (`RSA/ECB/OAEPWithSHA-1AndMGF1Padding` etc.). Unsupported combos
   must be recorded as failed attempts, never crash.
4. Sandbox has **no JDK/Android SDK** → CI is the only compile gate (~1h/run). Prefer
   API-checkable code; re-read diffs before dispatch; fix compile errors via run annotations API.
5. Workflow "Verify APK identity" hardcodes versionName → must be bumped with every release.
6. Local-snapshot caution: verify `HEAD` vs `origin` (`git fetch`) before committing —
   a stale snapshot once diverged from remote; content-diff against remote HEAD before push.

## 7. Phased plan (SPEC §25) with acceptance gates

| Phase | Work | Gate |
|---|---|---|
| 1 | Audit + this report | ✅ (this document) |
| 2 | Isolate reusable UI; inventory every `sendRequest` call-site class | Dependency map signed off |
| 3 | `shadservice` transport + wire crypto + models (fresh code, §11 facts) | Offline crypto vectors pass; builds green |
| 4 | AuthRepository + encrypted multi-account sessions; Shad login replaces stock flow | Device: login ×2 accounts, restart persistence |
| 5 | Unified inbox + user resolution + contacts + history repositories feeding existing screens with real data | Device: correct names (no false Deleted), contacts of all accounts, fast open |
| 6 | SyncManager real-time updates (per-account, dedupe, recovery) | Device: message arrives <seconds, no duplicates, offline→online recovery |
| 7 | Messaging ops incl. reactions + media up/download/playback | Device: reply/edit/delete/forward/react; photo/video/file/voice both ways |
| 8 | Groups/channels/search/notifications (polling-based, honest about limits) | Device: groups/channels listed+usable; notifications name accounts correctly |
| 9 | Remove Telegram backend reachability (auth screens, proxy UI, VoIP, FCM Telegram path); tgnet unreachable | Network audit: zero Telegram destinations; no Telegram login ever shown |
| 10 | Performance/security/stability pass (§20–22) | Device soak: restarts, backgrounding, 2 accounts, large histories |
| 11 | Release APK + full test report (§23 matrix) | ≥2 real accounts on device; honest pass/fail/blocked matrix |

**Build after every phase. No phase piles onto a broken previous phase.**
Sandbox limitation, stated plainly: `iranlms.ir` is unreachable from here and there is
no device — live §23 tests are executed on the user's device with the diagnostics
checklist supplied per phase. Nothing will be declared verified without that evidence.

## 8. Known structural risks (declared up front)

- **History pagination vs synthetic IDs:** stock UI message IDs/layout assume MTProto
  ordering; older-history pages need a deliberate ID scheme (Phase 5 design point).
- **Incoming media:** `FileLoader` resolves Telegram file locations through tgnet;
  Shad media needs a FileLoader-level intercept design (Phase 7).
- **Contacts tab:** stock `ContactsActivity` is MTProto-address-book driven; rewiring
  to `ContactRepository` is Phase 5/8 work — until then contacts surface via Chats/search.
- **Calls:** no Shad calling API in references → VoIP UI disabled (Phase 9), declared.
- **Push:** no Shad push channel known → polling notifications only; Android background
  limits declared honestly (SPEC §17).

---

## Appendix A — Audit evidence (reproducible)

All findings above were produced in this workspace; rerun to verify:

```bash
# Entry/navigation (Phase 1)
grep -n "class LaunchActivity" TMessagesProj/src/main/java/org/telegram/ui/LaunchActivity.java
grep -n "MAX_ACCOUNT_COUNT" TMessagesProj/src/main/java/org/telegram/messenger/UserConfig.java
grep -n "compileSdk\|minSdk" TMessagesProj/build.gradle

# Native network audit (Phase 2, condition 3)
find TMessagesProj/jni -maxdepth 1 -type d | sort
grep -c "native " TMessagesProj/src/main/java/org/telegram/tgnet/ConnectionsManager.java   # 40
grep -n "native_init\|native_setProxySettings" TMessagesProj/src/main/java/org/telegram/tgnet/ConnectionsManager.java
grep -rln "socket(\|connect(" TMessagesProj/jni --include="*.cpp" --include="*.c" --include="*.h"

# Call-site census (Phase 2)
grep -rn "sendRequest(\|sendRequestTyped(\|sendRequestSync(" TMessagesProj/src/main/java/org/telegram --include="*.java" | grep -v "tgnet/ConnectionsManager.java" | wc -l   # 1461
grep -rln "ConnectionsManager.getInstance" TMessagesProj/src/main/java/org/telegram --include="*.java" | wc -l   # 295
grep -rln "org.telegram.tgnet.TLRPC" TMessagesProj/src/main/java/org/telegram/ui --include="*.java" | wc -l   # 650

# Feature paths (Phase 2)
grep -n "processUpdates" TMessagesProj/src/main/java/org/telegram/tgnet/ConnectionsManager.java
grep -n "public void sendMessage(" TMessagesProj/src/main/java/org/telegram/messenger/SendMessagesHelper.java
grep -n "TL_contacts_importContacts\|TL_contacts_getContacts" TMessagesProj/src/main/java/org/telegram/messenger/ContactsController.java
grep -n "sendReaction" TMessagesProj/src/main/java/org/telegram/messenger/SendMessagesHelper.java
grep -n "CREATE TABLE" TMessagesProj/src/main/java/org/telegram/messenger/MessagesStorage.java | head

# Backup verification (condition 2) — run 2026-12-24 session
git ls-remote origin 'refs/tags/backup/*'
# f72a94acbaa498021c75a3866c03aeafe6a4c8b9  refs/tags/backup/pre-rebuild-v2.1.3
# 3248b00b0247991d2da51790e2d4bdc9bd870295  refs/tags/backup/pre-rebuild-v2.1.3^{}
git rev-list -n1 backup/pre-rebuild-v2.1.3        # 3248b00b0247991d2da51790e2d4bdc9bd870295
git merge-base --is-ancestor 3248b00 HEAD          # OK (exit 0): history intact, nothing deleted
```

File locations: Phase 1 report = `ARCHITECTURE_AUDIT.md` (this file, repo root);
Phase 2 map = `PHASE2_DEPENDENCY_MAP.md` (repo root). Backup tag → `3248b00` (xA Sh 2.1.3/205);
restore with `git checkout backup/pre-rebuild-v2.1.3` or `git reset --hard backup/pre-rebuild-v2.1.3`.
