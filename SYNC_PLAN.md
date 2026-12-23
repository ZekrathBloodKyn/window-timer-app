# Window Timer: shared data and synced timer

Plan for syncing the app between crew phones through a self-hosted server.
Claude Code reads this file before each step.

## Decisions already made

- Crew phones share all data except settings (alerts, intervals, routing key, shop address,
  pace settings, History filters, the last crew picked, and the map lookup cache stay on
  each phone).
- Timer control: any crew member can start, pause, resume or finish. Only the person who
  started the session (or an admin) can cancel it.
- No push notifications. Phones on a job watch the session through the timer service, which
  keeps running while the phone is locked.
- **Paces:** an admin sets the expected (default) paces, which are the window types' paces.
  Each user sets their own paces and nobody else's. An admin can change anyone's paces.
- The server runs on the homelab, using PocketBase. Phones can reach it over Tailscale,
  WireGuard or public HTTPS.

Items marked **(deferred)** are left open on purpose. Bring them up with the user when the
step that needs them starts.

## Principles

- **The phone stays the main copy.** Room is the source of truth on each phone. The app
  works fully offline and syncs in the background. Never block logging a run on the network.
- **Each phone fires its own alerts.** The server shares state, not alerts. A locked or
  offline phone still sounds the marks.
- **The latest edit wins, by when it was made, not when it reached the server.** Each change
  carries the time it was made on the phone, corrected to server time by the phone's
  measured clock offset. The server refuses a write older than what it holds. This stops a
  phone that was offline all morning from overwriting newer edits when it reconnects.
- **Rules live on the server.** The app hides controls a user can't use, but the server's
  rules and hooks are what enforce them.
- **Nothing is ever hard-deleted from shared tables.** Deletes are a `deleted` flag, so they
  reach the other phones.
- Secrets (tokens) are never in source. The server address isn't secret but is entered in
  the app, not built in.

## Build order

1. Server and sign-in
2. Shareable data (Room version 14; it was 13 until master took 13 for sweeping visits)
3. Data sync
4. Synced timer

Each step is built, tested and committed before the next starts.

## Step 1: server

PocketBase in Docker.

Done: see `server/README.md` for setup and `server/tests/run.sh` for the checks.

- **Pinned: PocketBase 0.40.6** (checked by checksum in `server/pocketbase/Dockerfile`),
  **Caddy 2.11.9**, **cloudflared 2026.12.2**. PocketBase isn't at 1.0 yet and has changed migrations, hooks and rule
  syntax between versions. Upgrade on purpose: read the changelog, run the server tests, take
  a backup, then bump. 0.40.6 says later releases will come from a new host, not GitHub.
- **DNS: Cloudflare** is the registrar and holds the records, so the tunnel and the DNS
  challenge (Caddy's module, or Nginx Proxy Manager's) use it as set up.
- **Any front end, HTTPS on every route (changed 2026-12-22).** PocketBase is reachable only
  through a reverse proxy, never directly. Three are supported and written up in
  `server/README.md`: a Cloudflare Tunnel (`tunnel` profile, nothing opened on the router),
  a proxy already running such as Nginx Proxy Manager (joined over a Docker network), and
  Caddy (`caddy` profile, certificates from the DNS challenge). They can run side by side.
  The home setup is the tunnel for phones away from home and Nginx Proxy Manager at home;
  Caddy stays for a setup with no proxy. Android blocks plain HTTP by default; keep it that way.
- **The caller's address is the rightmost `X-Forwarded-For` entry**, which every supported
  front end sets and a caller can't forge (Cloudflare and Nginx append the address they saw).
  It can be changed in `.env` (`PB_TRUSTED_PROXY_HEADERS`) for a front end that doesn't.
  Checked on a phone with a 2020 security patch (Android 9): Cloudflare's certificate chain
  reaches ISRG Root X1, which it trusts.
