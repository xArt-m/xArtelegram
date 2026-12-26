# Phase 2 — Complete Dependency Map (for approval before any code change)

**Status: NO CODE CHANGES in this phase.** This map is the approval artifact.
Per the agreed rule, the change map for every subsequent phase will be presented
before touching files. No synthetic TLRPC, no mock backend, no fake success anywhere
in the rebuild: every rendered item will come from real Shad responses.

**Network hypothesis (user-reported, NOT yet verified — treat as hypothesis):**
Shad may operate on the Iranian domestic network and answer only Iranian IPs /
Iranian servers. This must be tested on a real device with real in-Iran internet
before being treated as fact. Consequences if true: direct connection (no device
proxy/VPN consultation) is correct in-Iran; this sandbox (non-Iranian egress)
getting `curl 000` would be a *reachability* result, and must never be confused
with protocol failure. Conversely, a protocol/auth failure reported by the server
is real evidence regardless of geography. Live verification therefore happens
only on the user's device; until then every network claim stays labelled.

---

## 1. Native code audit — network vs processing-only (condition 3)

Evidence: `find TMessagesProj/jni -maxdepth 1 -type d`; socket/connect grep over
`*.cpp/*.c/*.h`; `ConnectionsManager` native surface (40 `native` methods).

| Native component | Network? | Evidence | Verdict for rebuild |
|---|---|---|---|
| `jni/tgnet/` (Connection, Datacenter, Handshake, ConnectionsManager.cpp) | **YES — MTProto** | socket/connect in core files | Must become **unreachable**: `native_init` is never called with a Shad session (it takes Telegram `apiId`, FCM `regId`, proxy settings — tgnet/ConnectionsManager.java:750,1054). Phase 9 gate proves zero tgnet requests |
| `jni/TgNetWrapper.cpp` | YES (JNI bridge to tgnet) | socket/connect match | Same as above |
| `jni/voip/` (+ bundled libevent) | **YES — calls** | libevent evdns/evhttp sources | No Shad calling API in references → VoIP UI disabled Phase 9 |
| `jni/tde2e/` | Calls-adjacent (E2E call encryption) | — | Disabled with VoIP |
| `jni/wallet/`, `jni/gram-wallet/` (Rust TON wallet-engine), `prebuild/include/wallet-engine` | **YES — TON blockchain** | socket/connect in wallet_engine.cpp | Telegram-ecosystem feature; no Shad equivalent → UI surface removed, engine unreachable |
| `jni/rust-bundle/` | Rust bundle for wallet stack | Cargo project | Same as wallet; verify no other consumer in Phase 9 |
| `jni/openssl/` | No (crypto library) | — | Reusable processing lib; harmless (our Shad crypto uses JCA, no dependency) |
| ffmpeg prebuilds, `jni/image.cpp`, `fast-edge`, `gifvideo`, `lottie.cpp`, `prisma/` | No (media/render processing) | no sockets | **Reusable UI/media processing — kept** |
| `jni/SqliteWrapper.cpp` | No (local DB) | — | Reusable |
| `jni/intro/`, `twidget/` | No Android-network use found | one `connect(` grep hit in twidget-seccomp (to re-verify Phase 9) | Kept as-is; re-verify |

**Java network couplings to sever (evidence):**
- `org.telegram.tgnet.ConnectionsManager` — 40 native methods; `native_setProxySettings`
  (:710,:713,:1054) is the Telegram-proxy path the user experienced; `native_init` (:750)
  binds apiId/regId. **Rule: with any Shad session present, tgnet is never initialized,
  never given proxy settings, never sent a request.** Connection status shown to the user
  comes from Shad transport state only.
- HTTP hosts in `messenger/`+`ui/` (grep census): `t.me` (52), `telegram.org` (9),
  `promote.telegram.org` (9), `fragment.com` (9), TON hosts — all link/defunct-surface
  constants; sticker/GIF packs fetch via MTProto (`MediaDataController` → `TL_messages_getStickers`
  :2032). Shad equivalents do not exist in references → those panels become unsupported-declared.

## 2. `sendRequest` call-site census (1461 sites outside ConnectionsManager)

Top files (grep `-c sendRequest|sendRequestTyped|sendRequestSync`):

