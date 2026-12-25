# xArtelegram

An unofficial third-party Telegram client for Android 6.0+ (API 23+), package `com.xartelegram.app`.
Support: [@idofss](https://t.me/idofss)

**Status: source patch, not yet compiled. There is no APK yet, and nothing has been run on a device.**

## ساخت APK (راهنمای فارسی)
**فایل `local.properties` شامل api_id و api_hash شماست. آن را و این آرشیو را برای کسی نفرستید و در مخزن عمومی قرار ندهید.**

ابتدا از https://my.telegram.org بخش API development tools مقدار `api_id` و `api_hash` خودتان را بگیرید.

**روش ۱: لینوکس (Ubuntu) یا WSL2 در ویندوز.** JDK 21، git، curl و unzip را نصب کنید، حدود ۴۰ گیگابایت فضای خالی داشته باشید و در پوشه پروژه اجرا کنید:

    bash build.sh

**روش ۲: GitHub Actions.** همه فایل‌ها (شامل پوشه مخفی `.github`) را با git داخل یک مخزن push کنید. آپلود از مرورگر برای این تعداد فایل مناسب نیست:

    git init && git add -Af -- . ':!local.properties' && git commit -m xArtelegram
    git branch -M main && git remote add origin <آدرس مخزن شما> && git push -u origin main

سپس در Settings > Secrets and variables > Actions دو مقدار `TELEGRAM_API_ID` و `TELEGRAM_API_HASH` را اضافه کنید و از تب Actions گزینه Build xArtelegram APK را اجرا کنید.

**روش ۳: Android Studio.** `bash fetch_deps.sh` را اجرا کنید (در ویندوز با Git Bash)، پروژه را باز کنید، دو مقدار بالا را به صورت `TELEGRAM_API_ID=...` و `TELEGRAM_API_HASH=...` در `local.properties` بنویسید و `:TMessagesProj_App:assembleAfatDebug` را بسازید. ساخت کتابخانه‌های native روی خود ویندوز آزموده نشده؛ WSL2 یا لینوکس توصیه می‌شود.

نیازها: JDK 21، Android SDK 36، build-tools 36.0.0، NDK 27.2.12479018، CMake 3.22.1.
خروجی: `TMessagesProj_App/build/outputs/apk/`

امضای Release (اختیاری): متغیرهای `XARTELEGRAM_KEYSTORE`, `XARTELEGRAM_STORE_PASSWORD`, `XARTELEGRAM_KEY_ALIAS`, `XARTELEGRAM_KEY_PASSWORD`
(در GitHub: `KEYSTORE_B64`, `STORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`).
اعلان‌ها (اختیاری): فایل `google-services.json` پروژه Firebase خودتان را در `TMessagesProj_App/` بگذارید (در GitHub: `GOOGLE_SERVICES_B64`).

**وضعیت: هنوز کامپایل و آزمایش نشده است.** اگر ساخت خطا داد، متن خطا را بفرستید.

## xArt Sh reconstruction (this branch)

This branch starts the mandatory reconstruction of xArTel (a renamed Telegram
client) into **xArt Sh 1.05** (version code 105 in the `afat` flavor, package
`com.xart.sh.manager`): a real Shad messenger client that keeps the Telegram
Android UI but uses Shad accounts, servers and protocol. See
`SHAD_MIGRATION_FA.md` (Persian migration map and honest phase status) and
`SHAD_API_MATRIX.md` (method-by-method Shad capability matrix with the real
wire protocol: DC discovery at `shgetdcmess.iranlms.ir`, v6 encrypted
envelope, RSA-signed requests).

Done in this branch: Hyper Island fully removed; fabricated verification /
team badges and Telegram auto-join removed; Stories forced off in the chat
list; product identity updated; a real Shad backend package
(`org.telegram.messenger.shad`: protocol crypto, API client, dynamic
multi-account registry with no fixed cap, account-scoped database, unified
inbox controller, sync engine, phone normalizer, quick replies, capability
registry) plus a real Shad login screen (`ShadLoginActivity`, reachable from
Settings → Shad accounts).

Not yet done (do not mistake the Shad engine for a finished product): the
Telegram UI activities still read the Telegram/MTProto model layer — the
bridge that feeds DialogsActivity/ChatActivity from the Shad database,
physical deletion of the Stories/Proxy/Premium UI classes, background
push, and any live test with real Shad accounts are still pending, as
documented phase-by-phase in `SHAD_MIGRATION_FA.md`. No APK has been built
in this environment (no JDK/Android SDK/device); build with `./build.sh`
on a Linux machine (Telegram API credentials are no longer required to
build).

## Sources and licenses
| Source | Revision | Use |
|---|---|---|
| github.com/DrKLO/Telegram | 4a0740dc2a41e53bbb563eee9dafdcf3999bb8d7 (13.4.6) | Application foundation. GPL v2 or later, see LICENSE |
| github.com/TelegramMessenger/Telegram-iOS | 4334a025cfdfcbf10ed5d98d5f07914797e7c19f (13.5) | Design reference: tab order and color values. No files copied |

Submodules (FFmpeg, BoringSSL, WebRTC, tgcalls, TDLib and others) are pinned in `deps.lock` (from upstream `.gitmodules`) but are not included in this archive;
and keep their own licenses. GPL requires you to publish your source when you distribute the APK.

## Inventory
**Reused unchanged from official Android:** MTProto networking, login and 2FA, sync, chats, groups, channels,
stories, calls, media, storage, notifications, deep links, permissions, and the glass bottom tab bar.

**Changed:** name, package, account type, launcher icon (new, original), API credential loading, signing,
min SDK 23, target SDK 36, armeabi-v7a / arm64-v8a / x86 / x86_64, support dialog, unofficial notice in Settings. Telegram's Maps, Google sign-in
and SafetyNet keys removed; passkeys, phone-number check, update check and in-app billing turned off.

**iOS look (values from the iOS source):**
- Three tabs: Contacts, Chats, Settings. The Profile tab is gone; "My Profile" and "Recent Calls" are rows in Settings.
  The "Calls tab" preference no longer has an effect.
- Default light theme: iOS classic colors (green outgoing bubbles, `#0088ff` accent, gray section headers,
  `#efeff4` settings background, green switches, classic wallpaper gradient).
- Default dark theme: "Night", recolored to iOS dark (black background).
- Message bubble corner radius 16.

**New:** `SupportContact.java`, icon drawables, build workflow, `build.sh`, `fetch_deps.sh`, `verify_source.sh`, `setup_firebase.sh`.

**Not done yet (iOS design):** large titles and navigation bars, chat list cell layout, composer, attachment menu,
context menus and action sheets, profile layout, icon set, fonts (Apple's SF font cannot be redistributed),
transitions. Colors have not been checked on a screen; expect some to need adjustment.

## Test report
| Check | Result |
|---|---|
| Patch applied to the pinned official commit; this tree is the result | Passed |
| Java syntax of changed files (parse only, no type check) | Passed |
| XML well-formedness, Gradle script syntax | Passed |
| Support link: official app, web version, browser fallback (stub Android classes) | Passed |
| Compile, APK, install, launch, login, messaging, notifications | **Not run** |

## Blockers and owner actions
- The build environment used to make this patch could not reach Google's SDK and Maven servers.
- Your own API credentials are required; the build stops without them.
- Push notifications: create a Firebase project for `com.xartelegram.app`, add its `google-services.json` to
  `TMessagesProj_App/`, and register the FCM credentials for your app at my.telegram.org. Without it expect no
  reliable background push.
- Maps need your own Google Maps API key.
- Before distributing: replace Telegram's paper-plane art still used in the intro, splash and notification icons,
  and review remaining "Telegram" wording. Telegram's terms ask third-party apps not to use its logo.
- `minSdk=23`, `compileSdk=36`, and `targetSdk=36` are configured; this still requires a successful native build and device compatibility test.