- **Three ways in, one hostname per route, all on one certificate:**
  - **Public:** e.g. `timer.<domain>` → a Cloudflare Tunnel, or the public IP with port 443
    forwarded to the proxy.
  - **Tailscale:** e.g. `timer-ts.<domain>` → the server's tailnet address.
  - **WireGuard** (run by the lab; outside this plan): e.g. `timer-wg.<domain>` → the
    server's WireGuard address.
  Plain public DNS records, even for the VPN addresses, rather than split DNS: nothing to set
  up in Tailscale or WireGuard, and the app takes a list of addresses anyway.
- **The admin UI (`/_/`) and superuser sign-in are only reachable from the LAN, the tailnet
  (`100.64.0.0/10`) and the WireGuard subnet.** Each front end blocks them on public
  hostnames (a Cloudflare WAF rule, a proxy access list, or Caddy's config), and
  PocketBase's own `superuserIPs` setting (from `PB_SUPERUSER_IPS`) refuses them as well.
- The public route can be switched off by removing its tunnel hostname or port forward.
  Nothing else changes.
- Data on a named volume. The server can be rebuilt from the repo: collections and rules
  come from migration files in `server/pb_migrations/`, hooks from `server/pb_hooks/`.
- **Accounts:** public sign-up is off. An admin creates accounts.
- **Rate limiting:** turn on PocketBase's built-in rate limiter (in settings, set by a
  migration), stricter on the auth routes.
- **Backups:** PocketBase's scheduled backups (nightly, keep 14). They are written inside
  its own data folder, so a nightly job copies them to a different disk. Test a restore once
  when setting up, and write the steps in the README.
- **`GET /api/time`** (a hook) returns server time in milliseconds. The HTTP `Date` header is
  only accurate to a second.
- **Batch API turned on** (a setting), so a record and its children save together.

### Users and roles

- `users` (auth collection) with a `role` field: `admin` or `member`.
- Each `people` record can point at a user (`user`).
- **A person's paces** (interior, exterior and per window type) can be changed only by the
  linked user or an admin. A person with no linked user (someone without the app) has their
  paces set by an admin.
- **Window type paces** are the expected (default) paces and can be changed only by an admin.

### Fields on every shared collection

| Field | Type | Purpose |
|---|---|---|
| `id` | text, 15 chars `[a-z0-9]`, set by the phone | Same as the Room primary key |
| `created`, `updated` | autodate | Must be added to each collection: newer PocketBase doesn't add them on its own. `updated` is the pull cursor |
| `editedAt` | number (ms, server time) | When the change was made on the phone. Decides which edit wins |
| `editedBy` | relation to users | Who made it |
| `deleted` | bool | Soft delete |

A hook on create and update of every shared collection refuses (409) a write whose
`editedAt` is older than the stored one, so the latest edit wins. The answer's `data`
carries the saved `editedAt`. It also refuses a write with no `editedAt`, or one more than
5 minutes in the future (a phone with a wrong clock offset).

The checks re-read the stored record inside a transaction before saving, so two phones can't
both pass them against the same old copy.

### Collections

| Collection | Holds | Notes |
|---|---|---|
| `people` | Name, paces, paces per window type, `user` | Name unique, ignoring case |
| `window_types` | Name, paces, `isStandard` | Name unique, ignoring case |
| `jobs` | Name, counts, address, breakdown, kind, linked job | Name unique, ignoring case |
| `job_notes` | Job, text, reminder, done | |
| `visits` | Job, arrival, departure, `people` (JSON list of person id and name) | People travel inside the visit |
| `runs` | Job, times, counts, breakdowns, visit, `crew` (JSON list, one entry per member as in `run_crew`) | Crew travels inside the run, so a run never arrives without it |
| `crews` | Name, `members` (JSON list of person ids) | Name unique, ignoring case |
| `sessions` | The shared timer (step 4) | |

Not synced: `places` (a cache of map lookups, per phone) and settings.

On the phone, a run's crew, a visit's people and a crew's members stay in their own tables
(`run_crew`, `visit_people`, `crew_members`). The sync step turns them into the parent's JSON
list and back.

### Rules

- Every shared collection: list, view, create and update for any signed-in user. No API
  delete (deletes are the `deleted` flag).