| File | Sites | Feature area | Shad verdict |
|---|---:|---|---|
| `messenger/MessagesController.java` | 190 | dialogs/users/chats core | Rewire behind repositories (Ph.5) |
| `messenger/MediaDataController.java` | 61 | stickers/GIFs/emojis packs/stories media | No Shad equiv. → unsupported panels |
| `ui/Stars/StarsController.java`, `StarGiftSheet.java` | 43+32 | Telegram Stars economy/gifts | **Remove surface** — no Shad equivalent |
| `ui/LoginActivity.java` | 40 | Telegram auth state machine | Replaced by Shad auth flow (Ph.4) |
| `ui/LaunchActivity.java` | 39 | shell glue, deep links | Rewire (account switching → Shad accounts) |
| `ui/Stories/StoriesController.java` | 38 | Stories | No Shad RPC in references → unsupported |
| `ui/ChatActivity.java` | 36 | chat screen actions | Rewire to MessageRepository (Ph.7) |
| `messenger/voip/VoIPService.java` | 35 | calls | Disabled (Ph.9) |
| `messenger/FileRefController.java` | 35 | file reference refresh (MTProto) | Replaced by Shad media repo (Ph.7) |
| `messenger/SendMessagesHelper.java` | 31 | sending pipeline | Rewire (Ph.7) |
| `ui/PassportActivity.java` | 22 | Telegram Passport | Remove surface |
| `ui/ProfileActivity.java` | 20 | profile actions | Rewire to UserRepository (Ph.5) |
| `ui/Wallet/GramWallet.java` | 18 | TON wallet | Remove surface |

295 files reference `ConnectionsManager.getInstance`. **650 UI files import `TLRPC`.**
The strategy is therefore *not* surgical patching of 1,461 sites: a service layer owns
all Shad operations; controller seams are rewired feature-by-feature (Phases 5–8),
and Telegram-only surfaces (Stars/Stories/Wallet/Passport/VoIP/proxy) are removed (Ph.9).

## 3. Per-feature dependency map

Legend — **UI** reusable part · **TG** Telegram-backend coupling · **New** adapter/repository ·
**Shad** real equivalent · **OK** supported?

### 3.1 Authentication & session
- **UI:** `LoginActivity` phone/code/password screens (11k lines, mostly reusable layout),
  `LaunchActivity` account gating.
- **TG:** `TL_auth_sendCode/signIn/signUp/checkPassword` via `ConnectionsManager` (40 sites);
  session = MTProto auth key in tgnet config; `UserConfig.isClientActivated()` gates the shell.
- **New:** `AuthRepository` + `SessionStore` (encrypted, per-account) + `AccountSessionManager`.
- **Shad:** `sendCode`/`signIn` v6 (§11 of audit). SMS + passkey (SendPassKey) flows verified on device (2.1.2).
- **OK:** ✅ Yes (device-proven login). Session expiry → Shad auth error view, other accounts untouched.

### 3.2 Unified inbox / dialog list
- **UI:** `DialogsActivity` (14.6k lines) + `MainTabsActivity` tabs — fully reusable.
- **TG:** `MessagesController` dialog caches fed by MTProto `messages.getDialogs`/updates;
  persisted in `MessagesStorage` (`dialogs`, `saved_dialogs` tables).
- **New:** `ConversationRepository` (all accounts merged, per-item `accountId`) + `SyncManager`.
- **Shad:** `getChats` paginated + `getChatsUpdates` polling (MAXRubika-evidenced).
- **OK:** ✅ Yes.

### 3.3 Chat screen — send/receive text
- **UI:** `ChatActivity` (49k lines) bubbles/composer/menus — reusable.
- **TG:** receive via tgnet push → `ConnectionsManager` → `MessagesController.processUpdates`
  (:374,:526,:883 in tgnet/ConnectionsManager.java); send via `SendMessagesHelper.sendMessage`
  (:4492) → MTProto `messages.sendMessage`.
- **New:** `MessageRepository` behind the same controller seams; `TlrpcMapper` presents REAL
  Shad messages to the stock views (presentation mapping only — data is genuine).
