# xArt Sh — Shad API capability matrix

Status key: **Verified (reference)** = method/host/crypto verified against the
reference client implementations listed below (source-level), implemented in
`org.telegram.messenger.shad`. **Live-tested** = exercised against the real
Shad service with a real account from xArt Sh itself. Nothing is marked
live-tested yet: this sandbox has no Android SDK, no device, and no Shad
credentials (see the migration document). Wire protocol details were taken
from the reference implementations, never invented.

## Transport and discovery (verified from reference source)

| Item | Value |
|---|---|
| DC discovery | `GET https://shgetdcmess.iranlms.ir/` → JSON `data.API` (code→URL map), `data.socket`, `data.default_api(s)`, `data.default_socket` |
| API transport | HTTPS POST JSON to the discovered API URLs (fallback across DCs) |
| Envelope (v6) | `{"api_version":"6", "auth": decodeAuth(auth) \| "tmp_session": tmpAuth, "data_enc": ..., "sign": ...}` |
| `data_enc` | AES/CBC/PKCS5Padding, key = `passphrase(auth)` (32 chars), IV = 16 zero bytes, standard Base64; plaintext = `{"method","input","client"}` JSON |
| `client` | `{"app_name":"Main","app_version":"yy.MM.dd","platform":"Android","package":"ir.medu.shad","lang_code":"fa"}` |
| `sign` | SHA256withRSA over the Base64 `data_enc` string (signed requests only) |
| Response | `data_enc` decrypted with the same key → `{status, status_det, data}`; success iff both are `OK` |
| File download | `POST https://shstorage{dc_id}.iranlms.ir/GetFile.ashx` with headers `auth`, `access-hash-rec`, `file-id`, `user-agent`, `start-index`, `last-index` (inclusive ranges) |
| File upload | `requestSendFile` → (file_id, dc_id, upload_url, access_hash_send); chunked POST to `upload_url` with `auth`, `file-id`, `total-part`, `part-number`, `chunk-size`, `access-hash-send` headers; `ERROR_TRY_AGAIN` restarts the upload |
| Realtime updates (reference) | WebSocket handshake `{"method":"handShake","auth":...,"api_version":"6","data":""}` + encrypted update frames. xArt Sh currently uses polling (`getChatsUpdates`/`getMessagesUpdates` exist; the sync engine polls `getChats`), so WebSocket is NOT_IMPLEMENTED in xArt Sh. |

Crypto vectors were verified with a transliteration test against the
reference `Cipher` implementation (300/300 auth transforms, plus AES
round-trip): `decodeAuth("abcdefghijklmnopqrstuvwxyzabcdef") =
"gfedcbazyxwvutsrqponmlkjihgfedcb"`,
`passphrase(...) = "zabcdefgjklmnopqhijklmnorstuvwxy"`.

## Method matrix

