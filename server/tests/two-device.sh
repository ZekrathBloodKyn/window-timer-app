#!/bin/sh
# Runs the shared timer between two devices (app/src/androidTest/.../TwoDeviceTest.kt): an
# emulator, signed in as an admin, and a real phone over USB, signed in as a member, against a
# throwaway PocketBase of the pinned version running inside the emulator (see two_device.py).
#
# Build the APKs first:  ./gradlew :app:assembleDebug :app:assembleDebugAndroidTest
# Then, with an emulator running and the phone plugged in:
#   server/tests/two-device.sh <phone serial, from `adb devices`>
# It installs the debug app on the phone, so it refuses a phone that already has the app
# (its data would be lost), and removes the app from the phone afterwards.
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

exec python3 -I "$HERE/two_device.py" "$CACHE/pocketbase" "$SERVER" "$(dirname "$SERVER")" "$@"
