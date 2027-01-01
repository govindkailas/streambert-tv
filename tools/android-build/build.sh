#!/usr/bin/env bash
# Build the debug APK in an Apple container (https://github.com/apple/container).
#   tools/android-build/build.sh            # APK -> android/app/build/outputs/apk/debug/app-debug.apk
#   REBUILD_IMAGE=1 tools/android-build/build.sh
# Env: VERSION_NAME (default "<package.json version>-dev"), VERSION_CODE (default 1).
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
IMAGE=streambert-tv-android-build

if [ -n "${REBUILD_IMAGE:-}" ] || ! container image inspect "$IMAGE" >/dev/null 2>&1; then
  container build --arch amd64 -t "$IMAGE" -f "$ROOT/tools/android-build/Containerfile" "$ROOT/tools/android-build"
fi

for v in streambert-android-sdk streambert-gradle streambert-node-modules; do
  container volume inspect "$v" >/dev/null 2>&1 || container volume create "$v" >/dev/null
done

# One fixed debug key, so every build installs over the last one without
# wiping app data. CI uses the same key (ANDROID_DEBUG_KEYSTORE secret).
KEYSTORE="${STREAMBERT_KEYSTORE:-$HOME/.config/streambert-tv/debug.keystore}"
keystore_mount=()
if [ -f "$KEYSTORE" ]; then
  keystore_mount=(-v "$(dirname "$KEYSTORE")":/keystore)
else
  echo "warning: $KEYSTORE not found; using a throwaway debug key" >&2
fi

version_name="${VERSION_NAME:-$(node -p "require('$ROOT/package.json').version")-dev}"

# Entrypoint from the repo, not the copy baked into the image, so script
# changes apply without REBUILD_IMAGE.
container run --rm --arch amd64 --entrypoint /work/tools/android-build/entrypoint.sh -c "${CPUS:-4}" -m "${MEMORY:-6g}" \
  -e VERSION_NAME="$version_name" -e VERSION_CODE="${VERSION_CODE:-1}" \
  -v "$ROOT":/work \
  -v streambert-node-modules:/work/node_modules \
  -v streambert-android-sdk:/opt/android-sdk \
  -v streambert-gradle:/root/.gradle \
  "${keystore_mount[@]}" \
  "$IMAGE"

echo "APK: $ROOT/android/app/build/outputs/apk/debug/app-debug.apk"