- Field-level permissions are checked in a hook (`server/pb_hooks/lib/edits.js`), not in
  API rules: a phone sends whole records, and a rule can't tell a pace sent unchanged from
  a pace changed. The hook compares against the stored record (JSON by value, so key order
  doesn't matter).
- `people`: paces (interior, exterior, per window type) change only by the linked user or
  an admin. Linking a person to an account (`user`) is admin-only, one person per account.
  Deleting a person who has an account is admin-only.
- `window_types`: paces change only by an admin. Anyone can add a type with its paces.
- Paces copied into a run's crew are a record of that run and can be edited by anyone who
  can edit the run.
- `sessions`: see step 4.

### Server tests

A script in `server/tests/` that starts a throwaway PocketBase with the migrations and
checks each rule with a member, the linked member and an admin. It covers:
- pace edits: your own allowed; someone else's refused; an admin on anyone allowed; window
  type paces admin-only
- cancelling a session
- a stale write refused
- one active session at a time

It also checks the admin UI is refused on the public route.

## Step 2: shareable data (Room version 14)

Done. The upgrade is `data/db/Migration13To14.kt` (written as 12 to 13; renumbered when master
took version 13 for sweeping visits), with the id rewriting in
`data/db/IdRewrite.kt` and new ids from `data/db/Ids.kt`. Where it differs from the plan
below:

- **No `id_map` table.** The upgrade step gets the app's context and rewrites the settings
  that hold ids itself, written at once. The app runs any pending upgrade before anything
  reads those settings (`AppDatabase.upgradeBeforeReadingSettings`, called by `MainActivity`
  and by the timer service when it restores a run). Ids already in the new form are kept,
  so a rewrite repeated after an interrupted upgrade loses nothing.
- **The History filters** are saved screen state, not settings, so the upgrade doesn't
  rewrite them; an old numeric value is read as "not chosen".
- **Stand-ins.** A window type in counts that was deleted before the upgrade keeps its name
  and numbers with the id `~<old id>`, which matches nothing. A crew member whose person was
  deleted before version 12 shows with `~<crew row id>`, as the negative ids did before.
- **`editedAt` comes from `data/sync/EditClock.kt`**: the phone's clock until step 3 adds
  the server offset. Every write through the stores stamps it and sets `dirty`.
- **Names must be unique among records that aren't deleted.** The unique indexes are gone
  (a deleted job's name can be used again); the stores check instead.
- **Runs and visits link to a job by id.** A run or visit saved under a name with no job
  gets linked when a job with that name is saved, or when a job is renamed to it. Lists
  show the job's current name. A deleted job's runs keep their link and show its last name.
- `run_crew` and `visit_people` keep numeric row ids; they're never shared.
- Checked: `DatabaseUpgradeTest` (version 13 data covering every kind of reference and the
  settings, plus versions 1 and 11 through to 14), `IdRewriteTest`, and the app upgrading
  itself on the emulator from a copy of real phone data (2026-12-22: 109 runs, 63 jobs, 109
  visits; every row and reference matched, the last crew setting followed, every screen
  opened). The copy was deleted afterwards.
- **Merged with master's sweeping visits (2026-12-22).** Master's version 13 adds
  `visits.sweeping`; this upgrade became 13 to 14 and carries it through the visits rebuild.
  It syncs as the visit's `sweeping` field (server migration `1798000006_visit_sweeping.js`).

The database was at version 12. A run's crew, who was at a visit and a saved crew's members
were already in their own tables, linked by real columns. What changed:


### New ids

Change every primary key on shared tables to a 15-character lowercase alphanumeric text id,
generated with a secure random source. Rewrite every reference:

- Columns: `runs.visitId`, `jobs.linkedJobId`, `job_notes.jobId`, `run_crew.runId` and
  `personId`, `visit_people.visitId` and `personId`, `crew_members.crewId` and `personId`.
- JSON: window type ids inside `runs.breakdown`, `runs.plannedBreakdown`, `jobs.breakdown`,
  `run_crew.counts` and `people.typePaces` (whose keys are type ids).
- **Phone settings that hold ids:** the last crew picked, the History filters, and an
  active run's saved state (crew and window type ids). The upgrade can't reach settings, so
  it keeps an `id_map` table (table, old id, new id). On the first launch after it, the app
  rewrites those settings and then drops `id_map`.

Don't keep numeric keys with a mapping layer: every JSON reference would then need
translating on every sync.

### Runs and visits get a job id

Today runs and visits are tied to jobs by **name**, and renaming a job rewrites them. With
sync, a rename on one phone would cut the job off from its history on the others.

- Add `jobId` to `runs` and `visits`, set in the upgrade by matching names (ignoring case).
- Keep `jobName` as the name at the time, for runs of a job that was never saved (`jobId`
  null) and for a deleted job.
- Renaming a job then changes only the job. The app shows the job's current name when there
  is one.

### Sync columns on every shared table

`editedAt` (ms, server time), `deleted` (0/1) and `dirty` (0/1, needs pushing). The child
tables (`run_crew`, `visit_people`, `crew_members`) don't need them: they sync with their
parent, and changing a child marks the parent dirty.

### Deletes become flags

- Deleting a run, visit, job, note, person, window type or crew sets `deleted = 1` and
  `dirty = 1`. Every query that lists things filters `deleted = 0`. Lookups by id don't, so
  history can still show a deleted person's or job's name.
- A deleted person keeps their links in runs and visits (their name shows as before), and is
  taken out of saved crews.
- The child tables keep their foreign keys for local consistency, but with no hard deletes
  on parents, cascades no longer remove history.

### Upgrade requirements

- A manual `MIGRATION_12_13` (changing a primary key's type needs a table rebuild): create
  the new tables, copy rows with new ids, rewrite references and JSON, fill `id_map`, drop
  the old tables, rename, recreate the indexes.
- Change the entities and bump the version in the same edit, before any build, so the
  version 12 schema file isn't overwritten. Never edit `schemas/*.json` by hand.
- Add to `DatabaseUpgradeTest` (it already uses `MigrationTestHelper` and covers every
  version): version 12 data with multi-type breakdowns, a person with paces per type, a run
  with a crew including a deleted person, a visit with runs, a linked job, a job note, and a
  run whose job was never saved. Check every reference survives and `id_map` is complete.
- Before shipping, run the upgrade on a copy of real phone data on the emulator and compare
  every row, as was done for version 12.

### Seeding and the owner

- The Standard window type and the owner person are created on first launch only when the
  phone hasn't joined a team. On a team they come from the server.
- "Owner" becomes "the person linked to the signed-in user". `isOwner` stays for a phone
  that isn't on a team.
- **Joining a team with existing data:** see "Name clashes" in step 3. Your Standard type
  and owner are matched to the team's by name and merged, and your owner is linked to your
  account.

## Step 3: data sync

Done. The engine is `data/sync/SyncEngine.kt`, run by `data/sync/Sync.kt`, talking to the
server through `data/sync/PocketBase.kt`; the account and token are in
`data/sync/SyncAccount.kt`, and the Settings section is `ui/settings/SyncSection.kt`. Where
it differs from the plan below:

- **Room version 15** (written as 14) adds `sync_state` and drops the foreign keys from `run_crew`,
  `visit_people` and `crew_members` to `people`: a pulled run can name someone this phone
  hasn't received yet. The links to the parent record stay.
- **No one-at-a-time resend.** A refused batch names the record and gives its status, so
  the engine deals with that record and resends the rest.
- **Refusals other than a newer edit** (a member changing someone else's paces, a missing
  field) put the server's copy back on the phone and are listed in Settings until the next
  clean sync.
- **Signed-in check.** The server reads a bad token as a guest, who sees no records, rather
  than refusing it. Each sync reads the account's own user record first (a guest can't), and
  refreshes the token only when it has less than 3 days left: refreshes count against the
  sign-in limit.
- **Rate limits** (`server/pb_migrations/1798000004_rate_limits.js`). Every record inside a
  batch counts against the limits on its own, and the step 1 limits turned away a first
  sync. Signed-in crew now get room for one; guests keep tight limits. The app waits and
  retries when it hits a limit.
- **The owner ("Me")** stays on the phone. A person who is still the unlinked "Me" isn't
  sent. Once an admin links a person to the account (`user` on the server's person record),
  the phone makes that person its owner and merges the old "Me" into them.
- **Merging** a window type also rewrites it inside counts and per-type paces; merging a
  person moves them in runs, visits and crews. The crew and active-run settings follow.
- Cursors are cleared on sign-in and sign-out, so a new account pulls everything.
- Debug builds allow `http://127.0.0.1` for the sync test's server; release builds don't.
- Checked: `SyncTest` (JVM: edit order, records to JSON and back, filters, type renames,
  token expiry); `SyncServerTest` on the emulator against a real PocketBase with an admin and
  a member, run by `server/tests/app-sync.sh` (every collection both ways, batches and
  pages, newer edit wins either way, deletes, name clashes merging jobs and window types
  with their runs and notes, a member's pace edit refused, the owner link);
  `DatabaseUpgradeTest` through version 15; the server checks.

### On the phone

- A `sync_state` table with one cursor per collection: the last `updated` and `id` seen.
- A sync engine run by WorkManager:
  - a one-off sync after each local change, waiting for the network and debounced a few
    seconds
  - one on app open
  - a periodic backstop (WorkManager's minimum is 15 minutes)
- One sync at a time (unique work).
- **Push first, then pull.**

### Push

- Send dirty rows, parents before children: people, window types, jobs, job notes, visits,
  runs, crews.
- A record and its child list go in one request. Send up to 50 records per batch request
  (`/api/batch`, upserts).
- If one record in a batch is refused, the whole batch rolls back, and the refusal carries
  only a message. Send that batch's records one at a time to find which, and get its
  409 `data`.
- On success, clear `dirty` only if the row hasn't changed since it was sent (compare
  `editedAt`).
- On 409 (a newer edit is on the server), drop the local change; the pull brings the newer
  one.

### Pull

- For each collection, request records with `updated >= cursor`, sorted by `updated` then
  `id`, in pages.
- Skip records already applied at the cursor's exact time, so equal timestamps across a page
  boundary aren't missed.
- Start each pull a few seconds before the cursor, to catch writes that were finishing as
  the last pull ran.
- Apply by id inside a transaction:
  - If the local row is dirty and its `editedAt` is newer, keep it; it will push.
  - Otherwise, overwrite it and replace its child rows.

### Name clashes

Jobs, people, window types and crews are unique by name on the server. When a push is
refused because the name is taken (two phones added "Smith" while offline, or a phone
joins a team), the phone:

1. Adopts the server's record.
2. Points its own references (runs, visits, notes, crews) at the server's id.
3. Marks its own copy deleted.

Merging two people keeps the server's paces.

### Sign-in and storage

- A sign-in section in Settings with email, password, sign out, and **server addresses**: one
  or more (one per route the phone uses, such as `timer-ts.<domain>` and `timer.<domain>`).
  Sync tries the one that last worked first, then the others in order.
- HTTPS only: the app refuses an `http://` address.
- Token refresh is handled in one place.
- A 401 response pauses sync and shows "Sign in again" instead of retrying.
- The token is kept in DataStore in the app's private storage, encrypted with a key from the
  Android Keystore. EncryptedSharedPreferences is deprecated.
- Signing out stops sync but keeps the phone's data.

### Rules on the phone

- Show pace edit controls only where the server would allow them: your own person for a
  member, and every person and window type for an admin.
- Settings are never synced.

### Tests

- JVM tests for the merge logic: the latest edit wins either way, equal timestamps, a delete
  against an edit, name clashes, child lists turned into JSON and back.
- An instrumented test of push and pull against a local PocketBase.

## Step 4: synced timer

In progress. Built: `timer/SharedSession.kt` (the record, its clock, actions worked out
again on a newer copy, joining and leaving), `data/sync/SessionClient.kt` and
`data/sync/Realtime.kt` (the server), `timer/SessionLink.kt` (following the timer from the
service), and the Timer screen's join card and sharing line. Checked: `SharedTimerTest`
(JVM), `SessionServerTest` against a real PocketBase on the emulator, and `TwoDeviceTest`
between the emulator (an admin) and a real phone (a member; a moto g(7) play on Android 9)
through one server (`server/tests/two-device.sh`). Still to do: the hands-on check on two
phones against the real server (`SYNC_DEVICE_CHECK.md`), for what the test can't see: the
alerts sounding together, the screens, and real network drops. Where it differs from the
plan below:

- Sessions are keyed by the job's **name**, so a phone that typed the name without saving
  the job still meets the crew's timer.
- Everything entered for the run (counts, crew, arrival and leaving times, address) is
  shared, not only the timing; the screen follows other phones' changes.
- Discarding: the starter or an admin stops the timer for everyone; anyone else leaves it.
- Pending finishes and cancels that couldn't reach the server are sent at the next data sync.
- A timer started over a day ago is treated as left behind (a phone that died mid-run):
  starting its job again cancels it, and the join card doesn't offer it.
- The notification has Pause and Resume, so a locked phone can be used without opening the app.
- The two-device check is written up in `SYNC_DEVICE_CHECK.md`.
- **A change to the inputs carries what it was made from**, and only its differences are
  applied to the latest copy, also when it's sent again after a 409: who was added to or
  taken off the crew, the times of the people whose times changed, who has "times unknown"
  on, and the counts and address if they changed on that phone. Replacing everything lost a
  member's join when the admin changed the counts at the same moment.
- The Timer screen sends its crew and times only to a run it started, as changes to what
  the run began with; a joined run keeps the crew's.

`TwoDeviceTest` found both of those, and a crash: the Timer screen looked for crew timers to
join on the main thread, which Android stops as soon as the app is signed in. Its steps:
joining (the clocks within 2 s), pause and resume both ways, a new estimate, finishing with
one run, a member's discard leaving and the starter's cancelling, an offline start joining
automatically and keeping separate, new people and jobs arriving by sync, pause and resume
from the locked member's notification, and both phones finishing at the same moment. Each
side waits for the other's change to reach it rather than for a state that may last a moment.

### `sessions` fields

- `jobId`, `jobName`, `startedBy` (user)
- `status`: `running`, `paused`, `finished` or `cancelled`
- `active` (text): the job's key while running or paused (its id, or its name for a job
  that isn't saved), `""` otherwise. A unique index on `active` that skips `""` guarantees
  one running or paused session **per job**: two crews on two jobs each have their own.
- `startedAtServer` (ms, server time), `pausedAtServer` (ms or null), `pausedTotalMs`
- `totalMs`, `interiorMs`, `stopwatch` (bool)
- `plan` (JSON snapshot of the interval settings, so every phone builds the same marks)
- `breakdown`, `crew`, `availability` (JSON)
- `version` (integer)

### Server rules and hooks

- Any signed-in user can create a session and update it (start, pause, resume, finish,
  re-estimate).
- Only `startedBy` or an admin can set `status = cancelled`.
- **One session per job:** a create hook checks for an active session on the same job first
  and, if there is one, refuses with its id so the phone joins it. The unique index on `active` backs this
  up when two phones start at the same moment.
- **Versions:** every update sends the `version` it was based on. A hook refuses (409) a
  mismatch and otherwise adds 1. On 409 the phone reloads the session and reapplies the
  action only if it still makes sense (pausing an already-paused session does nothing).

### On the phone

- **The timer service watches the session, not the screen.** While a session is running or
  paused, the service holds a PocketBase realtime connection, and polls every 5 seconds when
  that drops. This works with the phone locked. With no session, there is no connection.
- **Clock offset:** measured with `/api/time` (several samples, using the one with the
  shortest round trip). Measured again on reconnect and every 10 minutes during a session.
- **Joining:** the phone starts its local `TimerService` from the session. Elapsed time comes
  from `startedAtServer`, `pausedTotalMs` and the offset, so a phone that opens late catches
  up.
- **Changes:** pause, resume, arrivals and departures (the existing `ACTION_RETIME`), crew
  and count changes, and finish are updates to the session. Alerts stay local.
- **Finishing saves one run:** the run's id is the session's id, and the finishing phone
  saves the run and the `finished` status in one batch request. The other phones see
  `finished`, stop their timers and get the run in the next pull.
- **Server unreachable at start:** the phone runs a local-only timer as it does today. On
  reconnect it uploads its timer as the session, keeping the session id it made at the
  start, so a retried upload can't make two. Decided with the user (2026-12-22):
  - **Nothing running for that job:** the upload becomes the job's session.
  - **The same job already has a session:** the server refuses with that session's id and
    the phone **joins it automatically**. The other session's start and times stay as they
    are; this phone's person joins its crew with their own start time (and their offline
    pauses as time away). The notification offers **Keep separate**, which splits this
    phone's timer back out as its own local run; the phone keeps its own timing until the
    run is saved so that's possible.
  - **Another job has a session:** not a clash; each job has its own.
  - **A timer finished while offline** is just a run and goes up with the data sync.
- **Losing the connection mid-session:** the phone keeps timing from its last known state
  and applies the session's changes when it reconnects.

### Tests

- JVM tests for elapsed time from session state and offset, including pauses.
- JVM tests for joining late and reapplying an action after a version clash.
- An on-device check with two devices: the emulator, plus a second emulator or the phone.
  Cover start on one and join on the other, pause from the locked one, finish from both at
  once, and cancel by a non-starter refused. Done as `TwoDeviceTest` (see above). Two
  phones finishing within a few milliseconds is covered by `SessionServerTest`'s second
  finish from the same old copy; over a network the test's two finishes land about 0.1 s
  apart, so the second phone finds the timer finished and sends its run with the data sync.

## Working rules for Claude Code

- Package layout: `data` (pure logic such as `Crew`, `Breakdown` and `RunStats`),
  `data/db`, `data/store`, `data/routing`, `data/sync` (new), `timer`, `alerts`, `ui/*`.
  Server files go in `server/`.
- JVM unit tests for pure logic, one test file per area (for example `BreakdownTest.kt` and
  `TimerStateTest.kt`), with camelCase names.
- Build, run the unit tests and lint after each step and report the result. Ask before any
  test run on the phone; the emulator is fine.

## Prompt: step 1 (server)

> Read SYNC_PLAN.md. Do step 1 only. Create a `server/` folder with:
>
> - a `docker-compose.yml` for a pinned PocketBase version (tell me which and why) and Caddy
> - a `Caddyfile` with the DNS-challenge certificate and the admin UI limited to the LAN,
>   tailnet and WireGuard subnet
> - `pb_migrations/` for the settings, the users `role` field, and every collection with its
>   shared fields, unique names, rules and the `sessions` index
> - `pb_hooks/` for `/api/time`, the latest-edit check and the session hooks
> - the rule tests in `server/tests/`
> - a README covering starting it, creating the first admin and member accounts,
>   setup for each route (Tailscale, WireGuard, public HTTPS), backups and restore, and
>   upgrading PocketBase
>
> Don't touch the Android app.

## Prompt: step 2 (Room version 13)

> Read SYNC_PLAN.md. Do step 2 only. Change every shared table's primary key to a
> 15-character text id, add `jobId` to runs and visits, add `editedAt`, `deleted` and
> `dirty`, and turn deletes into flags.
>
> - Write `MIGRATION_12_13` with `id_map`, and the first-launch rewrite of settings that hold
>   ids.
> - Update every DAO, store and screen that uses numeric ids.
> - Add the version 12 to 13 test to `DatabaseUpgradeTest`.
> - Change the entities and the version together before building.
>
> Build, run the tests and lint, and list anything you couldn't convert.

## Prompt: step 3 (data sync)

> Read SYNC_PLAN.md. Do step 3 only. Add the sync engine in `data/sync` (push, pull, cursors,
> name clashes), the sign-in section in Settings, and token storage, with the JVM merge tests
> and the instrumented test against a local PocketBase. Build, run the tests and lint, and
> report the result.

## Prompt: step 4 (synced timer)

> Read SYNC_PLAN.md. Do step 4 only. First settle the deferred offline-start question with
> me. Then connect the timer service to `sessions`: clock offset,
> join, the realtime connection with polling fallback, version checks, finishing as one run,
> and offline start. Add the JVM tests, then go over the two-device check with me before
> running it.