- **Shad:** `sendMessage{object_guid,rnd,text,reply_to_message_id?,file_inline?}`; history `getMessages`.
- **OK:** ✅ Yes. **History pagination caveat:** stock UI assumes MTProto message IDs;
  older-page loading needs the Phase-5 ID-scheme design (declared risk in Phase 1 report §8).

### 3.4 Message operations: reply/edit/delete/forward/copy/multi-select
- **UI:** context menus, selection mode, reply preview — reusable.
- **TG:** `SendMessagesHelper` MTProto calls (`messages.editMessage/deleteMessages/forwardMessages`).
- **New:** `MessageRepository` operations, executed on the owning account, UI-confirmed only after server ack.
- **Shad:** edit/forward/delete RPCs exist in references; copy/multi-select are local UI ops.
- **OK:** ✅ Yes for reply/edit/delete/forward. ❌ Pin/unpin: **no RPC in references → declared unsupported** (no fake pin).

### 3.5 Reactions
- **UI:** reaction picker/counts in `ChatActivity` — reusable.
- **TG:** `ChatActivity:34592` → `SendMessagesHelper.sendReaction` (:4028) → `TL_messages_sendReaction`.
- **New:** `ReactionRepository` (fetch counts/mine, send Add/Remove via owning account, server-confirmed).
- **Shad:** `actionOnMessageReaction{object_guid,message_id,reaction_id,action}` (reference-evidenced).
- **OK:** ✅ Yes (real RPC; no local-only emoji overlays). Reaction *catalog* limits follow server data.

### 3.6 Media upload
- **UI:** attach flows, progress UI in `SendMessagesHelper`/chat — reusable.
- **TG:** `upload.saveFile` parts via tgnet.
- **New:** `MediaRepository` upload pipeline.
- **Shad:** `requestSendFile` → 128KiB chunks → `/UploadFile.ashx` → `file_inline` in sendMessage.
- **OK:** ✅ Yes.

### 3.7 Media download & viewing (photo/video/file/voice)
- **UI:** `PhotoViewer`, video player, document/voice players, galleries — reusable.
- **TG:** `FileLoader.loadFileInternal` (:822) resolves `TL_fileLocation` → tgnet file DCs;
  `FileRefController` refreshes expired refs (35 sites).
- **New:** `MediaRepository` download (`GetFile.ashx`) + FileLoader-level intercept so stock
  viewers receive real Shad bytes; local cache per account.
- **Shad:** `GetFile.ashx` (reference-evidenced) with auth/file-id/access-hash-rec headers.
- **OK:** ✅ Protocol yes; **engineering risk highest in Phase 7** (intercept design + device verification required before claiming support).

### 3.8 Contacts
- **UI:** `ContactsActivity` (1.5k lines) list/search — reusable shell.
- **TG:** `ContactsController` → `TL_contacts_importContacts` (:1357) + `TL_contacts_getContacts` (:1522);
  Android address-book import.
- **New:** `ContactRepository` — Shad server contacts are source of truth; unified across accounts,
  deduped by `user_guid`, ownership preserved, failures never drop entries.
- **Shad:** `getContacts{start_id}` paginated (`users[]`, phone) — reference-evidenced.
- **OK:** ✅ Yes. Android address book: optional, separate, never a replacement.

### 3.9 Profiles / user resolution (the "Deleted Account" defect class)
- **UI:** `ProfileActivity` (18k lines) — reusable.
- **TG:** `MessagesController.loadFullUser` (:5742) → `users.getFullUser`; caches in controller/storage.
- **New:** `UserRepository` — persistent cache + background refresh; **Deleted shown only when
  server marks `is_deleted`**; empty/error ≠ deleted; fallback to real identifiers only.
- **Shad:** `getUserInfo{user_guid}`; nested user in `getChats`; contacts payload.
- **OK:** ✅ Yes.

### 3.10 Groups & channels
- **UI:** group/channel profile & member lists — reusable.
- **TG:** `TL_chat`/`TL_channel` RPCs (`messages.getFullChat`, member mgmt, join/leave…).
- **New:** `GroupRepository`/`ChannelRepository` (read + send; management only where RPC exists).
- **Shad:** `getGroupInfo`/`getChannelInfo`; list via `getChats` types; member lists per references where available.
- **OK:** ✅ Partial — exactly what references expose; anything else declared unsupported, never faked.

