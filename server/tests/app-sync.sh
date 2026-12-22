#!/bin/sh
# Runs the app's sync test (app/src/androidTest/.../SyncServerTest.kt) on an emulator against
# a throwaway PocketBase of the pinned version, with the app's migrations and hooks and two
# accounts (an admin and a member). The server runs inside the emulator (see app_sync.py),
# so the emulator's architecture must match this computer's (x86_64 or arm64).
#
# Build the APKs first:  ./gradlew :app:assembleDebug :app:assembleDebugAndroidTest
# Then, with an emulator running:  server/tests/app-sync.sh
# Only emulators: it installs the debug app, which would replace the app on a real phone.
set -eu
HERE=$(cd "$(dirname "$0")" && pwd)
SERVER=$(dirname "$HERE")
DOCKERFILE="$SERVER/pocketbase/Dockerfile"

arg() { sed -n "s/^ARG $1=//p" "$DOCKERFILE"; }
VERSION=$(arg PB_VERSION)
case "$(uname -m)" in
  x86_64) ARCH=amd64; SUM=$(arg PB_SHA256_AMD64) ;;
  aarch64|arm64) ARCH=arm64; SUM=$(arg PB_SHA256_ARM64) ;;
  *) echo "Unsupported machine: $(uname -m)" >&2; exit 1 ;;
esac
CACHE="$SERVER/.cache/pocketbase-$VERSION-$ARCH"
if [ ! -x "$CACHE/pocketbase" ]; then
  mkdir -p "$CACHE"
  ZIP="$CACHE/pb.zip"
  curl -sSL -o "$ZIP" "https://github.com/pocketbase/pocketbase/releases/download/v$VERSION/pocketbase_${VERSION}_linux_$ARCH.zip"
  echo "$SUM  $ZIP" | sha256sum -c - >/dev/null || { echo "Checksum mismatch for PocketBase $VERSION" >&2; rm -f "$ZIP"; exit 1; }
  unzip -oq "$ZIP" pocketbase -d "$CACHE"
  rm "$ZIP"
fi

exec python3 -I "$HERE/app_sync.py" "$CACHE/pocketbase" "$SERVER" "$(dirname "$SERVER")"
