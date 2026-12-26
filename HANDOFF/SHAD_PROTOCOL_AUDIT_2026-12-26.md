# Shad protocol and runtime audit — 2026-12-26

## Status

This branch contains an executable, candidate Shad v6 service layer. It is **not
live-verified** and is not yet connected to the stock application startup or
MTProto runtime. A dedicated Shad login fragment is exposed from the intro
screen; the stock `LoginActivity`, `LaunchActivity`, and `ConnectionsManager`
paths remain unchanged. No valid Shad host response was obtained in this
session, no phone/code/session credential was used, and no server login, session
restoration, message, media, reaction, or APK installation result is claimed.

The previous `8da34de` commit and this working tree must not be described as a
completed X.Art Shad client until the real-device gates below pass.

## References inspected

The following public, unofficial references were downloaded/read; they are
protocol evidence to reconcile, not proof of a live response:

- https://github.com/MEH2RAB/maxrubika — `TheClient.py` (API version 6), `client/base/request.py`,
  `send_code.py`, `sign_in.py`, `manual_login.py`, `core/cipher.py`, and the
  messaging/chat/contact method wrappers.
- https://github.com/AmirAli-khosravinejad/shadism — `shadism/methods.py`, `crypto.py`,
  `network.py`, and `types/{user,chat,message}.py`.
- https://github.com/Esi098/Shad-api — `docs/API.md` and `shad_api/` sources. This reference has
  different login/key and passphrase details and is retained as a conflict,
  not silently treated as authoritative.

## Decisions implemented in this working tree

- Discovery is now mandatory and has no built-in API-host fallback. The
  reference POST `getDCs` envelope is retried at most twice with bounded
  backoff. `getBaseInfo` uses its own api_version 0 POST envelope and is
  reported independently; its failure is not presented as an API connection.
- Both observed discovery shapes are parsed: direct `default_api_urls` and
  `API` code maps selected by `default_api`/`default_apis`. Socket and storage
  endpoints are excluded from API host selection. A healthy discovered host is
  reused; only read RPCs may fail over after a network error, while auth and
  mutating RPCs are never replayed on another host after ambiguity.
- A sandbox-only, credential-free attempt to POST getDCs and getBaseInfo on
  2026-12-26 ended in TLS/EOF for both endpoints. No valid server response,
  discovered live host, or live connection is claimed.
- `sendCode` sends the phone, nullable passkey, and SMS send type; it does not
  send `public_key`.
- A fresh RSA key pair is generated immediately before `signIn`; `signIn` sends
  the reference `public_key` field. The private key is used only for auth
  decryption and later request signatures.
- Login auth decoding accepts base64 RSA-OAEP-SHA1 only. Cleartext, hex, and
  PKCS#1 v1.5 fallback sessions are rejected. Base64 validation rejects
  arbitrary punctuation and malformed padding instead of filtering them away.
- Authenticated envelopes remain candidate v6 envelopes: transformed outer
  auth, AES-CBC/zero-IV `data_enc`, and RSA-SHA256 signature over the encoded
  payload. These still require server confirmation.
- If signIn succeeds but `registerDevice` encounters a network failure, the
  valid session is marked `deviceRegistered=false`; the account service can
  persist it through the encrypted store and offers an explicit retry path.
  It is not presented as a fully registered device.
- Repository operations require `accountId == session.serverUserGuid`. The
  session store and `AccountRuntime` also reject cross-account records.
- `getChats`, `getContacts`, and `getMessages` have bounded pagination and
  cursor validation. `getMessagesPage` returns the real `new_max_id` cursor.
  Message/contact/chat incremental RPC wrappers are present; update parsing and
  a live synchronization loop are not complete.
- Models accept the observed nested user/group/channel/bot shapes and the
  `abs_object`/`chat` metadata shape. `file_inline` identities are preserved.
