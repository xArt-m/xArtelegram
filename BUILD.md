# xA Sh — build

Package `com.xart.sh.manager`, version `1.05` (code `105`) — see `gradle.properties`
(`APP_PACKAGE`, `APP_VERSION_NAME`, `APP_VERSION_CODE`).

## GitHub Actions (recommended)

Push to this branch, then run **Actions → Build xA Sh APK** (`.github/workflows/build.yml`).
Required secrets: `TELEGRAM_API_ID`, `TELEGRAM_API_HASH` (build-config values inherited
from the Telegram-derived build; they are NOT used to connect to Telegram servers).
Optional: `GOOGLE_SERVICES_B64`, `KEYSTORE_B64`, `STORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`.

Outputs: `xart-sh-apk` artifact (debug APK always; signed release APK when keystore
secret is present). The workflow verifies package id / version / label with `aapt2`.

## Local

Requires Android SDK 36 + NDK 27.2 + CMake 3.22.1, then:

```bash
bash ./fetch_deps.sh
./gradlew :TMessagesProj_App:assembleAfatDebug
```

## Identity files

- App name: `AppName` in `TMessagesProj/src/main/res/values/strings.xml` = "xA Sh"
- Launcher icon: `xart_sh_logo.png` (black background, white "s") applied to mipmaps;
  adaptive foreground `drawable/xar_icon_foreground.png` on black `xar_icon_background.xml`.
