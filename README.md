# Window Timer

An Android app for window cleaning crews. It estimates how long a job should take from the
window counts and each person's pace, times the job with alerts along the way, and keeps a
history of every job so the estimates stay honest. A crew can share its data, and its
timer, between phones through a server it runs itself.

## What it does

- **Estimates** from interior and exterior counts per window type, and the paces of whoever
  is on the crew, including people who arrive late or leave early.
- **Times** a job as a countdown or a stopwatch, with alerts that show how many windows
  should be done by each mark. It keeps going with the phone locked, and can be paused from
  the notification.
- **Records** runs and visits (time on site, including sweeping), with History filters,
  averages and paces per person.
- **Jobs** saved with their counts, address, notes and reminders.
- **Route:** the day's stops in driving order, opened in Google Maps.
- **Sharing (optional):** phones on a crew share their data and run one timer together. Each
  phone keeps working, and sounding its own alerts, with no signal.

## Building

Open the project in Android Studio, or run:

```sh
./gradlew :app:assembleDebug
```

It needs Android 8 or later on the phone. The server, if you want sharing, is in `server/`
and runs in Docker.

## Documentation

| Document | For |
|---|---|
| [User guide](docs/user-guide.md) | Using the app, every screen |
| [Developer guide](docs/developer-guide.md) | How the app is built: screens, data, the timer, sync, the shared timer, and testing |
| [Sync decisions](docs/sync-decisions.md) | Why sync and the shared timer are built the way they are |
| [Server](server/README.md) | Setting up, running, backing up and upgrading the server |
| [Two-device check](docs/device-check.md) | The hands-on check of the shared timer on two phones |
| [Roadmap](ROADMAP.md) | Code health work, done and still to do |

## Layout

```
app/                 the Android app
  src/main/java/dev/wolsey/windowtimer/
    ui/              screens (timer, history, jobs, route, settings)
    timer/           the timer service, alerts' marks, the shared timer
    data/            database, stores, sync, routing, estimates
  src/test/          JVM unit tests
  src/androidTest/   tests on a device or emulator
  schemas/           Room's schema for every database version
server/              PocketBase server, Docker files, migrations, hooks, tests
docs/                documentation
```