- `IntroActivity` has a separate `Continue with xA Sh` action. It opens
  `ShadLoginFragment`, which implements phone, passkey, and verification-code
  steps using only `AuthRepository` and `ShadAccountService`. It does not use
  `LoginActivity`, TLRPC auth objects, or `ConnectionsManager`, and does not
  fabricate Telegram authorization responses. Login attempts and credentials
  remain in memory only.
- `ShadAccountFragment` shows the persisted Shad account state and an explicit
  retry action when sign-in succeeded but `registerDevice` was interrupted by a
  network error. It is a status/retry screen, not a claim that messaging sync
  or the stock Telegram UI has started.
- Discovery accepts root-level direct URL envelopes as well as nested `data`.
  Numeric/string DC codes must resolve through the `API` map; an unresolved
  scalar code is a protocol error instead of a guessed host. HTTP error
  responses are server results, not socket failures, and are not retried as
  network failover. Auth and mutating RPCs do not replay on another host.

## Unresolved protocol differences

1. MAXRubika and shadism generate a fresh key at signIn; the Esi098 example
   sends a key during sendCode and reuses it. This tree follows the former
   flow pending a real server test.
2. References differ on RSA key size (1024 versus 2048), device profile,
   device-hash representation, and whether digits occur in v6 auth tokens.
   The current candidate retains RSA-2048 and the web profile; no claim is
   made that this is the official Android profile.
3. The v6 passphrase references agree on chunk order for lowercase tokens but
   differ in how non-lowercase characters are handled. The implementation is
   deliberately fail-closed on malformed key material; live payload validation
   is still required.
4. HTTP/encrypted/plain response envelopes and pagination fields vary between
   references. The transport rejects missing/invalid success payloads rather
   than inventing data, but real payload samples are needed.

## Verification performed here

- `javalang` syntax parsing: the Shad service/test sources, including the new
  Discovery/host-ordering tests, parsed with zero syntax errors. This is
  **not** a Java/Android type-check or APK build.
- `git diff --check`: passed at the time of this audit.
- Added offline JUnit sources for passphrase, auth transform, temporary
  session shape, auth shape, pending-registration state, Discovery response
  shapes, sticky/bounded host ordering, and socket-free failover/replay rules.
  They have not been executed locally because this sandbox has no Android
  SDK/JDK toolchain; CI is the build gate, not a live protocol test.
- `javalang` parsed the transport, both new UI fragments, `IntroActivity`, and
  `ShadTransportTest`; `git diff --check` passed after the edits. These are
  syntax/diff checks, not Java type-checking or an Android build.
- CI run `51993717348` for commit `7d92eaf` finished as `failure` in job
  `160757660558`; the offline-test step completed but `Fail if Shad tests
  failed` failed and APK steps were skipped. The job-log and artifact download
  endpoints returned TLS/EOF in this sandbox, so the exact failing assertion
  was not observed. That run predates the local `INVALID_INPUT` test correction
  and the later UI/transport edits; it is not a result for the current tree.

## Required real-device/network gates (unrun)

1. Build and install the APK from the exact commit; record the APK hash and
   `aapt`/package identity.
2. On a device with a real Shad account and SMS access, perform sendCode,
   passkey (if applicable), signIn, and registerDevice. Record only non-secret
   status and user GUID; never log auth/private keys.
3. Kill/restart the app and verify encrypted session restoration without a
   new login. Disconnect/reconnect the network and verify the valid session is
   retained; retry pending device registration explicitly.
4. Verify two accounts cannot read or mutate each other's chats, contacts,
   messages, reactions, or sessions.
5. Verify real getChats/getContacts/getMessages pagination and incremental
   updates, then real text send/edit/delete/forward.
6. Verify real media upload/download, reactions, groups/channels,
   notifications, and search where supported. Disable and document any
   unsupported capability rather than simulating it.
7. Audit actual network destinations and startup gates: no Telegram login,
   MTProto/tgnet connection, proxy fallback, or Telegram server dependency in
   the Shad runtime.
