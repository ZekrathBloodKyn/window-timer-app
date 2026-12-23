#!/usr/bin/env bash
# The dev server on this computer: the same image as production, in Docker, under its own
# Compose project (window-timer-dev) so its data never mixes with a real server's.
#
#   scripts/dev.sh up            build and start it, here only (http://127.0.0.1:8090)
#   scripts/dev.sh up tunnel     the same, plus the dev Cloudflare Tunnel (TUNNEL_TOKEN in .env.dev)
#   scripts/dev.sh down          stop it; the data is kept
#   scripts/dev.sh reset         stop it and delete its data and dev accounts
#   scripts/dev.sh logs          follow the server's log
#   scripts/dev.sh accounts      show the dev accounts
#   scripts/dev.sh reverse [serial...]   let emulators, and the phones named, reach it (adb reverse)
#
# The first `up` writes .env.dev and makes a superuser, an admin and a member with random
# passwords, kept in .dev/accounts.env (only you can read it). Neither file is committed.
# In a debug build, phones use http://127.0.0.1:8090 after `reverse`, or the tunnel's
# https:// hostname.
set -euo pipefail
SERVER=$(cd "$(dirname "$0")/.." && pwd)
cd "$SERVER"
ENV_FILE="$SERVER/.env.dev"
DEV="$SERVER/.dev"
ACCOUNTS="$DEV/accounts.env"
PORT=8090
URL="http://127.0.0.1:$PORT"

compose() { docker compose --project-name window-timer-dev --env-file "$ENV_FILE" "$@"; }

need_docker() {
  command -v docker >/dev/null || { echo "Docker isn't installed (see server/README.md, \"Dev server\")." >&2; exit 1; }
  docker info >/dev/null 2>&1 || { echo "Docker isn't running, or you can't use it: try sudo systemctl start docker." >&2; exit 1; }
}

write_env() {
  [ -f "$ENV_FILE" ] && return
  umask 077
  cat > "$ENV_FILE" <<'EOF'
# The dev server's settings (scripts/dev.sh). Never committed.

# Here only. Phones reach it with `scripts/dev.sh reverse`, or through the dev tunnel.
PB_LISTEN=127.0.0.1:8090

# The dev tunnel's token, for `scripts/dev.sh up tunnel`: a tunnel of its own, not the
# production one (server/README.md, "Dev server").
TUNNEL_TOKEN=

# The dashboard from this computer only. Docker's own range is allowed here because only
# this computer can reach the published port; through the tunnel PocketBase sees each
# caller's real address instead, which this doesn't allow.
PB_SUPERUSER_IPS=127.0.0.1/32,172.16.0.0/12

PB_TRUSTED_PROXY_HEADERS=X-Forwarded-For
PB_TRUSTED_PROXY_LEFTMOST=false
TZ=UTC
EOF
  echo "Wrote .env.dev"
}

wait_healthy() {
  for _ in $(seq 1 60); do
    curl -fsS "$URL/api/health" >/dev/null 2>&1 && return
    sleep 1
  done
  echo "The dev server didn't answer on $URL. Its log:" >&2
  compose logs --tail 40 pocketbase >&2
  exit 1
}

