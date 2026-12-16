#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
fail=0
check() { if "$@"; then :; else fail=1; fi; }

printf '%s\n' '=== xArtelegram source verification ==='
[ -f settings.gradle ] && echo 'PASS: settings.gradle present' || { echo 'FAIL: settings.gradle missing'; fail=1; }
[ -f TMessagesProj_App/build.gradle ] && echo 'PASS: app Gradle file present' || { echo 'FAIL: app Gradle file missing'; fail=1; }
grep -q "applicationId = APP_PACKAGE" TMessagesProj_App/build.gradle && grep -q '^APP_PACKAGE=com.xartelegram.app$' gradle.properties && echo 'PASS: package ID is com.xartelegram.app' || { echo 'FAIL: package ID mismatch'; fail=1; }
grep -q 'compileSdk 36' TMessagesProj_App/build.gradle && grep -q 'targetSdk 36' TMessagesProj_App/build.gradle && grep -q 'minSdk 23' TMessagesProj_App/build.gradle && echo 'PASS: app SDK levels (min 23 / compile+target 36)' || { echo 'FAIL: app SDK levels are not min 23 / compile+target 36'; fail=1; }
grep -q 'abiFilters "armeabi-v7a", "arm64-v8a", "x86", "x86_64"' TMessagesProj_App/build.gradle && grep -q 'abiFilters "armeabi-v7a", "arm64-v8a", "x86", "x86_64"' TMessagesProj/build.gradle && echo 'PASS: four Android ABIs enabled' || { echo 'FAIL: expected four Android ABIs'; fail=1; }

count=0
missing=0
while read -r path sha url; do
  [ -n "${path:-}" ] || continue
  count=$((count + 1))
  if [ -d "$path/.git" ] && [ "$(git -C "$path" rev-parse -q --verify HEAD 2>/dev/null || true)" = "$sha" ]; then
    echo "PASS: $path @ $sha"
  else
    echo "MISSING/PIN MISMATCH: $path @ $sha"
    missing=$((missing + 1))
  fi
done < deps.lock
printf 'Dependencies pinned: %s; missing or mismatched: %s\n' "$count" "$missing"
[ "$missing" -eq 0 ] || fail=1

if [ -n "${ANDROID_HOME:-}" ] && [ -x "$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager" ]; then
  echo "Android SDK manager found: $ANDROID_HOME"
else
  echo 'Android SDK manager not found in ANDROID_HOME (environment-dependent check).'
fi

[ "$fail" -eq 0 ] || exit 1
echo 'PASS: static source checks complete.'
