# Window Timer server

The server crew phones sync through: [PocketBase](https://pocketbase.io) 0.40.6 in Docker,
behind a front end that gives it HTTPS. Any reverse proxy that sets `X-Forwarded-For` works;
three are written up here: a Cloudflare Tunnel, Nginx Proxy Manager, and
[Caddy](https://caddyserver.com) 2.11.9 (included). How the app uses it is in
`../docs/developer-guide.md`, and why it's built this way in `../docs/sync-decisions.md`.

| Path | What it is |
|---|---|
| `docker-compose.yml` | PocketBase, plus the optional `tunnel` and `caddy` front ends. Settings come from `.env` |
| `docker-compose.proxy-network.yml` | Joins PocketBase to the network of a proxy in its own container (Nginx Proxy Manager, Traefik) |
| `pocketbase/Dockerfile` | PocketBase, pinned by version and checksum |
| `caddy/Dockerfile`, `caddy/Caddyfile` | The Caddy front end: HTTPS for every route, and the dashboard limited to the LAN and VPNs |
| `pb_migrations/` | Settings, accounts and every collection with its rules. The server is rebuilt from these |
| `pb_hooks/` | `/api/time`, the latest-edit check, pace and link permissions, the shared timer's rules |
| `scripts/copy-backups.sh` | Copies the nightly backups to another disk |
| `tests/run.sh` | Checks every rule and hook against a throwaway server |

## What the server enforces

- **Accounts:** no public sign-up; only an admin (or the superuser) makes accounts, and
  nobody can make themselves an admin.
- **Paces:** members change only their own; an admin can change anyone's. Window type
  paces (the expected paces) are admin-only. Linking a person to an account is admin-only.
- **The latest edit wins:** each change carries `editedAt` (when it was made on the phone,
  in server time). An older edit than the one saved is refused with 409, and the answer
  says which `editedAt` is saved. Edits dated more than 5 minutes in the future are refused.
- **Nothing is deleted:** deletes are the `deleted` flag. Names (jobs, people, window
  types, crews) are unique, ignoring case, among records that aren't deleted.
- **Batches:** a run and its crew save together in one `/api/batch` request. If any record
  in a batch is refused, nothing in it is saved.
- **The shared timer:** one running or paused session per job (a second start on the same job gets 409
  with the running session's id, unless that one started over a day ago and was left
  behind, which is cancelled instead); every change sends the `version` it was based on (an old
  one gets 409 with the current version); only the starter or an admin can cancel; an ended
  session can't change.

## Setting up

You need Docker with Compose on the server, and a domain. Then choose how phones reach it.

### 1. Choose front ends

Each front end gives PocketBase HTTPS on one or more hostnames. Use one, or several
together; in the app, each phone lists every hostname it may use and tries the one that
worked last first.

| Front end | Good for | Open ports | Dashboard kept off the internet by |
|---|---|---|---|
| **Cloudflare Tunnel** (`tunnel` profile) | Phones away from home, with nothing opened on the router | None | A Cloudflare WAF rule (below) |
| **Nginx Proxy Manager**, or another proxy you already run | Home: the LAN, Tailscale, WireGuard | Whatever the proxy already uses | An access list on the proxy |
| **Caddy** (`caddy` profile) | A server with no proxy yet; one tool for every route | 443, only for the public route | `caddy/Caddyfile` (built in) |

A common home setup: the tunnel for phones away from home, and Nginx Proxy Manager at home.

Whatever you choose, the rules are the same:

- **Never let phones reach port 8090 directly.** PocketBase takes the caller's address from
  `X-Forwarded-For`, which only a proxy should set.
- **Keep the dashboard off the internet.** Block `/_/` and `/api/collections/_superusers/`
  on every public hostname. PocketBase also refuses superuser sign-in from outside
  `PB_SUPERUSER_IPS`, as a second check.
- **Check the address PocketBase sees** once it's running: sign in from a phone, then open
  the dashboard's **Logs**. Each front end's requests should show the phone's own address
  (its public address over mobile data, its LAN or tailnet address at home), never a Docker
  address (172.16-31.x.x) or 127.0.0.1. If they don't, see `PB_TRUSTED_PROXY_HEADERS` in
  `.env.example` before going further.

### 2. Configure

```sh
cp .env.example .env
```

Set `COMPOSE_PROFILES` to the front ends Compose should run (`tunnel`, `caddy`, both, or
empty), then fill in their sections, and `PB_SUPERUSER_IPS`.

### 3. Set up each front end

#### Cloudflare Tunnel

1. In Cloudflare's dashboard: **Zero Trust → Networks → Tunnels → Create a tunnel**
   (cloudflared). Copy its token into `TUNNEL_TOKEN`, and add `tunnel` to `COMPOSE_PROFILES`.
2. Add a public hostname to the tunnel, such as `timer.example.com`, with service
   `http://pocketbase:8090`.
3. Block the dashboard on that hostname: **Security → WAF → Custom rules → Create rule**,
   action **Block**, expression:

   ```
   (http.host eq "timer.example.com" and (starts_with(http.request.uri.path, "/_/") or starts_with(http.request.uri.path, "/api/collections/_superusers/")))
   ```

Already run `cloudflared` for other sites? Add the hostname to that tunnel instead, pointing
at an address it can reach PocketBase on (the proxy network below, or `PB_LISTEN`), and leave
`tunnel` out of `COMPOSE_PROFILES`.

Cloudflare closes a connection that's quiet for about 125 seconds (measured 2026-12-23), and
the live timer's connection is quiet between changes. The app notices at once, reconnects
5 seconds later and reads the latest copy, so nothing is missed: after 200 quiet seconds
through the tunnel, a pause reached the other phone 0.3 s after it was made.

#### Nginx Proxy Manager (or another proxy you run)

1. Let the proxy reach PocketBase. If it runs in Docker (the usual way), uncomment
   `COMPOSE_FILE` and `PROXY_NETWORK` in `.env`, with the proxy's network from
   `docker network ls`; it then reaches PocketBase as `http://window-timer-pocketbase:8090`.
   A proxy installed on the host itself uses `PB_LISTEN` (`127.0.0.1:8090`) instead.
2. Add a proxy host: your hostname (such as `timer-ts.example.com`), scheme `http`, forward
   to `window-timer-pocketbase` port `8090`. On the **SSL** tab request a Let's Encrypt
   certificate (with the DNS challenge, the server needn't be reachable from the internet),
   and turn on **Force SSL** and **HSTS**.
3. Keep the dashboard to your own networks. Make an access list (**Access Lists → Add**)
   that allows your LAN, `100.64.0.0/10` (Tailscale) and your WireGuard subnet, and denies
   everything else. Then either apply it to the whole proxy host if the hostname is only for
   home and VPN use, or add **Custom locations** `/_/` and `/api/collections/_superusers/`
   with that access list.

Nginx doesn't hold back the live timer's updates: PocketBase marks that connection
`X-Accel-Buffering: no`. Leave **Cache Assets** off for this host.

Other proxies (Traefik, plain Nginx, HAProxy) work the same way: HTTPS in front,
`X-Forwarded-For` set (most do it by default), and the two dashboard paths limited.

#### Caddy

Add `caddy` to `COMPOSE_PROFILES`, then set `TIMER_HOSTS`, `ACME_EMAIL`, `DNS_API_TOKEN` and
`WG_SUBNET`, and keep `PB_LISTEN` at `127.0.0.1:8090`, where Caddy looks for PocketBase.
Caddy listens on ports 80 and 443 of the host, so it can't share them with another proxy. Caddy gets certificates through the DNS challenge, and its config already blocks
the dashboard from outside your networks. It assumes Cloudflare DNS; for another DNS host,
change `DNS_MODULE` in `caddy/Dockerfile` and the `dns` line in `caddy/Caddyfile` (see
[caddy-dns](https://github.com/caddy-dns)).

Caddy serves every hostname in `TIMER_HOSTS`, one per route:

| Route | Hostname (example) | Public DNS record points at |
|---|---|---|
| Public HTTPS | `timer.example.com` | Your public IP (forward TCP 443 on the router) |
| Tailscale | `timer-ts.example.com` | The server's Tailscale address (`tailscale ip -4`) |
| WireGuard | `timer-wg.example.com` | The server's WireGuard address |

### Tailscale and WireGuard hostnames

For any front end: a hostname used over a VPN has a public DNS record pointing at the
server's private VPN address. That's fine, since only phones on that VPN can reach it.

- **Tailscale:** install Tailscale on the server and each crew phone, in one tailnet. If you
  use Tailscale ACLs, allow port 443 to the server.
- **WireGuard:** give the server an address on the WireGuard network, and make sure each
  phone's tunnel routes to it (its `AllowedIPs` covers that address).

Some routers and DNS filters (Pi-hole, OpenWrt's "rebind protection") drop answers that point
at private addresses. If a VPN hostname doesn't resolve at home, allow your domain there.

### 4. Start

```sh
docker compose up -d --build
docker compose ps                         # pocketbase healthy, and each front end running
curl https://timer.example.com/api/health
```

## Accounts

There are two kinds of account:

- **The superuser** owns the server: the dashboard, settings, backups. Make one from the
  server's shell:

  ```sh
  docker compose exec pocketbase /pb/pocketbase superuser upsert you@example.com 'a-long-password' --dir /pb/pb_data
  ```

  The dashboard is at `https://<hostname>/_/`, from the LAN, Tailscale or WireGuard only:
  each front end blocks it on public hostnames (see "Choose front ends"), and PocketBase
  also refuses superuser sign-in from outside `PB_SUPERUSER_IPS`.

- **Crew accounts** are users with a role: `admin` or `member`. In the dashboard, open
  **users → New record**, enter the email and a password, and pick the role.
  The server sends no email: there's no mail set up, so the login alert PocketBase would
  send on a sign-in from a new device is off. To reset a password, edit the user here.

To link a crew account to their person (so they can set their own paces), an admin sets the
person's **user** field in the **people** collection. Each account links to one person.
The person must already be on the server. A phone's own person is shared once it has a real
name; while it's still called "Me" it stays on the phone, so add them by name in the app (or
in **people**) first. At its next sync, their phone makes the linked person its own and moves
their past runs onto it.

In the app, each crew member opens **Settings → Sync**, enters the server addresses (one per
line, such as `https://timer-ts.example.com` and `https://timer.example.com`), their email and
password.

## Backups

PocketBase backs up every night at 03:00 (server time, `TZ` in `.env`) and keeps 14. Those
backups sit on the same disk as the data, so copy them elsewhere with cron:

```sh
crontab -e
# add:
30 3 * * *  /path/to/server/scripts/copy-backups.sh /mnt/other-disk/window-timer-backups
```

The script keeps 60 days of copies (`KEEP_DAYS`) and fails, so cron mails you, if no backup is
newer than two days. To make a backup now: dashboard → **Settings → Backups → New backup**.

### Restoring

**From the dashboard** (the backup is still on the server, or you upload a copy): **Settings
→ Backups**, then **Restore** on the backup. PocketBase restarts with that data.

**By hand** (the dashboard won't start):

```sh
docker compose stop pocketbase
docker run --rm --user 10001:10001 -v window-timer_pb_data:/data -v /mnt/other-disk/window-timer-backups:/b:ro alpine \
  sh -c 'cd /data && rm -f data.db* auxiliary.db* && unzip -o /b/<backup>.zip'
docker compose start pocketbase
```

`--user 10001:10001` is PocketBase's own user in the image: restored as root, the files can't
be written and PocketBase won't start ("attempt to write a readonly database"). The backup
file must be readable by that user (`chmod a+r` it if not).

Test a restore once when you set the server up, on a copy (a second checkout with its own
`.env` and a different project name), so you know the steps work.

Phones keep their own copy of everything, so after a restore they push anything newer than
the backup the next time they sync.

## Changing collections or rules

Only through a new file in `pb_migrations/` (never by editing in the dashboard: automigrate
is off, so dashboard changes wouldn't be recorded and the server couldn't be rebuilt). Add the
change, add checks to `tests/test_server.py`, run the tests, then rebuild:

```sh
docker compose up -d --build pocketbase
```

## Upgrading PocketBase

PocketBase isn't at 1.0 yet and has changed migrations and hooks between versions, so
upgrade on purpose:

1. Read the changelog for every version since 0.40.6.
2. In `pocketbase/Dockerfile`, set `PB_VERSION` and both checksums (from the release's
   `checksums.txt`). Note: 0.40.6 says it's likely the last release published on GitHub, so
   the download address in the Dockerfile and `tests/run.sh` may need changing too.
3. Run `tests/run.sh`. Fix anything that fails.
4. Make a backup, then `docker compose up -d --build pocketbase`.

Caddy upgrades the same way: change `CADDY_VERSION` in `caddy/Dockerfile` and rebuild. The
tunnel: change the `cloudflared` image tag in `docker-compose.yml`.

## Dev server

For development, the same image runs on your own computer, separate from production:

```sh
sudo pacman -S --needed docker docker-compose      # Arch; once
sudo systemctl enable --now docker.service
server/scripts/dev.sh up
```

`dev.sh` runs it under its own Compose project (`window-timer-dev`), so its data never mixes
with a real server's. The first `up` writes `.env.dev` and makes a superuser, an admin and a
member with random passwords, kept in `.dev/accounts.env` (`dev.sh accounts`). Neither file
is committed. `dev.sh down` stops it and keeps the data; `dev.sh reset` deletes it.

Phones and emulators plugged in reach it as `http://127.0.0.1:8090` after `dev.sh reverse`
(`up` does this for emulators; name a phone: `dev.sh reverse <serial>`). Debug builds accept
that address; nothing else over plain HTTP.

### The dev tunnel

To try the real path (HTTPS, Cloudflare, the caller's address, the live connection), give
the dev server a tunnel of its own. Never reuse the production tunnel's token.

1. **Zero Trust → Networks → Tunnels → Create a tunnel** (cloudflared), named for example
   `window-timer-dev`. Copy its token into `TUNNEL_TOKEN` in `.env.dev`.
2. Add a public hostname, for example `timer-dev.example.com`, with service
   `http://pocketbase:8090`.
3. Add the same WAF rule as production for that hostname (above). Without it PocketBase still
   refuses superuser sign-in from outside `PB_SUPERUSER_IPS`, but the rule keeps the
   dashboard from being reached at all.
4. `server/scripts/dev.sh up tunnel`, then check it from this computer:

   ```sh
   python3 -I server/tests/tunnel_check.py https://timer-dev.example.com
   ```

   It checks the certificate, that the dashboard and superuser sign-in are refused through
   the tunnel, that PocketBase records your real public address (also against a forged
   `X-Forwarded-For`), and how long a quiet live connection lasts before Cloudflare cuts it.

While the tunnel is up the dev server is on the internet: its accounts' passwords are random
for that reason. `dev.sh up` without `tunnel` stops the tunnel again.

The two-device test can use the dev server, with the phone going through the tunnel:

```sh
server/tests/two-device.sh <phone serial> --dev --member-url https://timer-dev.example.com --quiet 200
```

The emulator always reaches it through `adb reverse` (a test run on Android 17 can only use
the loopback), and without `--member-url` the phone does too. `--quiet 200` adds a step that
leaves the timer untouched for 200 seconds, longer than Cloudflare keeps a quiet connection
open, then checks the admin's pause still reaches the phone within 15 seconds.

`dev.sh` connects emulators to the dev server by itself, but a phone only when named:
`scripts/dev.sh reverse <serial>`, so a phone of your own on wireless debugging isn't
touched.

## Tests

```sh
tests/run.sh
```

Downloads the pinned PocketBase once (checked against its checksum) into `.cache/`, starts a
throwaway server with these migrations and hooks, and checks every rule above with an admin,
two members and the superuser. Needs `curl`, `unzip` and `python3`; not Docker.

The app's own sync is tested against the same throwaway server by `tests/app-sync.sh`. It
starts PocketBase inside a running emulator (a test run's network is cut off, but the
emulator's own loopback isn't), creates an admin and a member, installs the debug build and
runs `SyncServerTest` and `SessionServerTest`. Build the APKs first:

```sh
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest   # from the repo root
server/tests/app-sync.sh
```

It refuses to run on a real phone, as it replaces the installed app.

The shared timer between two devices is tested by `tests/two-device.sh`: the emulator is an
admin and a real phone, plugged in with USB debugging on, is a member. The server runs in
the emulator as above and the phone reaches it through `adb reverse`. Both run
`TwoDeviceTest` at once and print each step as it goes:

```sh
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest   # from the repo root
adb devices                                                  # the phone's serial
server/tests/two-device.sh <phone serial>
```

It refuses a phone that already has the app, so a real install's data can't be lost. It
wakes and unlocks the phone (a swipe lock screen; not a PIN), keeps it awake while plugged
in, and afterwards removes the app and test app from the phone and puts the setting back.
After every run it prints the server's refusals with their reasons; after a failure, or
with `TWO_DEVICE_FULL_LOG=1`, every request to timers and batches with its time. A member
being refused a cancel (then leaving) and a job name clash (then merged by name) are
expected there.

The tests don't cover the front ends. To check one for real, open `https://<hostname>/_/`
over mobile data on each public hostname (refused) and over Tailscale or the LAN on a home
hostname (opens), and check the addresses in **Logs** (see "Choose front ends").

## Security notes

- PocketBase is published only on `PB_LISTEN` (`127.0.0.1:8090`) and, with the proxy
  network, to the proxy's containers; phones reach it only through a front end. It takes the
  caller's address (rate limits, superuser IPs) from the rightmost `X-Forwarded-For` entry,
  the one the front end saw, which a caller can't forge. Don't expose port 8090 any other way.
- Rate limits, per address (`pb_migrations/1798000004_rate_limits.js`): 10 sign-ins a minute
  for everyone. Guests, who can't read or write any records, get 300 calls per 10 seconds.
  Signed-in crew get 1200, with up to 600 records created, so a phone's first sync fits;
  each record inside a batch counts on its own. The app waits and retries when it hits a
  limit, and refreshes its token only when it's within 3 days of expiring, so syncing
  doesn't use up the sign-in limit.
- `.env` holds the DNS and tunnel tokens; it's in `.gitignore` and never committed.