make_accounts() {
  if [ ! -f "$ACCOUNTS" ]; then
    mkdir -p "$DEV"; chmod 700 "$DEV"
    umask 077
    # Easy to type on a phone: four groups of five lowercase letters and digits, starting
    # with a letter (about 100 bits).
    pw() { python3 -c 'import secrets, string as s; a = s.ascii_lowercase + s.digits
g = [secrets.choice(s.ascii_lowercase) + "".join(secrets.choice(a) for _ in range(4))]
g += ["".join(secrets.choice(a) for _ in range(5)) for _ in range(3)]
print("-".join(g))'; }
    cat > "$ACCOUNTS" <<EOF
SUPERUSER_EMAIL=root@dev.local
SUPERUSER_PASSWORD=$(pw)
ADMIN_EMAIL=admin@dev.local
ADMIN_PASSWORD=$(pw)
MEMBER_EMAIL=member@dev.local
MEMBER_PASSWORD=$(pw)
EOF
  fi
  # shellcheck disable=SC1090
  . "$ACCOUNTS"
  compose exec -T pocketbase /pb/pocketbase superuser upsert --dir /pb/pb_data -- "$SUPERUSER_EMAIL" "$SUPERUSER_PASSWORD" >/dev/null
  URL="$URL" python3 -I - "$ACCOUNTS" <<'EOF'
import json, os, sys, urllib.error, urllib.parse, urllib.request
acc = dict(l.strip().split("=", 1) for l in open(sys.argv[1]) if "=" in l)
url = os.environ["URL"]
def call(method, path, body=None, token=None):
    req = urllib.request.Request(url + path, data=json.dumps(body).encode() if body is not None else None, method=method)
    req.add_header("Content-Type", "application/json")
    if token:
        req.add_header("Authorization", token)
    try:
        with urllib.request.urlopen(req, timeout=10) as r:
            return r.status, json.loads(r.read() or b"null")
    except urllib.error.HTTPError as e:
        return e.code, e.read().decode(errors="replace")
code, body = call("POST", "/api/collections/_superusers/auth-with-password",
                  {"identity": acc["SUPERUSER_EMAIL"], "password": acc["SUPERUSER_PASSWORD"]})
if code != 200:
    sys.exit(f"Superuser sign-in refused: {code} {body}")
root = body["token"]
for role in ("admin", "member"):
    email, password = acc[f"{role.upper()}_EMAIL"], acc[f"{role.upper()}_PASSWORD"]
    q = urllib.parse.quote(f'email = "{email}"')
    code, found = call("GET", f"/api/collections/users/records?filter={q}", token=root)
    if code == 200 and found["items"]:
        continue
    code, body = call("POST", "/api/collections/users/records",
                      {"email": email, "password": password, "passwordConfirm": password, "role": role}, root)
    if code != 200:
        sys.exit(f"Couldn't make {email}: {code} {body}")
    print(f"Made {email} ({role})")
EOF
}

# Emulators, and the phones named (serials from `adb devices`): never a phone that wasn't
# asked for, such as your own on wireless debugging.
reverse() {
  command -v adb >/dev/null || return 0
  local any=0
  for serial in $(adb devices | awk 'NR > 1 && $2 == "device" && $1 ~ /^emulator-/ { print $1 }') "$@"; do
    adb -s "$serial" reverse "tcp:$PORT" "tcp:$PORT" >/dev/null && echo "$serial reaches it as $URL" && any=1
  done
  [ "$any" = 1 ] || echo "No emulators running; phones reach it with: scripts/dev.sh reverse <serial>"
}

case "${1:-}" in
  up)
    need_docker
    write_env
    if [ "${2:-}" = tunnel ]; then
      grep -q '^TUNNEL_TOKEN=.\+' "$ENV_FILE" || { echo "Put the dev tunnel's token in .env.dev first (TUNNEL_TOKEN=)." >&2; exit 1; }
      compose --profile tunnel up -d --build
    else
      compose up -d --build pocketbase
      compose stop tunnel >/dev/null 2>&1 || true
    fi
    wait_healthy
    make_accounts
    echo "Dev server: $URL (dashboard $URL/_/; accounts: scripts/dev.sh accounts)"
    reverse
    ;;
  down) need_docker; compose --profile tunnel down ;;
  reset)
    need_docker
    read -r -p "Delete the dev server's data and dev accounts? [y/N] " yes
    [ "$yes" = y ] || exit 1
    compose --profile tunnel down --volumes
    rm -f "$ACCOUNTS"
    echo "Deleted. scripts/dev.sh up starts afresh."
    ;;
  logs) need_docker; compose --profile tunnel logs -f ;;
  accounts) cat "$ACCOUNTS" ;;
  reverse) shift; reverse "$@" ;;
  *) sed -n '2,17p' "$0" | sed 's/^# \{0,1\}//'; exit 1 ;;
esac
