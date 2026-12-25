## Telegram messenger for Android

[Telegram](https://telegram.org) is a messaging app with a focus on speed and security. It’s superfast, simple and free.
This repo contains the official source code for [Telegram App for Android](https://play.google.com/store/apps/details?id=org.telegram.messenger).

## Creating your Telegram Application

We welcome all developers to use our API and source code to create applications on our platform.
There are several things we require from **all developers** for the moment.

1. [**Obtain your own api_id**](https://core.telegram.org/api/obtaining_api_id) for your application.
2. Please **do not** use the name Telegram for your app — or make sure your users understand that it is unofficial.
3. Kindly **do not** use our standard logo (white paper plane in a blue circle) as your app's logo.
3. Please study our [**security guidelines**](https://core.telegram.org/mtproto/security_guidelines) and take good care of your users' data and privacy.
4. Please remember to publish **your** code too in order to comply with the licences.

### API, Protocol documentation

Telegram API manuals: https://core.telegram.org/api

MTproto protocol manuals: https://core.telegram.org/mtproto

### Compilation Guide

**Note**: In order to support [reproducible builds](https://core.telegram.org/reproducible-builds), this repo contains dummy release.keystore,  google-services.json and filled variables inside BuildVars.java. Before publishing your own APKs please make sure to replace all these files with your own.

You will require Android Studio 2025.1.4, Android NDK 27.2.12479018 and Android SDK 36.

1. Clone the Telegram source code with its submodules:
   ```bash
   git clone --recursive --shallow-submodules https://github.com/DrKLO/Telegram.git Telegram
   ```
   In case you forgot the `--recursive` flag, change to the `Telegram` directory and run:
   ```bash
   git submodule init && git submodule update --init --recursive --depth=1
   ```
2. Copy your release.keystore into TMessagesProj/config
3. Fill out RELEASE_KEY_PASSWORD, RELEASE_KEY_ALIAS, RELEASE_STORE_PASSWORD in gradle.properties to access your  release.keystore
4.  Go to https://console.firebase.google.com/, create two android apps with application IDs org.telegram.messenger and org.telegram.messenger.beta, turn on firebase messaging and download google-services.json, which should be copied to the same folder as TMessagesProj.
5. Open the project in the Studio (note that it should be opened, NOT imported).
6. Fill out values in TMessagesProj/src/main/java/org/telegram/messenger/BuildVars.java – there’s a link for each of the variables showing where and which data to obtain.
7. You are ready to compile Telegram.

### Localization

We moved all translations to https://translations.telegram.org/en/android/. Please use it.


## xArtelegram build profile (prepared; build not yet verified)

This fork targets a broad Android device range: `minSdk 23`, `compileSdk 36`, and `targetSdk 36`. The four standard ABIs are enabled: `armeabi-v7a`, `arm64-v8a`, `x86`, and `x86_64`. Native dependencies are pinned in `deps.lock`; run `./fetch_deps.sh` before building.

For the one-command build, use `./build.sh` on a network-enabled Ubuntu/Debian x86_64 machine with JDK 21, Git, curl, unzip, Python 3, and sufficient disk space. The script installs Android SDK 36, NDK 27.2.12479018, and CMake 3.22.1, fetches the pinned native dependencies, and builds the AFat debug APK.

Telegram API credentials must be supplied locally using environment variables or `local.properties` (`TELEGRAM_API_ID` and `TELEGRAM_API_HASH`). Never commit `local.properties`. Firebase push notifications require a Firebase project configured for `com.xartelegram.app`; see `FIREBASE_SETUP_FA.md`. A release APK also requires the owner's own signing keystore and passwords.

## xArt Sh standalone app

The standalone Shad-only Android app lives in `TMessagesProj_AppShad/`. It uses application ID `com.xart.sh.manager` and version `1.05` (code `105`), and compiles only the Shad adapter and shared text helper—not Telegram's native stack or Telegram app components. With JDK 21 and Android SDK/build-tools 36 installed, build it without Telegram credentials or NDK downloads:

```bash
cd TMessagesProj_AppShad
../gradlew --no-daemon --max-workers=2 --console=plain testDebugUnitTest assembleDebug
```

The debug-signed APK is `TMessagesProj_AppShad/build/outputs/apk/debug/xArtSh-debug.apk`. It is for development/testing, not a Play Store release. The **Build xArt Sh APK** GitHub Actions workflow runs the Shad unit tests and creates a draft GitHub Release with this APK. Shad API behavior comes from public community reverse-engineered references and has not been live-verified; see `SHAD_API_STATUS_FA.md` and `THIRD_PARTY_NOTICES.md`.
