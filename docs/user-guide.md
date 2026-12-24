# Window Timer: user guide

Window Timer estimates how long a window cleaning job should take, times it with alerts along
the way, and keeps a history of every job so the estimates and paces stay honest. A crew can
share its data, and its timer, between phones.

- [The Timer screen](#the-timer-screen)
- [Timing a job](#timing-a-job)
- [The crew](#the-crew)
- [Visits](#visits)
- [Finishing](#finishing)
- [History](#history)
- [Jobs](#jobs)
- [Route](#route)
- [Settings](#settings)
- [Sharing with your crew](#sharing-with-your-crew)
- [The crew's shared timer](#the-crews-shared-timer)

## The Timer screen

The app opens on the Timer. From the top you can open **History**, **Jobs** and **Route**,
and Settings from the gear.

Before you start, fill in:

- **Job name.** Typing offers the jobs you've saved; picking one fills in its counts and
  address. Each saved job in the list has a button to delete it.
- **Address** (optional), used by Route.
- **Window counts:** interior and exterior for each window type. Standard is always there;
  **Add window type** adds rows for others (French, Construction…). **Count** opens a
  full-screen counter: tap or swipe right to add one, swipe left to take one off.
  **Clear counts** empties them.
- **Crew:** who's working (see [The crew](#the-crew)).
- **Countdown** or **Stopwatch.** A countdown runs down from the estimate with alerts; a
  stopwatch counts up, for jobs you don't want to estimate.

The estimate shows as you type: how long the job should take for this crew, and what it's
made of.

**Save job** keeps the name, counts and address for next time. Turn on **Construction job**
to save it as a construction job (see [Jobs](#jobs)).

## Timing a job

**Start** begins the run. The timer keeps going with the screen off, the phone locked, or
the app closed, and shows in a notification with **Pause** and **Resume**, so you can pause
without unlocking.

- **Alerts** sound at each mark: by default four, evenly spaced over the estimate. Each mark
  shows how many windows should be done by then. Alerts play on the alarm volume, so you
  hear them with media muted. Change them in [Settings](#settings).
- **Pause** and **Resume** stop and restart the clock. Time paused doesn't count.
- **Edit planned windows** changes the counts mid-job. Nothing changes until you save, so a
  stray tap can't shift the estimate.
- **Discard** throws the run away. Nothing is recorded.

If Android stops the app mid-run, the timer picks up where it was; if it can't, the Timer
offers the interrupted run when you next open it.

## The crew

The crew chips choose who's working. At least one person stays picked. A **saved crew**
(such as "Me + Sam") is one tap; when the people picked aren't a saved crew yet, **Save
crew** names them.

**During a run**, tap someone who isn't on the crew to add them, arriving now: for someone
who turns up late, or a crew member without the app, who can't join the shared timer
themselves. On a shared timer they're added on every phone. To change when they arrived, use
the pencil on their chip. Nobody can be taken off mid-run: set when they left instead, so
their work so far still counts. When the run ends, the crew goes back to who was picked when
it started (or, on a phone that joined, who was picked before it joined), so nobody who
joined or was added along the way stays picked for the next job.

The estimate adds up everyone's pace, so a bigger crew means a shorter estimate. Each
person's pace comes from Settings.

With two or more people, the pencil on a person's chip sets their times:

- **Arrives** and **Leaves:** when someone turns up late or leaves early. The estimate
  accounts for the time they're not there.
- **On site now** or **Joining later.**
- **Time away:** a stretch when they stepped away and came back.
- **Times unknown:** for when you don't know yet. It shows **Arrived now** and **Left now**
  buttons under the crew to tap when it happens, and **Back now** after time away.

## Visits

A visit is time spent on site, separate from the timer: when you arrived, when you left, and
who was there.

- **Mark arrival** when you get to a job, and **Mark departure** when you leave. Crew
  members with the app on their own phone aren't marked by yours: each marks their own
  arrival. When the crew already marked theirs, your Timer shows "Crew arrived" and **Mark
  arrival** adds you to that visit.
- **Sweeping visit:** turn it on before marking arrival (or any time before departure) for
  time spent sweeping rather than on windows. It's labelled in History and left out of the
  on-site pace.
- A run timed during a visit is kept with it.

## Finishing

**Finish job** asks **Were all the windows done?**

- **Yes** records the planned counts.
- **No** asks how many were done. With more than one person, the planned counts are first
  split between them by pace, and you adjust each person's.
- **Cancel** goes back to the timer.

The run is saved to History with the estimate, the actual time, the counts, and who did
what.

## History

Every run and visit, newest first.

- **Filters:** a date range (the last 30 days to begin with), jobs (pick any number), window types, and whose work
  (you to begin with, anyone, or everyone). The summary
  shows the averages for what's showing: average estimate and actual time, windows per day,
  pace per person, and on-site pace. Averages of time use only runs where every window was
  done.
- **Edit run** changes the name, actual time, planned windows, and who did how many of each
  type. **Edit visit** changes the times, the people, and whether it was sweeping.
- **Add past run** and **Add past visit** record jobs done without the timer.
- The filters and summary can be folded away, and stay that way.

## Jobs

Saved jobs, with search.

- **Edit job** changes the name, counts, address and kind. Renaming a job keeps its history.
- **Notes** are things to know about a job. A **reminder** pops up the next time the job is
  picked on the Timer: **Done** stops it, **Remind me next time** keeps it.
- **Construction jobs** can be **converted to standard** once the site is a home, and a job
  can be **linked** to another (a construction job and the home it became).
- **Delete** removes the job and its notes. Its runs stay in History.

## Route

The day's stops, in driving order, ready to open in Google Maps.

- **Add a job** from the list, by search. Up to 10 stops (Maps' limit).
- **Order stops automatically** (or **Order stops now**) puts them in the quickest driving
  order, starting from the shop and, optionally, **ending back at the shop**. This needs the
  shop address and an OpenRouteService key in Settings.
- **Open route in Maps** starts navigation. **Shop** navigates to the shop.
- If a stop lands in the wrong place, **Location** shows where the app thinks it is, and
  lets you search again or paste the exact spot from Google Maps (press and hold, then tap
  the numbers to copy them). The job's address isn't changed.
- **Clear route** empties the list.

## Settings

Everything is saved as you change it.

- **Sync:** sign in to share with your crew (see below).
- **Shop:** the address Route's Shop button goes to.
- **Routing:** the OpenRouteService key for ordering stops. Get a free one at
  openrouteservice.org.
- **Window types:** each type's interior and exterior pace (windows per hour). These are
  the expected paces.
- **People:** everyone who works jobs, each with their own paces on Standard windows (and
  on other types if they differ). "Me" is you.
- **Crews:** saved groups of people.
- **Alerts:** a sound file or generated beeps for each alert, with a test button.
  **Reset alerts to defaults** puts them back.
- **Intervals:** how many alerts over the estimate, or separate alerts for interior and
  exterior work (**Interior first**), and a repeating alert in stopwatch mode.

## Sharing with your crew

Phones can share their jobs, runs, visits, people, window types, crews and notes through a
server your crew runs (set up in [`server/README.md`](../server/README.md)). Each phone
keeps working on its own with no signal, and catches up when it's back.

**Signing in.** An admin creates your account. In Settings → Sync, enter the server
address (or several, one per way of reaching it), your email and password. The phone sends
its data and gets the crew's. If you and the crew both have a job, person or window type by
the same name, they're merged into one.

**What stays on your phone:** alerts, intervals, the routing key, the shop address, History
filters and the last crew picked.

**Who can change what.** An admin can change anything. Anyone else can change their own
paces but not other people's, and not the window types' paces. Controls you can't use are
locked. If a change is turned away by the server, Settings lists it.

**Sync** happens by itself a few seconds after a change, when you open the app, and every
15 minutes. **Sync now** runs one straight away. When two phones change the same thing, the
later change wins, even if it reaches the server second.

**Signing out** stops sharing and keeps your data on the phone.

## The crew's shared timer

When you're signed in, a run is shared with the crew's other phones on the same job.

- **Joining:** when someone has started a job, the Timer shows a card offering to **Join**
  it. You get their clock, counts and crew, and you're added to the crew.
- **Putting someone with the app on the crew before you start** tells their phone: it shows
  "Sam added you to Smith Home" and fills in the job. Unpicking them takes it back. Someone
  already on the crew when you start (for example, from the last run) is told at Start.
  - **Onsite** (they've marked their own arrival at the job): their phone joins by itself
    when you tap **Start**, even locked.
  - **Not onsite yet:** their phone asks instead, with **Join**, and they're left out of the
    estimate until they join. Once they mark their arrival, their **Start** button reads
    **Join**. They count from when they join.
  - With the app open, their phone shows it within seconds, then waits with a "Waiting for it
    to start" notification. With the app closed, it finds out within about 15 minutes (the
    regular sync): a notification to tap, or, on some phones, it starts waiting by itself.
  - Already timing **the same job**, the two become one timer as usual; timing **another
    job**, it asks instead: finish or discard that run to join.

  **Not me** (on the card or the notification) says they're not on this one: before Start,
  they come off your crew; after, their phone leaves the run, or, if it hadn't joined, they
  come off its crew. Invites are forgotten after 12 hours.
- **Everyone can** pause, resume, change the counts or crew, and finish. It reaches the
  other phones within moments, even locked.
- **Each phone sounds its own alerts**, so they keep going without signal.
- **Finishing** on any phone saves one run for the crew.
- **Discarding:** whoever started the timer (or an admin) stops it for everyone; anyone else
  just leaves it.
- **No signal at the start?** Your phone times on its own. When it's back, if the crew
  started the same job, your phone joins their timer automatically, with your own start
  time. **Keep separate** turns it back into a run of your own.
- A line on the Timer says whether this phone is sharing or timing on its own.
