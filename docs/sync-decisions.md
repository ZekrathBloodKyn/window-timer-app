# Sync: decisions and why

The decisions behind sharing data and the timer between crew phones, and the reasons for
them. How it works now is in the [developer guide](developer-guide.md#sync); this file is
the record of why, so a later change can tell what it would be undoing. It replaces the
build plan (`SYNC_PLAN.md`), which was built in four steps: the server, shareable data (Room
version 14), data sync (version 15), and the shared timer.

## What's shared, and who controls what

- **Crew phones share all data except settings.** Alerts, intervals, the routing key, the
  shop address, History filters, the last crew picked and the map lookup cache stay on each
  phone: they're about one person's phone, not the crew's work.
- **Paces:** an admin sets the expected paces (the window types'). Each person sets their
  own and nobody else's. An admin can change anyone's. A person with no account (someone
  without the app) has their paces set by an admin.
- **The timer:** anyone on the crew can start, pause, resume or finish. Only whoever started
  it, or an admin, can cancel it for everyone; anyone else just leaves it.
- **Accounts:** no public sign-up; an admin creates accounts.

## Principles

- **The phone stays the main copy.** Room is the source of truth on each phone. The app
  works fully offline and syncs in the background; logging a run never waits on the network.
  Storing everything only on the server was turned down: job sites (basements, rural houses)
  often have poor signal, a run must save even if the connection drops, and a home server
  that reboots would stop every phone. A middle option (online-only editing) was turned down
  too: saving runs and visits offline would still need a queue, which is sync again.
- **Each phone sounds its own alerts.** The server shares state, not alerts, so a locked or
  offline phone still sounds the marks. No push notifications: phones on a job follow the
  timer from the timer service, which keeps running while the phone is locked.
- **The latest edit wins, by when it was made, not when it reached the server.** Each change
  carries the time it was made, corrected to server time. The server refuses a write older
  than what it holds. Otherwise a phone that was offline all morning would overwrite newer
  edits when it reconnected.
- **Rules live on the server.** The app hides controls a user can't use, but the server's
  rules and hooks enforce them.
- **Nothing is hard-deleted from shared tables.** A delete is a flag, so it reaches the other
  phones.
- **No secrets in source.** The server address isn't secret, but it's entered in the app,
  not built in.

## The server

- **PocketBase**, self-hosted in Docker: one small binary with accounts, rules, realtime,
  batches and backups built in. Pinned to 0.40.6 and checked by checksum: it isn't at 1.0 and
  has changed migrations, hooks and rule syntax between versions, so upgrades are done on
  purpose (read the changelog, run the server tests, take a backup, then bump).
- **Collections and rules are migration files, rules a migration can't express are hooks**,
  so the server can be rebuilt from the repo. Field-level permissions (whose paces) are a hook
  because a phone sends whole records, and an API rule can't tell a pace sent unchanged from
  one changed.
- **The newer-edit check re-reads the stored record inside a transaction**, so two phones
  can't both pass it against the same old copy. It also refuses a write with no edit time, or
  one more than 5 minutes in the future (a phone with a wrong clock offset).
- **Any front end, HTTPS on every route.** PocketBase is reached only through a reverse proxy:
  a Cloudflare Tunnel (nothing opened on the router), a proxy already running such as Nginx
  Proxy Manager, or Caddy. Android blocks plain HTTP by default, and that's kept.
- **Phones reach it over Tailscale, WireGuard or public HTTPS**, one hostname per route, as
  plain public DNS records (Cloudflare holds them) rather than split DNS: nothing to set up
  in Tailscale or WireGuard, and the app takes a list of addresses anyway. The public route
  can be switched off without changing anything else.
- **The caller's address is the rightmost `X-Forwarded-For` entry**, which every supported
  front end appends and a caller can't forge.
- **The admin UI and superuser sign-in are reachable only from the LAN, the tailnet and the
  WireGuard subnet:** blocked by each front end on public hostnames, and refused by
  PocketBase's own superuser address list as well.
- **Rate limits** are on, tighter for guests and sign-in. Every record in a batch counts on
  its own, so signed-in crew get room for a first sync.
- **`/api/time`** gives server time in milliseconds; the HTTP `Date` header is only accurate
  to a second.
- **Backups:** PocketBase's nightly backups, kept 14 days, copied to another disk by a nightly
  job, with a tested restore.
- **Production and development are kept apart:** production runs on its own machine; a dev
  server runs the same image on a development computer with its own data and accounts.

## Shareable data (database version 14)

- **Text ids made on the phone,** 15 lowercase letters and digits (PocketBase's format), so a
  record has the same id everywhere and a phone can create records offline. Keeping numeric
  ids with a mapping layer was turned down: every id inside JSON would need translating on
  every sync.
- **Runs and visits link to their job by id**, not by name. With names, renaming a job on one
  phone would cut it off from its history on the others. The name at the time is kept for jobs
  never saved or since deleted.
- **Names are unique among records that aren't deleted**, checked by the stores rather than a
  unique index, so a deleted job's name can be used again.
- **No `id_map` table.** The upgrade rewrites the settings that hold ids itself, and the app
  runs any pending upgrade before reading them.
- **A run's crew, a visit's people and a crew's members travel inside the parent record** as
  JSON on the server, so a run never arrives without its crew. On the phone they stay in their
  own tables.

## Data sync (database version 15)

- **WorkManager runs it,** a few seconds after a change, on app open, and every 15 minutes, one
  at a time. Push first, then pull.
- **Batches of up to 50.** A refused batch names the record and its status, so only that
  record is dealt with and the rest are sent again.
- **The pull starts a few seconds before its cursor** and skips records already applied at the
  cursor's exact time, so writes finishing during the last pull and equal timestamps across a
  page boundary aren't missed.
- **Name clashes merge.** When two phones add "Smith" offline, or a phone with its own data
  joins a crew, the phone adopts the server's record and points its own references at it.
- **Refusals other than a newer edit** put the server's copy back and are listed in Settings,
  so a member's refused pace change doesn't linger as if it had worked.
- **The owner ("Me")** stays on the phone until an admin links a person to the account, so a
  crew doesn't fill up with people called "Me".
- **The signed-in check reads the account's own record**, because PocketBase treats a bad
  token as a guest (who sees nothing) rather than refusing it. Tokens are refreshed only in
  their last 3 days, because refreshes count against the sign-in limit.
- **The token is encrypted with an Android Keystore key** in the app's private storage;
  EncryptedSharedPreferences is deprecated.
- **Debug builds allow `http://127.0.0.1`** for the test servers; release builds don't.

## The shared timer

- **One `sessions` record per job, keyed by the job's name.** A unique index on the active
  job guarantees one running timer per job, and two crews on two jobs each have their own. The
  name, not the id, so a phone that typed the job without saving it still meets the crew.
- **Everything entered is shared,** not just the timing, so every phone's estimate and finish
  agree.
- **Versions, not timestamps,** order changes to a timer: each update sends the version it's
  based on, and on a clash the phone works the action out again on the newer copy, if it still
  makes sense.
- **Crew and count changes carry what they were made from**, and only the differences are
  applied. Replacing everything lost a member's join when the admin changed the counts at the
  same moment (found by the two-device test).
- **Finishing saves one run**, with the timer's id as the run's, in one request with the
  finish, so a crew's job is recorded once.
- **Started with no server (decided 2026-12-22):** the phone times on its own and uploads its
  timer later, keeping the id it made at the start so a retried upload can't make two. If the
  job already has a timer, the phone joins it automatically with its own start time and its
  offline pauses as time away; **Keep separate** splits it back out. A timer finished offline
  is just a run and goes up with the data sync.
- **Following:** a realtime connection while a timer is going, with polling every 5 seconds
  when it drops; no connection otherwise. Cloudflare cuts a quiet connection after about 125
  seconds; the reconnect reads the latest copy, so nothing is lost, and heartbeats weren't
  needed.
- **Invites (decided 2026-12-23):** someone with an account picked on the crew before Start
  is invited, and their phone joins when it starts. Without push messages (they'd need
  Firebase or a self-hosted service like ntfy), the invited phone finds out when the app is
  open, or at the next 15-minute sync, and after that waits in the foreground so it joins
  even when locked. Timing the same job already, the one-timer-per-job rule makes them one;
  timing another job, it asks instead of stopping that run. It joins by itself only if
  they're onsite, which is their own arrival marked on their own phone; otherwise it asks,
  and Start reads Join once they arrive (decided 2026-12-23). "Not me" declines, before or
  after Start. A separate `invites` collection, not a "planned" timer status, so a crew
  picked and never started can't block the job's timer, and only the two people involved
  see it.
- **A timer started over a day ago is left behind** (a phone that died mid-run): starting the
  job again cancels it.
- **Clock offset** from several `/api/time` samples, keeping the shortest round trip, measured
  again on reconnect and every 10 minutes.

## Checked

- Server rules: `server/tests/run.sh`.
- Sync against a real server on the emulator: `SyncServerTest`, `SessionServerTest`
  (`server/tests/app-sync.sh`).
- Upgrades: `DatabaseUpgradeTest` through version 15, and the upgrade and first sync run on a
  copy of real phone data (2026-12-22: 109 runs, 110 visits, 63 jobs; every count matched on
  the phone, the server and a second device).
- The shared timer between the emulator and a real Android 9 phone: `TwoDeviceTest`, also
  through the dev Cloudflare Tunnel.
- Done by hand on 2026-12-23: [the two-device check](device-check.md), on the Samsung and
  the Moto through the tunnel. It found two things, both fixed: adding a crew member without
  the app mid-run, and re-estimating when another phone joins.
