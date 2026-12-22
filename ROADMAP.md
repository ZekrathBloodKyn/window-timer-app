# Code health roadmap

From the code health review on 2026-12-20. Work top to bottom: earlier items carry more
risk. Tick an item's box and add the commit when it's done; add new findings at the end
of the right section.

**State at the review:** builds clean, no compiler warnings, lint has 0 errors and 8
version-bump warnings, 64 unit tests passing, database at version 11.

---

## Do first

### 1. Recover a run that was interrupted
- [x] Done (commit: see "Recover a run that was interrupted" in git log)

Tested on a phone (2026-12-21): a killed process is restarted by Android within about
5 s and carries on; after a force stop the app asks to resume, counting the closed time
for a running run and none for a paused one.

**Problem:** A run in progress lives only in memory. `TimerService` keeps `running`,
`startRealtime`, `totalMs`, `paused`, `pausedElapsedMs`, `marks`, `stopwatch` and
`firedCount` as fields on its companion object (`timer/TimerService.kt:56-63`), and
`onStartCommand` returns `START_NOT_STICKY`. If Android kills the app mid-job, the run
is lost with no way back.

**Plan:**
- Save the run's state to SharedPreferences whenever it changes: start, pause, resume,
  plan edits, marks, finish and cancel. Use wall-clock times as well as
  `elapsedRealtime`, since the realtime clock restarts when the phone reboots.
- When the app opens and finds a saved run with no live service, offer to resume it or
  finish it as it stood.
- Clear the saved state on finish and cancel.

**Done when:** you can kill the app mid-run (`adb shell am kill`, or force stop) and
reopen it to the same elapsed time, plan and marks.

### 2. Test the database upgrades
- [x] Done (commit: see "Test the database upgrades" in git log)

`app/src/androidTest/.../DatabaseUpgradeTest.kt` upgrades every step on its own, carries
a version 1 job and run through to the newest version and reads them back with the app's
own code, and covers `MIGRATION_6_7` on a version 6 database without the places table.
It finds the newest version from the saved schemas, so a new version is covered as soon
as its schema is saved; only a hand-written step needs adding to its `MIGRATIONS`.
Passed on a phone on 2026-12-21, and fails as it should with the 6 to 7 step left out.

**Running it on a phone that has real data:** don't use `connectedAndroidTest`. It
uninstalls the app afterwards, which deletes its data. Instead:

```
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w -e class dev.wolsey.windowtimer.DatabaseUpgradeTest \
    dev.wolsey.windowtimer.test/androidx.test.runner.AndroidJUnitRunner
adb uninstall dev.wolsey.windowtimer.test
```

The test's databases have their own names and are deleted afterwards. Instrumenting
restarts the app's process, so don't run it during a real run.

**Problem:** Upgrades cover versions 1 to 11 (9 automatic steps plus `MIGRATION_6_7`
written by hand in `data/db/AppDatabase.kt`), but `app/src/androidTest` has no tests.
An upgrade that breaks crashes the app on start for anyone with existing data.

**Plan:**
- Add `androidx.room:room-testing` to `androidTestImplementation`, and the
  `app/schemas` folder to the androidTest assets.
- Write one test with `MigrationTestHelper` that creates a version 1 database, inserts a
  row in each table, upgrades step by step to the latest version, and checks the data
  survived.
- From then on, add each new version's step to this test when the version goes up.

**Done when:** the test passes on a device or emulator.

### 3. Decide what gets backed up
- [x] Done (commit: see "Keep the routing key and the run in progress out of backups" in git log)

Everything is backed up except `routing.xml` and `active_run.xml`, the same for cloud
backup and device transfer. The two route options live in `routing.xml` too, so they
go back to their defaults on a restored phone. `migration.xml` must stay in: without
it the old-data import would run again on top of the restored history.