| Function | Shad method | Host/transport | Auth | Implemented in xArt Sh | Verified (reference) | Live-tested |
|---|---|---|---|---|---|---|
| Send verification code | `sendCode` `{phone_number, pass_key, send_type:"SMS"}` | DC-discovered HTTPS | tmp_session | `ShadApiClient.sendCode` | Yes | No |
| Two-step pass key | `sendCode` again with `pass_key` when server answers `SendPassKey` (+`hint_pass_key`) | HTTPS | tmp_session | `ShadLoginActivity` | Yes | No |
| Sign in | `signIn` `{phone_number, phone_code, phone_code_hash, public_key}`; response `auth` is RSA-OAEP encrypted | HTTPS | tmp_session | `ShadApiClient.signIn` + `newLoginPublicKey` | Yes (crypto vectors) | No |
| Session restore | stored `auth` + RSA private key (Keystore-encrypted locally) | — | signed | `SecureSessionStore`, `ShadAccountRegistry.restoreAccounts` | Yes (design mirrors reference session: auth/guid/private_key) | No |
| My profile | `getUserInfo` `{}` (self) / `{user_guid}` | HTTPS | signed | `getMe`, `getUserInfo` | Yes | No |
| Chat list | `getChats` `{start_id}` paginated (`has_continue`, `next_start_id`) | HTTPS | signed | `getAllChats` | Yes | No |
| Chat info | `searchChatMessages`/abs-chat shapes tolerated in parser; dedicated `getAbsChats` not yet wired | HTTPS | signed | partial (`ShadSyncEngine.parseConversation`) | Partial | No |
| Message history | `getMessages` `{object_guid, sort, limit:25, max_id/min_id, filter_type}` | HTTPS | signed | `getMessagesPage`, `getRecentMessages` | Yes | No |
| Receive updates (poll) | `getChatsUpdates` `{state}`, `getMessagesUpdates` `{object_guid, state}` | HTTPS | signed | client methods exist; engine polls `getChats` + per-chat `getMessages` | Yes | No |
| Receive updates (WS) | WebSocket handshake (above) | WSS socket from DC discovery | auth | NOT_IMPLEMENTED | Reference only | No |
| Send text | `sendMessage` `{object_guid, text, reply_to_message_id?, rnd}` | HTTPS | signed | `sendTextMessage` | Yes | No |
| Reply | `sendMessage` with `reply_to_message_id` | HTTPS | signed | wired in client; UI bridge pending | Yes | No |
| Edit | `editMessage` `{object_guid, message_id, text}` | HTTPS | signed | `editMessage` | Yes | No |
| Delete | `deleteMessages` `{object_guid, message_ids[], type: Global\|Local\|Scheduled}` | HTTPS | signed | `deleteMessages` | Yes | No |
| Forward | `forwardMessages` `{from_object_guid, to_object_guid, message_ids[], drop_author}` | HTTPS | signed | `forwardMessages` | Yes | No |
| Pin/Unpin | `setPinMessage` `{object_guid, message_id, action: Pin\|Unpin}` | HTTPS | signed | `setPinMessage` | Yes | No |
| Reactions add/remove | `actionOnMessageReaction` `{object_guid, message_id, reaction_id, action: Add\|Remove}` | HTTPS | signed | `actionOnMessageReaction` (UI must update only after server OK) | Yes | No |
| Mark seen | `seenChats` `{seen_list: {guid: message_id}}` | HTTPS | signed | `markSeen` | Yes | No |
| Image/video/voice/file send | `requestSendFile` + chunk upload, then the corresponding send method with `file_inline` | HTTPS | signed | `uploadFile` done; per-type send methods PARTIALLY implemented (file object produced; UI attach bridge pending) | Yes (upload protocol) | No |
| Media download | `GetFile.ashx` ranged POST (above) | `shstorage{dc}` HTTPS | auth header | `downloadFile` | Yes | No |
| Profile image | file object from profile/chat info + `GetFile.ashx` | HTTPS | auth header | PARTIALLY (download primitive ready) | Partial | No |
| Contacts | `getContacts`, `getContactsLastOnline` | HTTPS | signed | NOT_IMPLEMENTED in xArt Sh UI | Reference only | No |
| Device registration | `registerDevice` (device-info input built by reference client) | HTTPS | signed | NOT_IMPLEMENTED in xArt Sh | Reference only | No |
| Notifications / push | no Shad push channel verified in reference clients; engine polls in-process | — | — | NOT_IMPLEMENTED (no background claim made) | No | No |
| Privacy/security settings | reference exposes settings methods (general/privacy/security docs) | HTTPS | signed | NOT_IMPLEMENTED in xArt Sh | Reference only | No |

## Explicitly unsupported (removed from the product surface)

| Telegram feature | xArt Sh state |
|---|---|
| Stories (circles, viewer, recorder, sync) | Removed from chat list (`DialogsActivity.updateStoriesVisibility` forced hidden; `MessagesController.storiesEnabled()` returns false). Stories classes still exist in the tree but are unreachable from the inbox and never synced by the Shad engine. |
| Fake Premium / blue check for everyone | Removed: `XArtFeatures.forceVerified` and all call sites deleted; team black-badge rendering removed from DialogCell/ProfileActivity/ProfileSearchCell/ChatAvatarContainer/CheckBoxUserCell. Badges render only from server-provided `user.verified`. |
| Hyper Island | Completely removed (`XArTelIslandView` deleted, detach from DialogsActivity/ChatActivity, strings removed). |
| Telegram auto-join channels | Removed (`maybeAutoJoinChannels` and call sites deleted). |
| Telegram proxy (MTProto/SOCKS) | No Shad equivalent; capability registry marks unsupported. Legacy proxy screens still exist in the Telegram UI tree (see migration doc, Phase 11 remainder). |
| Telegram Stars/Gifts/Wallet/Bots/MiniApps/Passport | UNSUPPORTED_BY_SHAD in the capability registry; not surfaced by the Shad layer. |

## Error/rate-limit notes

- Errors surface as `ShadApiException(status_det)`; callers must not show
  success on error (enforced in `QuickReplyManager.sendText` and the login UI).
- Rate limits are not published by the reference clients; the sync engine
  therefore polls conservatively (shared 2-thread pool, 30 s base interval,
  exponential backoff to 2 min, one in-flight sync per account).
- Auth token format: 32 lowercase letters; `passphrase` derivation assumes
  that shape (reference behaviour).