### 3.11 Search
- **UI:** search screens — reusable.
- **TG:** `messages.search`/`contacts.search` MTProto.
- **New:** `SearchRepository` — local index over cached Shad data + `searchGlobalObjects` server search.
- **Shad:** `searchGlobalObjects` RPC (reference-evidenced presence in SDK).
- **OK:** ✅ Conversations/users/groups via server; in-conversation message search follows local cache.

### 3.12 Notifications & background sync
- **UI:** notification rendering/grouping in `NotificationsController` — partially reusable.
- **TG:** `GcmPushListenerService.onMessageReceived` (:21) → MTProto-encrypted push blobs;
  FCM deps (`firebase-messaging`, `firebase-pnv`).
- **New:** `NotificationRepository` driven by `SyncManager` polling (per-account);
  local notifications only, correct names/accounts, reply actions route to owning account.
- **Shad:** no push channel exists in references → **polling is the honest mechanism**;
  Android background limits declared (no guaranteed instant delivery claim).
- **OK:** ⚠️ Partial by platform reality — declared, not disguised.

### 3.13 Settings / proxy / connection status
- **UI:** settings layout reusable; **Proxy screens removed** (`ProxyListActivity`, `ProxySettingsActivity`).
- **TG:** tgnet proxy settings + MTProto connection state.
- **New:** connection status = Shad transport state per account (honest Connected/Disconnected).
- **Shad:** direct HTTPS to DCs (Iranian-IP reachability per §0).
- **OK:** ✅ Yes — no Telegram proxy config remains.

### 3.14 Telegram-only surfaces (no Shad equivalent → removed/disabled, Phase 9)
Stars economy & gifts (75 sites), Stories (38), TON Wallet (18 + native engine), Passport (22),
VoIP calls (35 + native), sticker/GIF remote packs (61 in MediaDataController — local/emojified
fallback only where possible, else hidden), Premium/ads/boosts. **None will be faked.**

## 4. Data layer map (`MessagesStorage`, per-account SQLite `files/account{N}/`)

| Table/area | Telegram coupling | Rebuild handling |
|---|---|---|
| `messages_v2` (`data` BLOB = serialized `TL_message`) | Full TLRPC serialization | New Shad-owned store keyed by (accountId, chatGuid, messageId); `TlrpcMapper` materializes view objects at read time from real data |
| `dialogs` / `saved_dialogs` | MTProto dialog state | `ConversationRepository` state; unified cross-account view with `accountId` per row |
| `params` (seq/pts/qts) | MTProto update cursors | Irrelevant to Shad; Shad cursors live in `SyncManager` state per account |
| `messages_holes` / `media_holes_v2` | MTProto gapfill | Replaced by Shad pagination cursors |
| `users`/`chats` caches | TLRPC objects | `UserRepository` persistent cache (§3.9) |

Migration rule: fresh Shad DB files per account; **no attempt to reinterpret old Telegram-shaped rows**;
cache is never authoritative over server state (SPEC §11/§19).

## 5. Priority order → phase mapping (user §6 order)

1. Stable real Shad connection → **Phase 3** (transport) ·
2. Auth & session → **Phase 4** ·
3. Telegram-independent data model → **Phase 3** (models) ·
4. Real multi-account → **Phases 4–5** ·
5. Instant receive → **Phase 6** ·
6. Profiles & contacts → **Phase 5** ·
7. Send/receive messages → **Phases 5/7** ·
8. Files & media → **Phase 7** ·
9. Reactions & ops → **Phase 7** ·
10. Groups/channels/notifications/search → **Phase 8** ·
11. Telegram backend removal → **Phase 9** · perf/security → **Phase 10** · release+tests → **Phase 11**.

**Build after every phase is mandatory — and a green build is never claimed as working
functionality.** Live gates require device evidence (Iranian IP), per phase checklist.

## 6. Requested decision

Phase 2 deliverable = this map (+ Phase 1 evidence appendix). **No file will be changed
until this map is approved.** On approval, Phase 3 begins with its own change-map
(file list + architecture) presented first, then code, then build.