Tested on the `wt_api37` emulator (Android 17, plain AOSP) on 2026-12-21 with the local
backup service: the backup held the database, `shop.xml` and `migration.xml`; a
reinstall restored the job, run and shop address, with no key, no offer to resume, and
no duplicated history. A throwaway build that kept `routing.xml` in the device-transfer
rules backed it up only in transfer mode, which shows each section is read.
`backup_rules.xml` (Android 11 and below) was not tested on a device.

**Testing it again:** `adb shell bmgr enable true`, open the app so it isn't in the
stopped state (a stopped app gets "Backup is not allowed"), then
`adb shell bmgr backupnow dev.wolsey.windowtimer`. Reinstalling restores it. For
device transfer first run
`adb shell settings put secure backup_local_transport_parameters is_device_transfer=true`.

**Problem:** `res/xml/backup_rules.xml` and `res/xml/data_extraction_rules.xml` are
still Android Studio's commented-out templates, with `allowBackup="true"`. So Android
backs up everything, including the OpenRouteService key, which is in the SharedPreferences
file written by `data/RoutingSettings.kt`.

**Plan:** Keep the database and settings in backups (so a new phone gets the history),
but leave out the preferences file that holds the key. Also leave out `active_run.xml`
(the run in progress, from #1), or a restored phone would offer to resume a run from the
old one. Write the rules in both files:
`backup_rules.xml` for Android 11 and below, `data_extraction_rules.xml` for 12 and up.

**Done when:** the rules are written on purpose, and `adb shell bmgr backupnow` followed
by a restore brings back the history but not the key.

### 3a. Move routing to the new HeiGIT address
- [x] Code changed (commit: see "Move routing to the new HeiGIT address" in git log)
- [x] Tried with a real key on the phone (2026-12-21: ordering stops worked)

**Problem:** Ordering stops failed with "The routing service had a problem (code 410)".
HeiGIT retired `api.openrouteservice.org` on 2026-11-24 in favour of `api.heigit.org`
([announcement](https://ask.openrouteservice.org/t/deprecating-api-openrouteservice-org-in-favour-of-api-heigit-org/7912)).
Existing keys work on the new address.

**Fix:** geocoding now calls `api.heigit.org/pelias/v1/search` and driving times
`api.heigit.org/openrouteservice/v2/matrix/driving-car`. Both were checked without a key
(they answer 401/403, where a made-up path gives 404). A 404 or 410 now says the service
has moved, and Settings points to account.heigit.org for keys.

---

## When next working in that area

### 4. Split the two biggest screens
- [x] History split (commit: see "Split the History screen into files" in git log): cards in `HistoryCards.kt`, filters in `HistoryFilters.kt`; `HistoryScreen.kt` is down to 380 lines
- [x] Timer split (commit: see "Split the Timer screen into sections" in git log): layout in `TimerSections.kt`, `TimerClock.kt` and `TimerDialogs.kt`; `TimerScreen.kt` keeps the state and the work, down to about 585 lines. Its 14 parameters and the state stay for the ViewModel step.

**Problem:** `ui/history/HistoryScreen.kt` is about 920 lines. `ui/timer/TimerScreen.kt`
is about 750 lines; its main composable takes 14 parameters and holds about 20 pieces of
state. Logic and UI are tangled together, so only the pure helper functions can be
unit-tested.

**Plan:**
- Cheap step: move History's cards (`RunCard`, `RunDetails`, `MultiRunVisitCard`,
  `VisitCard`, `SummaryCard`) and its filters (`JobFilter`, `TypeFilter`,
  `FilterDropdown`) into their own files. Do the same for the Timer screen's sections.
  The behavior stays the same.
- Bigger step, later: a ViewModel per screen holding the state and the database calls.
  (#7 was fixed separately, in the data layer: saves finish even when a ViewModel's
  scope ends, so ViewModels only need `viewModelScope` for screen work.)

**ViewModel step:**
- [x] Timer (commit addcbfc, 2026-12-21): `TimerViewModel` replaced the Timer inputs held
  in `MainActivity` (it now belongs to the Timer's back-stack entry); a `SavedStateHandle` keeps them if
  Android kills the app. The state is one `TimerUiState`, built by the pure
  `timerUiState()` (unit-tested in `TimerStateTest`). Checked on the emulator: inputs
  survive other screens, rotation and process death; start, pause, resume, finish, cancel,
  the interrupted-run prompt, saving and picking a job, and Settings changes to the alerts.
- [x] Navigation Compose (commit 419dd1f): type-safe routes. The Timer is the start
  destination and stays at the bottom of the back stack, so its ViewModel keeps the inputs
  while other screens are open; the other screens start fresh on each visit.
- [x] History (c3efa2e), Jobs (9a76581) and Route (b7ae75b): a ViewModel each, belonging to
  the screen's visit, with the state built by a pure function (`historyUiState`,
  `jobsUiState`, `routeUiState`) and unit-tested. Filters, searches and the route are kept
  over rotation and if Android kills the app.
- [x] Settings (commit: see "Move the Settings screen's state into a ViewModel"): one
  `SettingsViewModel`; the sections take values and callbacks. The add/edit dialogs that
  refuse a taken name share `NameCheckedEditor` (unit-tested).
- [x] Text fields (commit: see "Keep typed text in Compose state"): what's typed is held
  in Compose state in the ViewModels, not a `StateFlow`, so a field never reads back a
  stale value (dropped letters, a jumping cursor). Fast typing checked on the emulator.
- [x] Widgets (commit: see "Give the shared widgets their data from the ViewModels"): the
  job-name dropdown, job notes, saved-crew chips, History's add/edit dialogs, Route's
  location dialog and the alert editor no longer read or save data themselves; each
  screen's ViewModel supplies it. Only UI work is left in the screens: opening Maps or
  another app, and the keep-screen-on and permission requests.
- [x] Deprecations (commit: see "Use the state-based Slider"): the build's only
  deprecation warning was the value-based `Slider`, now replaced. The text fields aren't
  deprecated: Compose 1.13 deprecates the low-level value-based `BasicTextField`, but
  Material 3 1.5's `OutlinedTextField`, which every field here uses, isn't. Moving them to
  `TextFieldState` would be a big change for no fix, so not now; revisit if Material
  deprecates them.

### 5. Split the unit tests by area
- [x] Done (commit: see "Split the unit tests by area" in git log): `EstimateTest`, `BreakdownTest`, `CrewTest`, `StatsTest`, `HistoryTest` and `RoutingTest`, with shared fixtures in the `TestData` object. The same 64 tests run and pass.

**Problem:** All 64 tests are in `app/src/test/.../PlanAndBreakdownTest.kt`
(about 890 lines), and its name no longer fits what it covers.

**Plan:** Split it into files by area: plans and intervals, breakdowns and types, crews
and time away, stats, history entries and filters, routing. Move the shared helpers
(`day()` and the like) into a small test utilities file.

### 6. Keep the stored ID lists in check
- [x] Done (commit: see "Keep the lists of people in their own tables" in git log, database
  version 12): a run's crew is in `run_crew`, who was at a visit in `visit_people`, and a
  saved crew's members in `crew_members`, all linked to `people`. Deleting someone keeps
  their history (their rows keep the name and lose only the link) and takes them out of
  saved crews. The upgrade step (`MIGRATION_11_12`) keeps ids of people deleted before it
  as unlinked rows. Window-type counts stay as text: they keep the type's name, and types
  are rarely deleted. Checked with `DatabaseUpgradeTest` and by upgrading the emulator's
  data from version 11.

**Problem:** Some lists are stored as encoded text instead of in their own tables: visit
people as comma-separated IDs (`Visit.people`), and crews and breakdowns as JSON
(`Run.crew`, `Run.breakdown`). The database can't keep the IDs valid. A deleted
person's ID stays in old runs and visits, and every reader has to skip unknown IDs.

**Plan:** Fine at this size, so no change now. Revisit before building more features on
these fields, such as per-person reports. The fix then would be join tables
(`visit_people`, `run_crew`) with foreign keys, moving the data over in a migration.

### 7. Stop saves being lost when a screen closes
- [x] Done (commit: see "Let saves finish when their screen closes" in git log)

Done the data-layer way from Android's coroutine best practices: the 25 store functions
that write run in an app-wide scope on `WindowTimerApp`, through `outlivingCaller`, and the
caller waits for them. A closed screen only stops the waiting. Screens didn't change, and
reads still stop with their screen. New writes in a store should use `outlivingCaller` too.
A save that ends in a toast uses `saveThenToast` (in `ui/SaveThenToast.kt`), which runs both
in the app-wide scope, so the toast still shows after the screen closes.
Its other form picks the toast from the save's result, as the alert sound import does
(`AlertSettings.useSoundFile`, which copies the file and records its name in one step).

**Problem:** History and the dialogs save through `rememberCoroutineScope()`, for
example `scope.launch { RunStore.update(...) }`. Leaving the screen just as a save
starts can cancel it. Transactions mean nothing is left half-written, but the change can
be lost.

**Plan:** Run saves in an app-wide scope, such as a `CoroutineScope(SupervisorJob() +
Dispatchers.IO)` on an `Application` class, or in a ViewModel scope after #4.

---

## Before publishing or sharing APKs

### 8. Release build settings
- [ ] Done (commit: )

- `isMinifyEnabled = false` in `app/build.gradle.kts`: turn on shrinking and check that
  `proguard-rules.pro` keeps what Room and `org.json` need.
- `versionCode = 1`, `versionName = "1.0"`: raise them with every release.
- Set up release signing, with the keystore kept out of git.

### 9. Version bumps
- [x] Done (commits: 18568b4, 3063a2e, 332c51d)

Done 2026-12-21 in three steps, each built, unit-tested and linted on its own:
Gradle and the Android Gradle plugin; Kotlin 2.5.0 with KSP 2.3.16 (Room's generated
code and the saved schemas came out the same); then the libraries. Two changes were
needed beyond the version numbers:
- Compose 1.13 (BOM 2026.12.00) needs compileSdk 37.1 or later, so compileSdk is now
  37.2. targetSdk is still 37.
- Material 3 1.5 hides the old `ExposedDropdownMenu` member; `HistoryFilters.kt` and
  `JobNameField.kt` now import the extension version.

The upgrade test passed on the emulator (3 tests), and the job name, Jobs and Time frame
dropdowns were checked there. The serialization pin stays: Lifecycle 2.11.1 still brings
in 1.7.3. Lint now shows only that pin's warning.

Lint's 8 warnings at the review:

| What | From | To |
|---|---|---|
| Gradle | 9.9.0 | 9.9.4 |
| Android Gradle plugin | 9.1.1 | 9.5.3 |
| Kotlin Compose plugin | 2.4.21 | 2.5.0 |
| Compose BOM | 2026.09.00 | 2026.12.00 |
| core-ktx | 1.19.1 | 1.20.0 |
| lifecycle-runtime-ktx | 2.11.0 | 2.11.1 |
| activity-compose | 1.13.0 | 1.13.1 |
| org.json (tests) | 20260814 | 20261213 |

Do these in a commit of their own. Run the unit tests and the upgrade test from #2
afterwards. Kotlin 2.5 may need a matching KSP version.

Also check the `kotlinx-serialization-core` 1.8.1 pin added for #2 (lint suggests 1.13.0).
It's only there because Lifecycle 2.11.0 brings in 1.7.3 and Room's test library needs
1.8. Once the Lifecycle version brings in 1.8 or later itself
(`./gradlew :app:dependencyInsight --configuration debugRuntimeClasspath --dependency
kotlinx-serialization-core`), remove the pin from `app/build.gradle.kts` and
`libs.versions.toml`.
