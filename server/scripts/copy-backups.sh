#!/bin/sh
# Copies PocketBase's nightly backups to another disk, and removes copies older than
# KEEP_DAYS there. Run from cron after the 03:00 backup, for example:
#   30 3 * * *  /path/to/server/scripts/copy-backups.sh /mnt/other-disk/window-timer-backups
set -eu
DEST=${1:?usage: copy-backups.sh /path/on/another/disk}
KEEP_DAYS=${KEEP_DAYS:-60}
cd "$(dirname "$0")/.."

mkdir -p "$DEST"
docker compose cp pocketbase:/pb/pb_data/backups/. "$DEST/"
find "$DEST" -maxdepth 1 -name '*.zip' -mtime +"$KEEP_DAYS" -delete

# Fail loudly (cron mails the output) if there is no backup from the last two days.
if [ -z "$(find "$DEST" -maxdepth 1 -name '*.zip' -mtime -2)" ]; then
  echo "No Window Timer backup newer than two days in $DEST" >&2
  exit 1
fi
