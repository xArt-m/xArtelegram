# xA Sh — Shad API documentation (as implemented)

All networking is Shad HTTP API v6 over JSON (`ShadClient`). Base URL default:
`https://shadmessenger2.iranlms.ir/` (overridable in `ShadConfig.setBaseUrl`); another
documented DCS is `https://shgetdcmess.iranlms.ir/`. **These endpoints come from
unofficial public Shad client libraries and are not an official guaranteed API — verify
every call against a real account before relying on it.**

## Session fields

`auth`, `private_key`, `public_key`, `phone_number`, `user_guid`, `device_guid`,
`user_agent`, `api_version` (6), `app_version` (1.05), `phone_code_hash`. Sensitive
fields are stored encrypted (Android Keystore AES-GCM) in `ShadSession`.

## Methods used (`ShadConfig.Method`)

| Method | Where |
|---|---|
| `requestCode` | `ShadAuth.requestCode` (phone → code) |
| `signIn` | `ShadAuth.signIn` (code → session) |
| `twoStepVerify` | `ShadAuth.twoStepVerify` |
| `getUserInfo` | `ShadAuth.getSelf` |
| `getChats` / `getHistory` | `ShadMessaging` |
| `sendMessage` / `forwardMessage` / `deleteMessage` / `editMessage` | `ShadMessaging` (always on the conversation's own account) |
| `searchMessages` | `ShadMessaging.search` |
| `getUpdates` | `ShadUpdates` per-account polling (offset-based dedup, exponential backoff 1.5s→30s) |
| `uploadFile` / `sendFile` / `downloadFile` | `ShadMedia` (multipart upload, progress callbacks) |
| `getContacts` / `getGroups` / `getChannels` / `getMembers` / `getSessions` / `logout` / `registerDevice` / `getDCs` | constants reserved in `ShadConfig.Method` |

## Adaptation points (must be verified live)

- `ShadClient.Serializer` — if the live servers expect an encrypted/serialized envelope
  instead of plain JSON, plug it in here; nothing else changes.
- `ShadAuth.parseLogin` — exact response field names for `auth`/`user_guid`/keys.
- `ShadMedia.uploadFile/downloadFile` — exact multipart fields / download URL layout.

Never-commit rule: no real tokens, private keys, passwords or session files in git.
