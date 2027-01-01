#!/usr/bin/env bash
# Runs inside the build container: same steps as the CI workflow.
set -euo pipefail

# First run: put the command-line tools into the (volume-backed) SDK dir and
# accept licenses so Gradle can download platforms and build-tools itself.
if [ ! -x "$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager" ]; then
  mkdir -p "$ANDROID_HOME/cmdline-tools"
  cp -r /opt/cmdline-tools/cmdline-tools "$ANDROID_HOME/cmdline-tools/latest"
fi
yes | sdkmanager --licenses >/dev/null 2>&1 || true

# node_modules is a Linux-only volume over the host's macOS copy.
if [ ! -f node_modules/.package-lock.json ] || ! cmp -s package-lock.json node_modules/.lock-snapshot; then
  npm ci --no-audit --no-fund
  cp package-lock.json node_modules/.lock-snapshot
fi

if [ -f /keystore/debug.keystore ]; then
  mkdir -p /root/.android
  cp /keystore/debug.keystore /root/.android/debug.keystore
fi

npm run build
npx capacitor sync android

cd android
./gradlew assembleDebug --no-daemon \
  -PversionName="${VERSION_NAME:-dev}" \
  -PversionCode="${VERSION_CODE:-1}"
