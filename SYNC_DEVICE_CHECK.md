# Two-device check: the crew's shared timer

The last check for SYNC_PLAN step 4. Two phones, called **A** and **B** below, each with
the `sync` build, signed in to the server as different accounts.

`server/tests/two-device.sh` already runs most of these steps automatically, against a
throwaway server. This check is for what it can't see: the real server and network, the
screens, and the alerts sounding together.

## Before you start

- [ ] The server is up over HTTPS (`server/README.md`), with two accounts: **A** an admin,
      **B** a member.
- [ ] In the dashboard, each account is linked to its person (**people → user**).
- [ ] Each phone has the `sync` build. It moves the phone to database v15 for good, and once
      signed in, its jobs, runs and people go to the server.
- [ ] On each phone: **Settings → Sync**, the server address(es), email and password,
      then **Sync now**. Both show "Last synced" with no error.
- [ ] Notifications allowed on both. Sound on for the alerts.
- [ ] A test job saved on A with a few windows (call it **Check Job**), synced to B.

Write down anything odd with the time it happened, so it can be matched to the phone's log
(tag `SessionLink`).

## 1. Start on one, join on the other

- [ ] A: pick **Check Job**, crew A's person, **Start**. Under the clock: "Shared with the
      crew's phones" within a few seconds.
- [ ] B: open the Timer screen. Within about 10 seconds a card shows "Crew timer: Check Job ·
      Started by …". Tap **Join**.
- [ ] B shows the same job, counts and crew as A, with B's person added.
- [ ] The two clocks agree to within a second. The alert marks are the same on both.

## 2. A locked phone follows

- [ ] Lock B.
- [ ] A: **Pause**. Within a few seconds B's notification says "Paused" (B's alerts don't
      sound while paused).
- [ ] B, still locked: tap **Resume** on the notification. A resumes within a few seconds.
- [ ] Leave both locked across a mark: both sound it at the same moment (give or take a
      second).

## 3. Changes reach the other phone

- [ ] A: **Edit planned windows**, change a count. B's estimate and marks change to match.
- [ ] B: mark someone as leaving or arriving. A shows it and re-estimates the same way.

## 4. Finish on both at once

- [ ] Tap **Finish** on both, confirm on both as close together as you can.
- [ ] Both timers stop. On each phone, **History** shows **one** run for Check Job, with the
      whole crew (B gets it at its next sync: **Settings → Sync now** if it isn't there).

## 5. Discarding

- [ ] A starts Check Job again; B joins.
- [ ] B (the member): **Cancel → Leave**. B stops; A keeps running.
- [ ] B joins again. A (the starter): **Cancel → Discard**. Both stop; nothing is recorded.

## 6. Started offline

- [ ] B: turn on airplane mode. Start Check Job on B. Under the clock: "Not shared yet:
      can't reach the server".
- [ ] A (online): start Check Job.
- [ ] B: turn airplane mode off. Within about 15 seconds B says "Joined the crew's timer…"
      and shows A's timer, with B's person added to the crew.
- [ ] B: **Keep separate** (on the screen or the notification). B times on its own again,
      from its own start; A shows B's person gone from the crew.
- [ ] Finish both: two runs, one from each phone.

## 7. Someone new

- [ ] On A, add a new person (**Settings → People**), put them on the crew, and **Start**.
- [ ] On B, **Join** straight away. The new person shows on B's crew within a few seconds,
      without tapping **Sync now**.

## Results

Record pass or fail for each section, and anything odd with its time.
