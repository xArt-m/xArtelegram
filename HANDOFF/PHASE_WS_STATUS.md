# xA Sh — Phase report: live WebSocket + 9-state connection model + real status UI

Branch: `arena/ddc3795e-xartelegram`
Commit: **`68eac7a`** (parent `c0fcb4a`)
Build: workflow `455840084` → run **`51994877179`** (pending result at time of writing; see §7)

---

## 1. What was actually broken before this commit

| # | Symptom | Real cause | Where |
|---|---------|-----------|-------|
| W1 | Updates only arrived by polling; no realtime | No Shad WebSocket implementation existed at all (`wss://shsocket*.iranlms.ir:80`, `handShake` with `api_version:"5"`) | new `shadservice/realtime/*` |
| W2 | The 9 connection states existed as an enum but were never produced | `ShadConnectionState` was dead code; the UI printed `account.status.name()` (4 enum values) | `XArtAccountsActivity` |
| W3 | Settings still offered a Telegram **Proxy** screen, which does nothing in the Shad path (`Proxy.NO_PROXY` is forced) | Proxy UI never removed when the transport was replaced | `DataSettingsActivity`, `DialogsActivity`, `LinkManager`, `ProfileActivity`, `LaunchActivity` |
| W4 | A WebSocket push could have duplicated polls | `ShadUpdates.Loop` had no re-entrancy guard: a `nudge()` while a poll was running + the `finally` reschedule = two loops per account | `ShadUpdates` |

## 2. Code added

**`shadservice/realtime/ShadWebSocket.java`** (new, ~470 lines)
- RFC 6455 client: client-side masked text frames, ping/pong, close, fragmented-size limit (4 MB).
- Opening handshake validates `Sec-WebSocket-Accept` (SHA-1 + GUID). A mismatch **fails the connection** — verification is never skipped.
- TLS is the platform `SSLSocketFactory` (system trust store + hostname verification). No `TrustManager` overrides anywhere.
- Origin `https://web.shad.ir`, `Sec-WebSocket-Version: 13`, keep-alive `{}` text frames every 25 s idle (documented Shad keep-alive).
- No reconnection logic inside (policy lives in `ShadRealtime`, one place).

**`shadservice/realtime/ShadRealtime.java`** (new, ~300 lines)
- **One socket per account**, URL taken from the real `getDCs` pool (`HostRegistry.discoveredSockets()`); no hardcoded socket host, and if discovery returned nothing the state is honestly `SERVER_UNAVAILABLE` and it retries — it never invents a host.
- Handshake body exactly as documented: `{"api_version":"5","auth":<transformV6(auth)>,"data":"","method":"handShake"}`.
- **A push is a signal, not data.** On a push it calls `ShadUpdates.requestImmediatePoll(accountId)` (throttled to 400 ms). Missed pushes therefore cannot lose messages — the state-based poll remains the authority and already de-duplicates.
- Failure classification: missing/undecodable auth → `AUTHENTICATION_REQUIRED`; empty socket pool → `SERVER_UNAVAILABLE`; open → `CONNECTED`; close/timeout → `RECONNECTING` with exponential backoff (3 s → 60 s, capped). **A dead socket never marks the account disconnected.**
- `describe()` for UI/diagnostics contains host + state + reason only, never the token.

## 3. Code changed

| File | Change |
|---|---|
| `shad/ShadUpdates.java` | `start()` attaches the live channel, `stop()` detaches it; new `requestImmediatePoll()`; `Loop.nudge()`; **loop guard** (`schedLock` + `AtomicBoolean running` + `pendingImmediate`) so a push cannot double-schedule a poll; added the missing `FileLog` import |
| `shadservice/transport/HostRegistry.java` | `discoveredAtMs()` — honest "last discovery" for the status page |
| `ui/XArtAccountsActivity.java` | rows now show **API state** (via the 9-state enum), **live channel** state + socket host, **active server**, **last sync time**; 2 s live refresh while resumed; new network-status dialog (discovery time, `getDCs` API hosts, pinned host, socket pool, storage DCs, per-account API/live/last-sync). No tokens. |
| `ui/DataSettingsActivity.java` | "Proxy" row → `XArtNetworkStatus`, opens the accounts/status screen |
| `ui/ProfileActivity.java`, `ui/LinkManager.java`, `ui/DialogsActivity.java`, `ui/LaunchActivity.java` | same redirection for the global-search entry, `tg://settings/data/proxy`, the overflow menu item, and the title-overlay action |
| `res/values/strings.xml` | `XArtNetworkStatus`, `XArtNetworkNotDiscovered` |

