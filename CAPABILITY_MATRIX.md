# Capability Matrix — real Shad operations vs Telegram UI (Phase 3 gate)

Legend: **✅ device** = proven on user's device (2.1.2 login chain) ·
**📄 ref** = evidenced in maintained references (MAXRubika / shadism 2.0.0), device
confirmation pending in the new build · **❌** = no Shad support in references (declared,
never faked). "Verified" below always means *device/server-confirmed*, never "compiles".

| # | Feature | Real Shad operation | Data from server response | Send ✅ | Recv ✅ | Reusable Telegram UI | Really unsupported in Shad |
|---|---|---|---|---|---|---|---|
| 1 | Request SMS code | `sendCode{phone_number,pass_key,send_type:SMS}` | `phone_code_hash` (deep) | ✅ device | ✅ device | Phone entry screen | App-based code delivery (Telegram-style) |
| 2 | Passkey (2FA) | `SendPassKey` status → password page → re-`sendCode` | status fields | ✅ device (flow) | ✅ | Password screen | — |
| 3 | Sign in | `signIn{phone_number,phone_code,phone_code_hash,public_key}` | encrypted `auth` → OAEP decrypt | ✅ device | ✅ device | Code entry screen | QR login |
| 4 | Register device | `registerDevice` (post-login proof) | OK / INVALID_AUTH | ✅ device | ✅ | — (invisible) | — |
| 5 | Session restore | stored session + signed requests | server OK per request | ✅ device | ✅ | — | Sliding-token refresh (unknown) |
| 6 | Conversation list | `getChats{start_id}` paginated | `chats[]`, `has_continue`, `next_start_id` | ✅ device (login session only) | 📄 ref | `DialogsActivity`, tabs | Folders/archive server-side semantics (local-only if any) |
| 7 | New-message updates | `getChatsUpdates{state}` / `getMessagesUpdates` polling | incremental update payloads | — | 📄 ref (poller designed; push ❌ none) | `NotificationCenter` events | **Server push** — no push channel in references |
| 8 | Message history | `getMessages{object_guid,sort:FromMax,limit,max_id?}` | `messages[]` (message_id str, author_object_guid, text, type, reply_to_message_id, is_edited) | ✅ | 📄 ref | `ChatActivity` list | Older-page ID scheme risk (Phase 5 design) |
| 9 | Send text | `sendMessage{object_guid,rnd,text,reply_to_message_id?,file_inline?}` | server ack / returned message | 📄 ref | — | Composer, bubbles | Scheduled/self-destruct messages |
| 10 | Reply | `sendMessage` + `reply_to_message_id` | ack | 📄 ref | 📄 ref | Reply preview UI | — |
| 11 | Edit own message | `editMessage`-family (shadism `edit_message`) | ack + edited payload (`is_edited`) | 📄 ref | 📄 ref | Edit UI | Edit others' messages (permission) |
| 12 | Delete message | `deleteMessage(s)` (shadism; Global type) | ack | 📄 ref | 📄 ref | Delete UI | — |
| 13 | Forward | forward RPC (SDK surface) | ack | 📄 ref | 📄 ref | Forward picker UI | — |
| 14 | Reactions catalog | `getAvailableReactions` | reaction list | — | 📄 ref (MAXRubika extras) | Reaction picker | Custom emoji reactions (Telegram) |
| 15 | React / unreact | `actionOnMessageReaction{object_guid,message_id,reaction_id,action:Add\|Remove}` (legacy-verified shape) | ack; counts via updates | 📄 ref | 📄 ref | Reaction chips/counts | Animated custom reactions |
| 16 | Read state | `seenChats` | ack | 📄 ref | 📄 ref | Read ticks | — |
| 17 | Typing indicator | `sendChatActivity{object_guid,activity}` | ack | 📄 ref | 📄 ref | Typing row in chat | — |
| 18 | User profile | `getUserInfo{user_guid}` | user_guid, first/last_name, name, username, bio, phone, is_verified, is_deleted, avatar_thumbnail, online_status | ✅ | 📄 ref | `ProfileActivity` | Stories/full-info extras (Telegram `UserFull`) |
| 19 | Group info | `getGroupInfo{group_guid}` | group_guid, title/group_title, description, count_members, username, voice_chat_id | ✅ | 📄 ref | Group profile UI | Full admin-rights model (Telegram) |
| 20 | Channel info | `getChannelInfo{channel_guid}` | channel_guid, channel_title | ✅ | 📄 ref | Channel profile UI | — |
| 21 | Contacts | `getContacts{start_id}` paginated | `users[]` (user_guid, names, phone…), `has_continue/next_start_id` | ✅ | 📄 ref | `ContactsActivity` shell | Address-book as source of truth (forbidden by SPEC) |
| 22 | Upload file/photo/video/voice | `requestSendFile` → chunks → `/UploadFile.ashx` → `file_inline` | file id + access hashes | 📄 ref | — | Attach/progress UI | Instant-media MTProto semantics |
| 23 | Download media | `GetFile.ashx` (auth/file-id/access-hash-rec headers) | bytes + range | — | 📄 ref | Viewers/players/gallery | CDN edge semantics (Telegram) |
| 24 | Search | `searchGlobalObjects` + local cache index | matched objects/messages | 📄 ref | 📄 ref | Search screens | Hashtag/global post search (Telegram) |
| 25 | Block user | `set_block_user{user_guid,action}` (shadism client) | ack | 📄 ref | — | Block menu item | — |
| 26 | Update own profile | `updateProfile` (shadism client) | ack | 📄 ref | — | Edit-profile UI | Avatar crop pipeline (Telegram) — partial |
| 27 | Voice chats | `create/join/leaveVoiceChat…` (shadism client methods exist) | participants | 📄 ref | 📄 ref | **Deferred** — no Telegram-UI wiring in Phases 3-8 | Not declared supported in this rebuild until a phase wires it |
| 28 | Pin message | — | — | ❌ | ❌ | Pin UI exists but stays **disabled/hidden** | **No pin RPC in references** |
| 29 | 1:1 calls | — | — | ❌ | ❌ | VoIP UI **disabled** | No calling API in references (voice *chat* ≠ calls) |
| 30 | Stories | — | — | ❌ | ❌ | Surface removed | No stories RPC in references |
| 31 | Stars/gifts/premium | — | — | ❌ | ❌ | Surface removed | Telegram economy only |
| 32 | TON wallet | — | — | ❌ | ❌ | Surface removed | Telegram/TON only |
| 33 | Sticker/GIF remote packs | — | — | ❌ | ❌ | Panels hidden unless local assets | Remote pack fetch is MTProto/Telegram-CDN |
| 34 | Push notifications | — (polling instead) | — | ❌ | ❌ | Notification rendering reused | **No Shad push channel known**; Android background limits declared |

**Reading rule:** 📄 ref rows become ✅ only after the Phase 4–8 device gates pass.
Anything ❌ stays visibly absent — never simulated.
