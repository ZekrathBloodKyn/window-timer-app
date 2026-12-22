# Window Timer server

The server crew phones sync through: [PocketBase](https://pocketbase.io) 0.40.6 behind
[Caddy](https://caddyserver.com) 2.11.9, in Docker on the homelab. See `../SYNC_PLAN.md` for
the design.

| Path | What it is |
|---|---|
| `docker-compose.yml` | The two services. Settings come from `.env` |
| `pocketbase/Dockerfile` | PocketBase, pinned by version and checksum |
| `caddy/Dockerfile`, `caddy/Caddyfile` | HTTPS for every route, and the dashboard limited to the LAN and VPNs |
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

You need Docker with Compose on the server, and a domain whose DNS is at a host Caddy has a
module for (see [caddy-dns](https://github.com/caddy-dns)). The setup assumes Cloudflare.

### 1. Choose hostnames, one per route

Phones can reach the server three ways. Use whichever you need; each gets its own hostname,
all on one certificate:

| Route | Hostname (example) | Public DNS record points at |
|---|---|---|
| Public HTTPS | `timer.example.com` | Your public IP |
| Tailscale | `timer-ts.example.com` | The server's Tailscale address (`tailscale ip -4`) |
| WireGuard | `timer-wg.example.com` | The server's WireGuard address |

The Tailscale and WireGuard records hold private addresses; that's fine, since only phones on
that VPN can reach them. Certificates come from the DNS challenge, so the server needn't be
reachable from the internet for HTTPS to work.

Some routers and DNS filters (Pi-hole, OpenWrt's "rebind protection") drop answers that point
at private addresses. If a VPN hostname doesn't resolve at home, allow your domain in that
setting.

In the app, enter every hostname a phone may use; it tries the one that worked last first.

### 2. Set up each route

**Tailscale:** install Tailscale on the server and sign it into your tailnet. Each crew phone
installs Tailscale and joins the same tailnet. If you use Tailscale ACLs, allow port 443 to
the server.

**WireGuard:** run by your lab (router or its own container). Give the server an address on
the WireGuard network, make sure each phone's tunnel routes to it (its `AllowedIPs` covers the
server's address), and set `WG_SUBNET` in `.env` so those phones can reach the dashboard.

**Public HTTPS:** forward TCP port 443 on your router to the server. Only port 443 is needed.
To switch the public route off later, remove the port forward and the DNS record.

### 3. Configure

```sh
cp .env.example .env
```

Fill in `.env`: the hostnames, your email for Let's Encrypt, a DNS API token (Cloudflare: a
token with Zone → DNS → Edit for your domain), your WireGuard subnet, and where the superuser
may sign in from.

Using a DNS host other than Cloudflare: change `DNS_MODULE` in `caddy/Dockerfile` and the
`dns` line in `caddy/Caddyfile` to that host's module and its settings.

### 4. Start

```sh
docker compose up -d --build
docker compose logs -f caddy      # watch for "certificate obtained successfully"
curl https://timer-ts.example.com/api/health
```

## Accounts

There are two kinds of account:

- **The superuser** owns the server: the dashboard, settings, backups. Make one from the
  server's shell:

  ```sh
  docker compose exec pocketbase /pb/pocketbase superuser upsert you@example.com 'a-long-password' --dir /pb/pb_data
  ```

  The dashboard is at `https://<hostname>/_/`, from the LAN, Tailscale or WireGuard only.
  Caddy refuses it on the public route, and PocketBase also refuses superuser sign-in from
  outside `PB_SUPERUSER_IPS`.

- **Crew accounts** are users with a role: `admin` or `member`. In the dashboard, open
  **users → New record**, enter the email and a password, and pick the role.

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
docker run --rm -v window-timer_pb_data:/data -v /mnt/other-disk/window-timer-backups:/b:ro alpine \
  sh -c 'cd /data && rm -f data.db* auxiliary.db* && unzip -o /b/<backup>.zip'
docker compose start pocketbase
```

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

Caddy upgrades the same way: change `CADDY_VERSION` in `caddy/Dockerfile` and rebuild.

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

The tests don't cover Caddy. Its config was checked with `caddy validate`; to check the
dashboard block for real, open `https://timer.example.com/_/` over mobile data (refused) and
`https://timer-ts.example.com/_/` over Tailscale (opens).

## Security notes

- PocketBase listens only on `127.0.0.1:8090`; everything else reaches it through Caddy. It
  trusts Caddy's `X-Forwarded-For` for the caller's address (rate limits, superuser IPs), so
  don't expose port 8090 any other way.
- Rate limits, per address (`pb_migrations/1798000004_rate_limits.js`): 10 sign-ins a minute
  for everyone. Guests, who can't read or write any records, get 300 calls per 10 seconds.
  Signed-in crew get 1200, with up to 600 records created, so a phone's first sync fits;
  each record inside a batch counts on its own. The app waits and retries when it hits a
  limit, and refreshes its token only when it's within 3 days of expiring, so syncing
  doesn't use up the sign-in limit.
- `.env` holds the DNS token; it's in `.gitignore` and never committed.
