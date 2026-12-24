# Window Timer: developer guide

How the app is put together, how its data is stored and shared, and how to test it. For
using the app, see [the user guide](user-guide.md); for running the server, see
[`server/README.md`](../server/README.md).

- [Building](#building)
- [Layout of the code](#layout-of-the-code)
- [How the app works](#how-the-app-works)
- [The database](#the-database)
- [Sync](#sync)
- [The crew's shared timer](#the-crews-shared-timer)
- [The server](#the-server)
- [Testing](#testing)
- [Conventions](#conventions)

## Building

- Android Studio, or the Gradle wrapper: `./gradlew :app:assembleDebug`.
- Kotlin 2.5, Jetpack Compose (BOM 2026.12), Room 2.8, Navigation Compose 2.10, AGP 9.5.
- `minSdk` 26 (Android 8), `targetSdk` 37. Java 11 bytecode.
- Package and application id: `dev.wolsey.windowtimer`.
- Release builds aren't set up yet (`ROADMAP.md`, item 8).

Debug and release differ in one place: a debug build accepts `http://127.0.0.1` as a sync
server address, for the test servers (`SyncAccount.problemWith`). Everything else must be
`https://`.

## Layout of the code

Everything is under `app/src/main/java/dev/wolsey/windowtimer/`:

| Folder | What's there |
|---|---|
| `MainActivity.kt`, `WindowTimerApp.kt` | The one activity and its navigation; the application class |
| `ui/timer` | The Timer screen: inputs, crew, estimate, clock, finish flow, the shared timer's card and line |
| `ui/history` | History: runs and visits, filters, summary, add and edit dialogs |
| `ui/jobs` | Saved jobs, notes and reminders |
| `ui/route` | The day's stops in driving order |
| `ui/settings` | Settings: sync, shop, routing, window types, people, crews, alerts, intervals |
| `ui` | Small pieces shared by screens (`saveThenToast`, the name-checked editor) |
| `timer` | The timer service and what it uses: alert marks, intervals, the saved run, people's availability, the shared timer |
| `alerts` | Playing an alert, and the alert settings |
| `data` | Estimates and stats, breakdowns, crews, phone-only settings, the one-off import from the first versions |
| `data/db` | Room: entities, DAOs, the database and its upgrades, record ids |
| `data/store` | The stores every screen goes through to read and change data |
| `data/sync` | Sync with the server, the account, the shared timer's server calls, the edit clock |
| `data/routing` | Finding addresses and ordering stops (OpenRouteService) |

Tests are in `app/src/test` (JVM) and `app/src/androidTest` (on a device); see
[Testing](#testing). The server is in `server/`.

## How the app works

### Screens

One activity (`MainActivity`) with Navigation Compose and type-safe routes. The Timer is the
start destination and stays at the bottom of the back stack; History, Jobs, Route and
Settings open on top of it.

Each screen has a `ViewModel` that holds its state and does its work, and a composable that
draws it and keeps only which dialog or menu is open:

| Screen | ViewModel | State |
|---|---|---|
| Timer | `TimerViewModel` | `TimerState.kt`, `RunInputs.kt` |
| History | `HistoryViewModel` | `HistoryState.kt`, `HistoryEntry.kt` |
| Jobs | `JobsViewModel` | `JobsState.kt` |
| Route | `RouteViewModel` | `RouteState.kt` |
| Settings | `SettingsViewModel` | `SettingsUiState` |

Each `ViewModel` belongs to its screen's back stack entry and keeps what's typed in a
`SavedStateHandle`, so it survives rotation and Android killing the app. The Timer's stays
while other screens are open, because the Timer entry stays at the bottom of the stack, so
what's been entered isn't lost by visiting History.

### Data access: the stores

Screens never use DAOs directly. They go through the objects in `data/store` (`JobStore`,
`RunStore`, `VisitStore`, `PersonStore`, `TypeStore`, `SavedCrewStore`, `JobNoteStore`,
`GeoStore`). A store:

- reads as a `Flow` that updates by itself when the data changes;
- writes inside a transaction, stamps `editedAt` from `EditClock` and sets `dirty`, so the
  change is sent at the next sync;
- runs its writes in the app-wide scope (`outlivingCaller`), so a save finishes even if the
  screen that started it closes first. A toast for a save uses `saveThenToast` for the same
  reason.

Settings that stay on each phone (alerts, intervals, the routing key, the shop address, the
last crew picked) are in SharedPreferences, each behind a small object such as
`IntervalSettings`, `AlertSettings`, `RoutingSettings` and `ShopSettings`.

### The timer service

`timer/TimerService.kt` is a foreground service that does the timing, so a run keeps going
with the screen off, the phone locked or the app closed. It:

- counts down from the estimate (or up, in stopwatch mode) and sounds each alert at its mark
  (`Alerts`, on the alarm stream so it's heard with the media volume down);
- shows a notification with the time and Pause or Resume;
- takes actions as intents: start, pause, resume, re-estimate (`ACTION_RETIME`), finish,
  cancel, join a crew's timer, keep separate, and restore;
- saves where its clock is (`ActiveRun`) so a run interrupted by Android killing the app is
  picked up again, either by the service restarting (`ACTION_RESTORE`) or by the Timer screen
  offering it.

The marks come from the estimate and the interval settings (`timer/Intervals.kt`,
`timer/Plan.kt`): by default four evenly spaced alerts over the whole estimate, or separate
intervals for interior and exterior work. Each mark also shows how many windows should be
done by then.

### The estimate

`totalMillis` and `interiorMillis` in `timer/Plan.kt`:

- A window type has an interior and an exterior pace (windows per hour). Standard is the
  reference type.
- A person's paces are their paces on Standard windows; for another type they're scaled by
  that type's pace relative to Standard. A person can also have their own pace for a type.
- The crew's pace for a type is the sum of its people's scaled paces.
- When people arrive late, leave early or step away (`timer/Availability.kt`), the estimate is
  the time until the crew's combined work is done, with each person only working while
  they're there.
- Interior work is done first; the interior part of the estimate is the time until it's done.

`data/RunStats.kt` works out History's averages and paces; a sweeping visit is left out of
the on-site pace.

## The database

Room, in `data/db/AppDatabase.kt`, at **version 15**. Schemas for every version are in
`app/schemas/`, generated by the build: never edit them by hand.

| Table | Holds |
|---|---|
| `jobs` | Saved jobs: name, counts, breakdown, address, kind (standard or construction), linked job |
| `runs`, `run_crew` | Finished runs, and who worked each with their counts and times |
| `visits`, `visit_people` | Time on site, and who was there |
| `window_types` | Window types and their paces; one is Standard |
| `people` | People and their paces, the owner ("Me"), the linked server account |
| `crews`, `crew_members` | Saved crews |
| `job_notes` | Notes and reminders for a job |
| `places` | Where addresses are on the map (a cache, never shared) |
| `sync_state` | How far this phone has pulled each server collection |

### Ids and shared columns

- Every shared table's id is 15 lowercase letters and digits, made on the phone
  (`data/db/Ids.kt`), the format the server uses, so a record has the same id everywhere.
- Shared tables have `editedAt` (when the change was made, in server time), `deleted` (a
  delete is a flag, so it reaches other phones) and `dirty` (needs sending). Lists filter out
  deleted rows; lookups by id don't, so history still shows a deleted person's name.
- The child tables (`run_crew`, `visit_people`, `crew_members`) have none of these: they're
  sent and received inside their parent.
- Names of jobs, people, window types and crews are unique among records that aren't
  deleted. The stores check this; there's no unique index, so a deleted name can be used
  again.
- Runs and visits link to a job by id, and keep the job's name at the time for a job that
  was never saved or was deleted. A run saved under a name with no job is linked when a job
  with that name is saved.

### Upgrades

| Version | Change | How |
|---|---|---|
| 1–6, 7–11 | Earlier features | Room's automatic upgrades |
| 6 → 7 | The `places` table | `MIGRATION_6_7` |
| 11 → 12 | Lists of people moved into their own tables | `Migration11To12.kt` |
| 12 → 13 | `visits.sweeping` (sweeping visits) | automatic |
| 13 → 14 | Text ids everywhere, `editedAt`, `deleted` and `dirty`, runs and visits linked to jobs by id | `Migration13To14.kt`, `IdRewrite.kt` |
| 14 → 15 | `sync_state`; child tables no longer need the person to exist yet | automatic |

The 13 → 14 upgrade also rewrites settings that hold ids (the last crew picked, the run in
progress). The app runs any pending upgrade before reading them
(`AppDatabase.upgradeBeforeReadingSettings`, from `MainActivity` and when the service restores
a run). A rewrite repeated after an interrupted upgrade loses nothing.

To change the database: change the entities and bump `VERSION` in the same edit, before
building, so the previous schema file isn't overwritten; add the upgrade; add a case to
`DatabaseUpgradeTest`. Before shipping an upgrade, run it on a copy of real phone data (see
[Testing with real data](#testing-with-real-data)).

## Sync

Phones share their data through a PocketBase server the crew runs themselves. Room stays
the main copy on each phone: the app works fully offline and syncs in the background.
The reasons behind the design are in [sync decisions](sync-decisions.md).

### What's shared

Jobs, runs, visits, people, window types, crews and job notes. Not shared: settings (alerts,
intervals, routing key, shop address, History filters, the last crew picked) and `places`.

### When it runs

`data/sync/Sync.kt` runs syncs through WorkManager, one at a time:

- a few seconds after a change on this phone, once there's a network;
- when the app comes to the front;
- every 15 minutes as a backstop.

### One sync (`SyncEngine`)

1. **Check the account.** Read the account's own user record (a bad token reads as a guest,
   who sees nothing, rather than failing). Refresh the token only when it has under 3 days
   left: refreshes count against the server's sign-in limit. A 401 stops syncing and Settings
   asks to sign in again.
2. **Push.** Send dirty rows, parents before children (people, window types, jobs, notes,
   visits, runs, crews), up to 50 records per batch request. A run's crew, a visit's people
   and a crew's members go inside their parent as JSON (`SyncJson`). After a batch, `dirty`
   is cleared only if the row hasn't changed since it was sent.
3. **Pull.** For each collection, read records updated since the cursor in `sync_state`, in
   pages, starting a few seconds early to catch writes that were finishing. Apply each by id
   in a transaction: a local row that's dirty and newer is kept (it will be pushed); anything
   else is overwritten with its children.
4. **The owner.** Make sure this phone's own person is the one linked to the account.

### The latest edit wins

Each change carries `editedAt`: when it was made, by `EditClock` (the phone's clock plus its
measured offset from the server's `/api/time`). The server refuses a write older than what it
holds (409), and the phone drops its change; the pull brings the newer one. So a phone that
was offline all morning can't overwrite newer edits when it reconnects.

### Name clashes

When a push is refused because the name is taken (two phones added "Smith" offline, or a
phone with its own data joins a crew), the phone adopts the server's record, points its own
runs, visits, notes and crews at it, and marks its copy deleted (`SyncRules`, `IdRewrite`).
Merging a window type rewrites it inside counts and per-type paces; merging people keeps the
server's paces.

### Other refusals

A refusal other than a newer edit (a member changing someone else's paces) puts the
server's copy back on the phone and is listed in Settings until the next clean sync.

### The owner ("Me")

A phone that isn't signed in has an owner person, "Me". Once an admin links a person to the
account (the `user` field on the server's person record), the phone makes that person its
owner and merges the old "Me" into them. An unlinked "Me" isn't sent.

### Signing in

Settings → Sync takes one or more server addresses (one per route, such as a public hostname
and a Tailscale one), an email and a password. Sync tries the address that last worked first.
The token is kept in the app's private storage, encrypted with a key from the Android
Keystore. Signing out stops sync and keeps the phone's data. Cursors are cleared on sign-in
and sign-out, so a new account pulls everything.

### What a user may change

The server decides (`server/pb_hooks/lib/edits.js`); the app only hides controls the server
would refuse (`ui/settings/PaceRules.kt`):

- an admin can change anything;
- a member can change their own paces, not anyone else's, and not window types' paces;
- linking a person to an account, and deleting a person who has one, are admin-only.

## The crew's shared timer

When signed in, a run is shared with the crew's other phones through one `sessions` record on
the server. Each phone still times and sounds its own alerts, online or not; the server shares
the state, not the alerts.

### Pieces

| File | Does |
|---|---|
| `timer/SharedSession.kt` | The record, its clock in server time, actions (`SessionAction`) and how they apply to a newer copy, joining and leaving (`SessionMerge`) |
| `timer/SessionLink.kt` | Connects the service's run to the server: uploads it, sends what's done here, follows changes from other phones |
| `data/sync/SessionClient.kt` | The `sessions` calls |
| `data/sync/Realtime.kt` | PocketBase's realtime connection (server-sent events) |
| `ui/timer/SharedTimerSections.kt` | The join card, invite cards and the sharing line on the Timer screen |
| `timer/Invites.kt` | Invites to the crew's timer, both ways: the plan of who's invited (`InvitePlan`), what to send (`InviteRules`), waiting for an invited run in the service (`Invites.watch`), "Not me" |
| `data/sync/InviteClient.kt` | The `invites` calls |

### How it behaves

- **One timer per job, by name.** A phone that starts a job which already has a running
  timer is refused with that timer's id and joins it. A phone that typed the job's name
  without saving the job still meets the crew's timer.
- **Everything entered is shared:** counts, crew, arrival and leaving times, address, as well
  as the timing. The Timer screen follows other phones' changes.
- **Joining:** the Timer screen offers running timers (a card,
  checked every 10 seconds); joining starts the service from the shared record and adds this phone's person to the
  crew. Elapsed time comes from the record's start and pauses in server time, so a phone that
  joins late catches up.
- **Changes** (pause, resume, a new estimate, crew and counts, finish) are actions applied to
  the record. Every update sends the `version` it's based on; on a conflict (409) the phone
  reloads and applies the action again only if it still makes sense (pausing a paused timer
  does nothing).
- **Crew and count changes carry what they were made from**, and only their differences are
  applied to the latest copy: who was added or taken off the crew, the times of the people
  whose times changed, who has "times unknown" on, and the counts and address if they changed
  on that phone. So two phones changing the crew at once both keep their changes. The Timer
  screen sends its crew and times only to a run it started.
- **Finishing saves one run:** the run's id is the timer's id, and the finishing phone saves
  the run and the finish in one request. The other phones stop and get the run at the next
  sync. If two finish at once, the second finds it finished and sends its run with the sync.
- **Discarding:** the person who started the timer, or an admin, cancels it for everyone;
  anyone else just leaves it.
- **Started with no server:** the phone times on its own. When the server is back it uploads
  the timer; if the job already has one, it joins it automatically, with its own start time
  and its offline pauses as time away. **Keep separate** (screen or notification) splits it
  back out as its own run.
- **Following:** while a timer is going, the service holds a realtime connection, and polls
  every 5 seconds when it drops. It works with the phone locked. Cloudflare cuts a quiet
  connection after about 125 seconds; the app reconnects 5 seconds later and reads the latest
  copy, so nothing is missed.
- **Left behind:** a timer started over a day ago is treated as abandoned (a phone that died
  mid-run): starting its job again cancels it, and the join card doesn't offer it.
- **Pending ends:** a finish, cancel or leave that couldn't reach the server is sent at the
  next sync.
- **Invites:** picking someone linked to another account on the crew before Start invites
  them (an `invites` record); unpicking withdraws it. The phone keeps a plan of who should
  be invited (`InvitePlan`, in preferences) and brings the server in line with it
  (`Invites.reconcile`, from `InviteRules.changes`) after each change, every 10 seconds
  while the Timer screen is open, and at each sync. Start marks the invites started, with the
  shared timer's id, for everyone with an account on the crew; the run ending closes them.
  The invited phone looks for invites to its account in the same places. While there's one,
  the timer service runs in the foreground, waiting (`ACTION_WAIT`, `Invites.watch`: a
  realtime subscription to `invites/*` and a poll every 15 seconds). When the run starts it
  joins only if this phone's person is onsite: on the job's open visit, which members with
  the app mark themselves (a phone's arrival and crew chips leave other members' people off
  a visit, and **Mark arrival** on a visit marked elsewhere adds this phone's person). Not
  onsite, or timing another job, it asks instead (`InviteRules.arrival`), and marks the
  person as joining later (`SessionAction.JoiningLater`) so the estimate leaves them out;
  joining later sets their start (`SessionMerge.join`). Once arrived, Start reads Join. Android 12 and later don't let a
  sync start that service from the background, so there the sync posts a notification to tap.
  "Not me" declines: the sender takes them off the crew before Start; after, the invited
  phone leaves (`ACTION_LEAVE`) or takes its person off the crew itself. Invites and
  untouched plans are forgotten after 12 hours.
- **Clock offset:** measured with `/api/time` (several samples, keeping the shortest round
  trip), again on reconnect and every 10 minutes.

### The `sessions` record

`jobId`, `jobName`, `startedBy`; `status` (running, paused, finished, cancelled); `active`
(the job's key while running or paused, otherwise empty, with a unique index so there's one
per job); `startedAtServer`, `pausedAtServer`, `pausedTotalMs`; `totalMs`, `interiorMs`,
`stopwatch`; `plan` (the interval settings, so every phone builds the same marks); the shared
inputs; `version`. Only `startedBy` or an admin can cancel (`server/pb_hooks/lib/sessions.js`).

### The `invites` record

`from` (set by the server), `to`, `person` (linked to `to`, checked by the server),
`jobName`, `sessionId` (once started), `status` (waiting, started, declined, closed). Only
`from` and `to` can see it. The sender changes everything but who it's for; the person
invited can only decline; nobody deletes one (`server/pb_hooks/lib/invites.js`).

## The server

PocketBase 0.40.6 in Docker, in `server/`. Collections and rules are migration files
(`server/pb_migrations/`), and the rules a migration can't express are hooks
(`server/pb_hooks/`): the newer-edit check, field-level pace permissions, the timer's versions
and cancel rule, server time, and settings applied from the environment. It runs behind any
reverse proxy (a Cloudflare Tunnel, Nginx Proxy Manager, Caddy), with HTTPS on every route.
Setup, accounts, backups and upgrades are in [`server/README.md`](../server/README.md).

## Testing

| What | Where | Run |
|---|---|---|
| Unit tests (JVM): estimates, stats, history, breakdowns, crews, routing, view state, sync rules, the shared timer's merges | `app/src/test` | `./gradlew :app:testDebugUnitTest` |
| Database upgrades, every version | `DatabaseUpgradeTest` | `./gradlew :app:connectedDebugAndroidTest` |
| Server rules | `server/tests/test_server.py` | `server/tests/run.sh` |
| The app's sync against a real server | `SyncServerTest`, `SessionServerTest` | `server/tests/app-sync.sh` |
| The shared timer between two devices | `TwoDeviceTest` | `server/tests/two-device.sh <phone serial>` |
| A first sign-in with real data | `ExistingDataSyncTest` | see below |
| The dev tunnel | `server/tests/tunnel_check.py` | see `server/README.md` |
| Lint | | `./gradlew :app:lintDebug` |

### The emulator

On-device tests use an Android 17 emulator. A test run on Android 17 can only reach the
loopback, so the test scripts run PocketBase inside the emulator, or reach a server on this
computer through `adb reverse`. Run instrumented tests on the emulator only
(`ANDROID_SERIAL=emulator-5554`), so they don't land on a plugged-in phone.

### Two devices

`server/tests/two-device.sh <phone serial>` runs the shared timer between the emulator (an
admin) and a real phone (a member) against a throwaway server: joining, pause and resume both
ways, a new estimate, finishing with one run, discarding, an offline start, sync of new
records, pause and resume from the locked phone's notification, and both phones finishing at
once. It refuses a phone that already has the app, and removes the app afterwards. With
`--dev` it uses the dev server, `--member-url https://…` sends the phone through the dev
tunnel, and `--quiet 200` adds a step that checks a change still arrives after a long quiet
spell. After every run it prints the server's refusals.

### Testing with real data

`ExistingDataSyncTest` signs in and syncs whatever data a device already has, and reports
the counts. To check an upgrade and a first sync with real data: put a copy of a phone's app
data on a test device before the app first opens, run this test against a dev server, then
compare the counts on the device, the server and a second, empty device. Keep such copies
private, and never commit them.

### The dev server

`server/scripts/dev.sh up` runs the production image on this computer, with its own data and
random dev passwords; `up tunnel` adds a dev Cloudflare Tunnel. See "Dev server" in
`server/README.md`.

### The hands-on check

What automated tests can't see (the screens, real loss of signal, a person's tap on a locked
phone, alerts sounding together) is in [the two-device check](device-check.md).

## Conventions

- **Branches:** work goes straight to `master`, apart from larger pieces of work agreed to
  have their own branch.
- **Comments** explain what something is for and why, in plain words. Every class, object
  and function that isn't private has a KDoc, as do DAO queries; keep it that way.
- **User-facing text** is plain and short, says what happened and what to do, and uses
  "you".
- **Never hard-delete** from shared tables, never edit `app/schemas/*.json` by hand, and
  never put a secret (tokens, keys) in the repo.
