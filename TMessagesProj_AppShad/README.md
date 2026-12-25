# xArt Sh Android app

This is a standalone Shad-only Android app module. It compiles the Shad client sources and the shared text helper from `TMessagesProj`, but it does **not** package the Telegram app library, Telegram native stack, or Telegram manifest components. The Shad API adapter is based on public, community reverse-engineered references; see [`../SHAD_API_STATUS_FA.md`](../SHAD_API_STATUS_FA.md) and [`../THIRD_PARTY_NOTICES.md`](../THIRD_PARTY_NOTICES.md).

## Build a debug APK

Requirements: JDK 21, Android SDK platform 36, and Android build-tools 36.0.0. From this directory:

```bash
../gradlew --no-daemon --max-workers=2 --console=plain testDebugUnitTest assembleDebug
```

No Telegram API ID/hash, Firebase configuration, signing keystore, or native dependency download is needed. The installable debug APK is written to:

```text
build/outputs/apk/debug/xArtSh-debug.apk
```

It is debug-signed for development/testing, not a Play Store release. The **Build xArt Sh APK** GitHub Actions workflow runs the Shad unit tests and creates a draft GitHub Release containing this APK.
