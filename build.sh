#!/usr/bin/env bash
# One-command Android build for Ubuntu/Debian x86_64.
# Requires JDK 17+, git, curl, unzip, Python 3, and ~40 GB free disk.
# Credentials are read from environment, local.properties, or hidden prompts.
set -euo pipefail
cd "$(dirname "$0")"

for tool in java git curl unzip python3; do
  command -v "$tool" >/dev/null 2>&1 || { echo "Missing required tool: $tool" >&2; exit 1; }
done

read_local_property() {
  local key="$1"
  [ -f local.properties ] || return 0
  awk -F= -v key="$key" '$1 == key { sub(/^[^=]*=/, ""); print; exit }' local.properties
}

TELEGRAM_API_ID="${TELEGRAM_API_ID:-$(read_local_property TELEGRAM_API_ID)}"
TELEGRAM_API_HASH="${TELEGRAM_API_HASH:-$(read_local_property TELEGRAM_API_HASH)}"

if [ -z "$TELEGRAM_API_ID" ]; then
  read -r -p "Telegram API ID: " TELEGRAM_API_ID
fi
if [ -z "$TELEGRAM_API_HASH" ]; then
  read -r -s -p "Telegram API Hash: " TELEGRAM_API_HASH
  printf '\n'
fi

[[ "$TELEGRAM_API_ID" =~ ^[1-9][0-9]*$ ]] || { echo "TELEGRAM_API_ID must be a positive numeric ID." >&2; exit 1; }
[[ "$TELEGRAM_API_HASH" =~ ^[[:xdigit:]]{32}$ ]] || { echo "TELEGRAM_API_HASH must be a 32-character hexadecimal value (without quotes)." >&2; exit 1; }
export TELEGRAM_API_ID TELEGRAM_API_HASH

export ANDROID_HOME="${ANDROID_HOME:-$HOME/android-sdk}"
sdk="$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager"
if [ ! -x "$sdk" ]; then
  tmp="$(mktemp -d)"
  trap 'rm -rf "$tmp"' EXIT
  curl -fL --retry 3 --retry-delay 2 -o "$tmp/tools.zip" \
    https://dl.google.com/android/repository/commandlinetools-linux-15859902_latest.zip
  unzip -q "$tmp/tools.zip" -d "$tmp"
  mkdir -p "$ANDROID_HOME/cmdline-tools"
  mv "$tmp/cmdline-tools" "$ANDROID_HOME/cmdline-tools/latest"
  trap - EXIT
  rm -rf "$tmp"
fi

echo "Android SDK licenses must be reviewed and accepted by the user."
"$sdk" --licenses
"$sdk" \
  "platform-tools" \
  "platforms;android-36" \
  "build-tools;36.0.0" \
  "ndk;27.2.12479018" \
  "cmake;3.22.1"

touch local.properties
grep -q '^sdk.dir=' local.properties || printf '\nsdk.dir=%s\n' "$ANDROID_HOME" >> local.properties

./fetch_deps.sh
./gradlew --no-daemon --stacktrace :TMessagesProj_App:assembleAfatDebug

echo "APK output:"
find "$PWD/TMessagesProj_App/build/outputs/apk" -type f -name '*.apk' -print
if [ ! -f TMessagesProj_App/google-services.json ]; then
  echo "WARNING: Firebase config missing; push notifications are not configured. See FIREBASE_SETUP_FA.md." >&2
fi
