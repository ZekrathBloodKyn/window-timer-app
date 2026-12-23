# Two-device check: the crew's shared timer

The last check for the crew's shared timer, about 15 minutes. Two phones, each with the `sync`
build, signed in to the real server as different accounts:

- **A**: your own phone (the Samsung), signed in as the admin.
- **B**: a second phone (the Moto), signed in as a member.

`server/tests/two-device.sh` already proves the shared timer itself works between two
devices: joining, pausing and resuming both ways, new estimates, one run when both finish,
leaving versus discarding, an offline start joining automatically, and new people and jobs
arriving by sync. It does that from underneath the screens, against a throwaway server, on
an emulator and the Moto. This check is only what it can't see:

- the screens and buttons;
- the real server, through the tunnel, and real loss of signal;
- a person's tap on a locked phone, and the Samsung's own battery rules;
- the alerts sounding together;
- the member changing someone's arrival or leaving time (tested in the code, not on phones).

## Before you start

- [ ] The server is up over HTTPS (`server/README.md`), with two accounts: an admin and a
      member.
- [ ] In the dashboard, each account is linked to its person (**people → user**).
- [ ] Each phone has the `sync` build. It moves the phone to database v15 for good (your
      data's upgrade was checked on the Moto with a copy of it), and once signed in, its
      jobs, runs and people go to the server.
- [ ] On each phone: **Settings → Sync**, the server address(es), email and password,
      then **Sync now**. Both show "Last synced" with no error.
- [ ] Notifications allowed on both. Sound on for the alerts.
- [ ] A test job saved on A with a few windows (call it **Check Job**), synced to B.

Write down anything odd with the time it happened, so it can be matched to the phone's log
(tag `SessionLink`) and the server's **Logs**.

## 1. The screens: start and join

- [ ] A: on the Timer screen, pick **Check Job**, put A's person on the crew, **Start**.
      Under the clock: "Shared with the crew's phones" within a few seconds.
- [ ] B: open the Timer screen. Within about 10 seconds a card shows "Crew timer: Check Job ·
      Started by …". Tap **Join**.
- [ ] B's screen shows the same job, counts and crew as A, with B's person added. A's crew
      shows B's person too.

## 2. Changes made on the screens

- [ ] A: **Edit planned windows**, change a count. B's estimate and marks change to match.
- [ ] B: mark someone as arriving or leaving at a time. A shows it and re-estimates the same
      way. (Not yet done on phones by the automated test.)

## 3. Locked phones, and the alerts

- [ ] Lock **A** (the Samsung). On B, **Pause**. Within a few seconds A's notification says
      "Paused".
- [ ] A, still locked: tap **Resume** on the notification. Note whether the Samsung asks you
      to unlock first. B resumes within a few seconds.
- [ ] Leave both locked across a mark: both sound it at the same moment (give or take a
      second).
- [ ] Leave A locked for 10 minutes or more, untouched, with the timer running. Then pause on
      B: A's notification still follows within a few seconds. (The Samsung's battery rules,
      and the live connection sitting idle behind Cloudflare.)

## 4. Ending, on the screens

- [ ] **Finish** on both, as close together as you can. Both stop. On each phone,
      **History** shows **one** run for Check Job with the whole crew (B may need **Settings
      → Sync now**).
- [ ] A starts Check Job again; B joins. B: **Cancel**, and check it offers to leave, not to
      discard for everyone. B stops; A keeps running.
- [ ] B joins again. A: **Cancel → Discard**. Both stop; nothing is recorded.

## 5. Real loss of signal

- [ ] B: turn on airplane mode. Start Check Job on B. Under the clock: "Not shared yet:
      can't reach the server".
- [ ] A (online): start Check Job.
- [ ] B: turn airplane mode off. Within about 15 seconds B says "Joined the crew's timer…"
      and shows A's timer, with B's person added to the crew.
- [ ] B: **Keep separate** on the screen. B times on its own again, from its own start; A
      shows B's person gone from the crew.
- [ ] Finish both: two runs, one from each phone.

## Results

Record pass or fail for each section, and anything odd with its time.