Not touched: the stock Telegram login screen (no layout/logic change at all), and the proxy button *inside* the login screen (removing it would be a login-UI change, which is explicitly forbidden — recorded as a remaining item below).

## 4. Protocol facts used (source of truth)

From `github.com/Esi098/Shad-api` (`docs/API.md`, MIT, verified against `web.shad.ir` 4.4.26):

- Discovery `POST https://shgetdcmess.iranlms.ir` `{"api_version":"4","method":"getDCs","data":{}}` → `default_api_urls`, `default_sockets`, `storages`.
- Socket handshake `{api_version:"5", auth, data:"", method:"handShake"}` → `{"status":"OK"}`; `{}` keep-alive; pushes may be incomplete → state polling required.
- Normal envelope `{api_version:"5", auth, data_enc}`; response `{status,status_det,data|data_enc}`.

## 5. Tests performed here (sandbox)

| Test | Result |
|---|---|
| Brace/quote balance audit of every edited file | pass (depth 0 on all 9 files + 2 new files) |
| `strings.xml` XML parse | pass |
| Existence check of every cross-file API used (`HostRegistry.get/pinnedHost/discoveredSockets/discoveredStorages/discoveredAtMs`, `ShadConnectionState.label`, `WireCrypto.transformV6`, `ShadAccount` fields, `AndroidUtilities.runOnUIThread/cancelRunOnUIThread`, `ShadDiagnostics.log`) | all present, signatures matched |
| Compile | **not possible in the sandbox** (no JDK/SDK) → CI |
| Runtime / live Shad | **not possible in the sandbox** (no route to `*.iranlms.ir`) → owner's Iranian device |

## 6. Still unproven (explicitly not claimed)

1. Socket acceptance of `wss://…:80` (TLS on port 80) — implemented as published, first live proof needed on device.
2. Whether Shad pushes carry `message_updates`/`chats` in the payload shape assumed by the nudge heuristic (the heuristic only decides *whether to poll*, so a miss costs latency, never correctness).
3. Storage download path (`GetFile.ashx` + `access-hash-rec`) — not exercised yet.
4. Unified-inbox runtime (per-account namespaces feeding one list) — architecture exists, real multi-account sync not yet verified live.
5. Remaining Telegram proxy button on the **login** screen (blocked by the no-login-UI-change rule; needs owner permission).

## 7. Build

- Dispatch: `gh workflow run 455840084 --ref arena/ddc3795e-xartelegram`
- Run: **`51994877179`** @ `68eac7a` → **success** (completed 19:50 UTC)
- Artifact: **`xart-sh-apk`**, id `17932307043`, **145,831,623 B**, not expired
  → `https://github.com/xArt-m/xArtelegram/actions/runs/51994877179`
- Previous known-good: run `51978148793` @ `3e434e8` success, artifact `xart-sh-apk` 145,814,979 B.

So the APK now contains: the four-root connection fix (`c0fcb4a`) **and** the live update
WebSocket + 9-state UI + real network-status pages (`68eac7a`). Compilation is proven by CI;
**runtime behaviour against live Shad servers is still unproven** (see §6) because the build
sandbox has no route to `*.iranlms.ir` — that test belongs on the owner's Iranian device.

## 8. Verified-not-changed (so the next developer doesn't "re-fix" it)

- Wrong-account send is structurally impossible: every send/edit/delete/read/typing/media call
  resolves its account through `ShadUnifiedAdapter.accountForDialog(dialogId)`, i.e. from the
  dialog's own `accountId|guid` namespace — never from the "active" account.
- The shell account (0) still owns the synthetic peers; that is display-only and issues no MTProto
  request (the MTProto guard in `tgnet/ConnectionsManager` is unconditional).
