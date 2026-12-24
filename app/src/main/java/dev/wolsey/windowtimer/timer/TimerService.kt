package dev.wolsey.windowtimer.timer

import dev.wolsey.windowtimer.data.db.AppDatabase
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import dev.wolsey.windowtimer.MainActivity
import dev.wolsey.windowtimer.alerts.AlertSettings
import dev.wolsey.windowtimer.alerts.Alerts
import dev.wolsey.windowtimer.data.Breakdown
import dev.wolsey.windowtimer.data.Crew
import dev.wolsey.windowtimer.data.db.Ids
import dev.wolsey.windowtimer.data.db.Run
import dev.wolsey.windowtimer.data.store.RunStore
import dev.wolsey.windowtimer.data.sync.EditClock
import dev.wolsey.windowtimer.data.sync.Sync
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Times the run in progress as a foreground service, so it keeps going with the screen off, the
 * phone locked or the app closed. Sounds the alerts, shows the notification with Pause and Resume,
 * saves where the clock is so a killed app can pick the run back up, and connects the run to the
 * crew's shared timer through [SessionLink]. The screen drives it with intents (the ACTION
 * constants).
 */
class TimerService : Service() {

    companion object {
        const val ACTION_START = "dev.wolsey.windowtimer.START"
        const val ACTION_FINISH = "dev.wolsey.windowtimer.FINISH"
        const val ACTION_CANCEL = "dev.wolsey.windowtimer.CANCEL"
        const val ACTION_PAUSE = "dev.wolsey.windowtimer.PAUSE"
        const val ACTION_RESUME = "dev.wolsey.windowtimer.RESUME"
        const val ACTION_RETIME = "dev.wolsey.windowtimer.RETIME"
        /** Picks up the run saved in [ActiveRun], after Android killed the app mid-run. */
        const val ACTION_RESTORE = "dev.wolsey.windowtimer.RESTORE"
        /** Joins a crew's shared timer ([EXTRA_SESSION]) that's already running. */
        const val ACTION_JOIN = "dev.wolsey.windowtimer.JOIN"
        /** Splits this phone's timer back out of one it joined automatically. */
        const val ACTION_SEPARATE = "dev.wolsey.windowtimer.SEPARATE"
        /** Waits for runs this phone's person is invited to, and joins each when it starts ([Invites]). */
        const val ACTION_WAIT = "dev.wolsey.windowtimer.WAIT"
        /** Leaves the crew's timer without recording anything: "Not me" after joining from an invite. */
        const val ACTION_LEAVE = "dev.wolsey.windowtimer.LEAVE"
        const val EXTRA_SESSION = "session"
        const val EXTRA_TOTAL_MS = "total_ms"
        const val EXTRA_JOB_NAME = "job_name"
        const val EXTRA_INTERIOR = "interior"
        const val EXTRA_EXTERIOR = "exterior"
        const val EXTRA_ACTUAL_MS = "actual_ms"
        const val EXTRA_DONE_INTERIOR = "done_interior"
        const val EXTRA_DONE_EXTERIOR = "done_exterior"
        const val EXTRA_BREAKDOWN = "breakdown"
        const val EXTRA_DONE_BREAKDOWN = "done_breakdown"
        const val EXTRA_DONE_CREW = "done_crew"
        const val EXTRA_INTERIOR_MS = "interior_ms"
        const val EXTRA_STOPWATCH = "stopwatch"

        private const val CHANNEL_ID = "timer"
        private const val NOTIFICATION_ID = 1
        private const val ENDED_NOTIFICATION_ID = 2
        private const val ASK_NOTIFICATION_ID = 3
        private const val MAX_RUN_MS = 6 * 3_600_000L        // wake lock safety limit
        private const val MIN_RECORD_MS = 5_000L              // ignore runs shorter than this
        private const val OVERTIME_UPDATE_MS = 30_000L
        /** A shared timer this far from this phone's clock is followed; less is left alone. */
        private const val DRIFT_MS = 1_500L

        // Read by the UI to draw the countdown and checklist.
        @Volatile var running = false
        @Volatile var startRealtime = 0L
        @Volatile var totalMs = 0L
        @Volatile var firedCount = 0
        @Volatile var paused = false
        @Volatile private var pausedElapsedMs = 0L
        @Volatile var marks: List<Mark> = emptyList()
        @Volatile var stopwatch = false
        /** Waiting for a run this phone's person is invited to (see [ACTION_WAIT]). */
        @Volatile var waiting = false

        fun elapsedMs(): Long = when {
            !running -> 0L
            paused -> pausedElapsedMs
            else -> SystemClock.elapsedRealtime() - startRealtime
        }

        /** Clears the checklist marks; ignored while a run is in progress. */
        fun resetFired() {
            if (!running) firedCount = 0
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var finishing = false   // true while a Finish is being saved
    private var wakeLock: PowerManager.WakeLock? = null

    // Details of the current run, saved to history on Finish.
    private var jobName = ""
    private var plannedBreakdown = ""
    private var interiorCount = 0
    private var exteriorCount = 0
    private var startedAt = 0L
    private var stopwatchEveryMs = 0L   // 0 = no repeating alert
    private var interiorMsPlanned = 0L

    /** While [waiting]: the invite waited for, for its notification. */
    private var waitingFor: Invites.Incoming? = null

    /** What [Invites.watch] has the service do. */
    private val invites = object : Invites.Host {
        override fun waitingFor(invite: Invites.Incoming) {
            if (waitingFor == invite) return
            waitingFor = invite
            if (!running) notifications().notify(NOTIFICATION_ID, waitingNotification(invite))
        }

        override fun join(session: SharedSession, invite: Invites.Incoming) {
            if (running) return
            follow(session, false)
            if (running) {
                SessionLink.join(this@TimerService, session, shared)
                notifications().notify(NOTIFICATION_ID, buildNotification("Joined: ${Invites.title(invite)}"))
            }
        }

        override fun ask(invite: Invites.Incoming, busy: Boolean) {
            Invites.createChannel(this@TimerService)
            notifications().notify(
                ASK_NOTIFICATION_ID,
                Notification.Builder(this@TimerService, Invites.CHANNEL)
                    .setContentTitle(Invites.title(invite))
                    .setContentText(
                        if (busy) "Finish or discard the run on this phone to join it."
                        else "Mark your arrival at the job, then tap Join."
                    )
                    .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                    .setContentIntent(Invites.openApp(this@TimerService))
                    .setAutoCancel(true)
                    .addAction(
                        Notification.Action.Builder(null, "Not me", Invites.notMeIntent(this@TimerService, invite.invite.id)).build()
                    )
                    .build()
            )
        }

        override fun done() {
            if (!waiting) return
            waiting = false
            waitingFor = null
            if (!running) {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    /** Other phones' changes to the crew's shared timer (see SessionLink). */
    private val shared = object : SessionLink.Listener {
        override fun onShared(session: SharedSession, joined: Boolean) = follow(session, joined)
        override fun onEnded(session: SharedSession) = endedElsewhere(session)
    }

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Window timer", NotificationManager.IMPORTANCE_LOW)
        )
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                if (!running) plannedBreakdown = intent.getStringExtra(EXTRA_BREAKDOWN).orEmpty()
                start(
                    total = intent.getLongExtra(EXTRA_TOTAL_MS, 0L),
                    interiorMs = intent.getLongExtra(EXTRA_INTERIOR_MS, 0L),
                    name = intent.getStringExtra(EXTRA_JOB_NAME).orEmpty(),
                    interior = intent.getIntExtra(EXTRA_INTERIOR, 0),
                    exterior = intent.getIntExtra(EXTRA_EXTERIOR, 0),
                    stopwatchMode = intent.getBooleanExtra(EXTRA_STOPWATCH, false)
                )
            }
            // No intent: Android restarted the service after killing it mid-run.
            ACTION_RESTORE, null -> if (!restore() && !waiting) stopSelf(startId)
            ACTION_WAIT -> if (!waiting) {
                if (!running) {
                    try {
                        startForeground(NOTIFICATION_ID, waitingNotification(null))
                    } catch (e: Exception) {
                        Log.w("TimerService", "Couldn't wait for the crew's run", e)
                        stopSelf(startId)
                        return START_NOT_STICKY
                    }
                }
                waiting = true
                scope.launch { Invites.watch(this@TimerService, invites) }
            }
            ACTION_LEAVE -> if (running && !finishing) {
                SessionLink.leave(this)
                stop()
            }
            ACTION_JOIN -> SharedSession.decode(intent.getStringExtra(EXTRA_SESSION))?.let { s ->
                if (!running) {
                    follow(s, false)
                    if (running) SessionLink.join(this, s, shared)
                }
            }
            ACTION_SEPARATE -> SessionLink.separate(this)?.let {
                follow(it, false)
                // Without the "Keep separate" button now.
                getSystemService(NotificationManager::class.java).notify(
                    NOTIFICATION_ID,
                    buildNotification(if (paused) "Paused" else if (stopwatch) "Stopwatch running" else "Timer running")
                )
            }
            ACTION_FINISH -> finish(intent)
            ACTION_CANCEL -> {
                SessionLink.cancel(this)
                stop()
            }
            ACTION_PAUSE -> if (pause()) SessionLink.act(this, SessionAction.Pause(EditClock.now()))
            ACTION_RESUME -> if (resume()) SessionLink.act(this, SessionAction.Resume(EditClock.now()))
            ACTION_RETIME -> {
                // Planned counts edited mid-run come with the re-time; they're what gets
                // recorded as planned when the run is finished.
                if (running && intent.hasExtra(EXTRA_BREAKDOWN)) {
                    plannedBreakdown = intent.getStringExtra(EXTRA_BREAKDOWN).orEmpty()
                    interiorCount = intent.getIntExtra(EXTRA_INTERIOR, interiorCount)
                    exteriorCount = intent.getIntExtra(EXTRA_EXTERIOR, exteriorCount)
                }
                val total = intent.getLongExtra(EXTRA_TOTAL_MS, 0L)
                val interior = intent.getLongExtra(EXTRA_INTERIOR_MS, 0L)
                retime(total, interior)
                persist()
                if (running && !stopwatch && total > 0) SessionLink.act(this, SessionAction.Retime(total, interior))
            }
        }
        // While a run is going, ask Android to restart the service if it has to kill it.
        return if (running) START_STICKY else START_NOT_STICKY
    }

    private fun start(
        total: Long, interiorMs: Long, name: String, interior: Int, exterior: Int,
        stopwatchMode: Boolean
    ) {
        if (running || (total <= 0 && !stopwatchMode)) return

        handler.removeCallbacksAndMessages(null)
        stopwatch = stopwatchMode
        totalMs = if (stopwatchMode) 0L else total
        // Fixed for the whole run, so changing settings mid-run can't shift the alerts.
        val plan = IntervalSettings.load(this)
        marks = if (stopwatchMode) emptyList() else buildMarks(total, interiorMs, plan)
        interiorMsPlanned = interiorMs
        stopwatchEveryMs =
            if (stopwatchMode && plan.stopwatchAlerts) plan.stopwatchMinutes * 60_000L else 0L
        jobName = name
        interiorCount = interior
        exteriorCount = exterior
        startedAt = System.currentTimeMillis()
        startRealtime = SystemClock.elapsedRealtime()
        firedCount = 0
        running = true
        paused = false
        finishing = false

        holdWakeLock()

        startForeground(
            NOTIFICATION_ID,
            buildNotification(if (stopwatchMode) "Stopwatch running" else "Timer running")
        )

        marks.forEachIndexed { index, mark ->
            handler.postDelayed({ fire(index) }, mark.timeMs)
        }

        if (stopwatchMode) {
            handler.postDelayed(stopwatchTick, OVERTIME_UPDATE_MS)
            scheduleStopwatchAlert(0L)
        }
        persist()

        // Shared with the crew once the server can be reached; the inputs follow from the screen.
        SessionLink.begin(
            this,
            SharedSession(
                id = Ids.new(),
                jobId = "",
                jobName = name,
                status = SessionStatus.RUNNING,
                startedAtServer = EditClock.now(),
                totalMs = totalMs,
                interiorMs = interiorMs,
                stopwatch = stopwatchMode,
                plan = plan,
                stopwatchEveryMs = stopwatchEveryMs,
                inputs = SessionInputs(breakdown = plannedBreakdown)
            ),
            shared
        )
    }

    /**
     * Follows the crew's shared timer [s]: starts timing it if nothing is running here, or
     * moves this run to match it. Alerts whose time has passed count as done without
     * sounding. [joined]: this phone just joined it automatically, so the notification offers
     * to keep this phone's timer separate.
     */
    private fun follow(s: SharedSession, joined: Boolean) {
        if (finishing) return
        val elapsed = SessionClock.elapsedMs(s, EditClock.now())
        val counts = Breakdown.decode(s.inputs.breakdown)
        jobName = s.jobName
        if (s.inputs.breakdown.isNotEmpty()) {
            plannedBreakdown = s.inputs.breakdown
            interiorCount = Breakdown.totalInterior(counts)
            exteriorCount = Breakdown.totalExterior(counts)
        }
        val starting = !running
        val timing = s.totalMs != totalMs || s.interiorMs != interiorMsPlanned ||
                s.stopwatch != stopwatch || s.stopwatchEveryMs != stopwatchEveryMs
        if (!starting && !timing && !joined && s.paused == paused && abs(elapsed - elapsedMs()) < DRIFT_MS) {
            persist()
            return
        }

        handler.removeCallbacksAndMessages(null)
        stopwatch = s.stopwatch
        totalMs = s.totalMs
        interiorMsPlanned = s.interiorMs
        stopwatchEveryMs = s.stopwatchEveryMs
        marks = s.marks
        if (starting || timing) firedCount = marks.count { it.timeMs <= elapsed }
        else firedCount = maxOf(firedCount.coerceAtMost(marks.size), marks.count { it.timeMs <= elapsed - DRIFT_MS })
        if (starting) startedAt = s.startedAtServer - EditClock.offsetMs
        running = true
        finishing = false
        val wasPaused = paused
        paused = s.paused
        val text = when {
            joined -> "Joined the crew's timer for ${s.jobName.ifBlank { "this job" }}"
            paused -> "Paused"
            stopwatch -> "Stopwatch running"
            else -> "Timer running"
        }
        if (starting) {
            try {
                startForeground(NOTIFICATION_ID, buildNotification(text))
            } catch (e: Exception) {
                Log.w("TimerService", "Couldn't start following the shared timer", e)
                running = false
                paused = false
                return
            }
        }
        if (paused) {
            pausedElapsedMs = elapsed
            if (!wasPaused) Alerts.stop()
            wakeLock?.let { if (it.isHeld) it.release() }
            wakeLock = null
            getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification(text))
        } else {
            startRealtime = SystemClock.elapsedRealtime() - elapsed
            holdWakeLock()
            scheduleRemaining(elapsed)
            if (joined) getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification(text))
        }
        persist()
    }

    /** The crew's timer was finished or cancelled on another phone. */
    private fun endedElsewhere(s: SharedSession) {
        if (!running || finishing) return
        stop()
        val text = if (s.status == SessionStatus.FINISHED) "Finished on another phone" else "Cancelled on another phone"
        getSystemService(NotificationManager::class.java).notify(ENDED_NOTIFICATION_ID, endedNotification(text))
        // The run comes from the phone that finished it.
        if (s.status == SessionStatus.FINISHED) Sync.requestNow(this)
    }

    /**
     * Picks the run saved in [ActiveRun] back up, carrying on from where its clock is now.
     * Alerts whose time passed while the app was gone count as done without sounding.
     * Returns false when there's nothing to pick up, or it can't be shown.
     */
    private fun restore(): Boolean {
        if (running) return true
        AppDatabase.upgradeBeforeReadingSettings(applicationContext)
        val saved = ActiveRun.loadService(this) ?: return false
        val elapsed = ActiveRun.elapsedNow(this, saved)

        handler.removeCallbacksAndMessages(null)
        jobName = saved.jobName
        plannedBreakdown = saved.plannedBreakdown
        interiorCount = saved.interior
        exteriorCount = saved.exterior
        startedAt = saved.startedAt
        stopwatch = saved.stopwatch
        stopwatchEveryMs = saved.stopwatchEveryMs
        totalMs = saved.totalMs
        marks = saved.marks
        firedCount = maxOf(saved.firedCount, saved.marks.count { it.timeMs <= elapsed })
        running = true
        finishing = false
        paused = saved.paused

        try {
            startForeground(NOTIFICATION_ID, buildNotification(if (paused) "Paused" else "Run resumed"))
        } catch (e: Exception) {
            // Android can refuse when it restarts the service in the background. The run
            // stays saved, and opening the app offers to resume it.
            Log.w("TimerService", "Couldn't resume the run in the background", e)
            running = false
            paused = false
            return false
        }

        if (paused) {
            pausedElapsedMs = elapsed
        } else {
            startRealtime = SystemClock.elapsedRealtime() - elapsed
            holdWakeLock()
            scheduleRemaining(elapsed)
        }
        persist()
        // Carry on following the crew's timer, and catch up with it.
        SessionLink.restore(this, shared)?.let { if (it.uploaded) follow(it, false) }
        return true
    }

    /** Saves where the run is now, so it can be picked back up if Android kills the app. */
    private fun persist() {
        if (!running || finishing) return
        ActiveRun.saveService(
            this,
            ServiceSnapshot(
                jobName = jobName,
                plannedBreakdown = plannedBreakdown,
                interior = interiorCount,
                exterior = exteriorCount,
                startedAt = startedAt,
                totalMs = totalMs,
                marks = marks,
                firedCount = firedCount,
                stopwatch = stopwatch,
                paused = paused,
                pausedElapsedMs = pausedElapsedMs,
                stopwatchEveryMs = stopwatchEveryMs,
                startRealtime = startRealtime,
                zeroWallMs = System.currentTimeMillis() - elapsedMs(),
                bootCount = ActiveRun.bootCount(this)
            )
        )
    }

    /** Keeps the CPU awake for the rest of the run, with a safety limit. */
    private fun holdWakeLock() {
        wakeLock?.let { if (it.isHeld) it.release() }
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "windowtimer:run")
            .apply { acquire(totalMs + MAX_RUN_MS) }
    }

    /** Returns true if it paused. */
    private fun pause(): Boolean {
        if (!running || paused) return false
        pausedElapsedMs = elapsedMs()
        paused = true
        Alerts.stop()
        // Drop the pending quarter alerts and the overtime tick; resume() reschedules them.
        handler.removeCallbacksAndMessages(null)
        getSystemService(NotificationManager::class.java)
            .notify(NOTIFICATION_ID, buildNotification("Paused"))
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        persist()
        return true
    }

    /** Returns true if it resumed. */
    private fun resume(): Boolean {
        if (!running || !paused) return false
        val elapsed = pausedElapsedMs
        // Shift the start so elapsedMs() carries on from where it stopped.
        startRealtime = SystemClock.elapsedRealtime() - elapsed
        paused = false

        holdWakeLock()
        scheduleRemaining(elapsed)
        persist()
        return true
    }

    /** Schedules everything still to come, given how much time has elapsed. */
    private fun scheduleRemaining(elapsed: Long) {
        // Reschedule the alerts that haven't fired yet.
        for (index in firedCount until marks.size) {
            val delay = (marks[index].timeMs - elapsed).coerceAtLeast(0L)
            handler.postDelayed({ fire(index) }, delay)
        }
        // Already past the last alert: restart the overtime notification updates.
        if (!stopwatch && firedCount >= marks.size) handler.postDelayed(overtimeTick, OVERTIME_UPDATE_MS)
        if (stopwatch) {
            handler.postDelayed(stopwatchTick, OVERTIME_UPDATE_MS)
            scheduleStopwatchAlert(elapsed)
        }
        getSystemService(NotificationManager::class.java)
            .notify(
                NOTIFICATION_ID,
                buildNotification(if (stopwatch) "Stopwatch running" else "Timer running")
            )
    }

    /**
     * Re-estimates mid-run, for example when someone arrives or leaves. Marks that the new
     * estimate puts in the past are counted as done without sounding, so nothing bursts out.
     */
    private fun retime(total: Long, interior: Long) {
        if (!running || stopwatch || total <= 0 || total == totalMs) return
        val elapsed = elapsedMs()

        totalMs = total
        interiorMsPlanned = interior
        // The same call start() makes to build the marks:
        marks = buildMarks(total, interior, IntervalSettings.load(this))
        firedCount = marks.count { it.timeMs <= elapsed }

        if (!paused) {
            handler.removeCallbacksAndMessages(null)
            scheduleRemaining(elapsed)
        }
        // While paused, resume() schedules from the new marks.
    }

    private val overtimeTick = object : Runnable {
        override fun run() {
            if (!running) return
            val over = elapsedMs() - totalMs
            getSystemService(NotificationManager::class.java)
                .notify(NOTIFICATION_ID, buildNotification("Over estimate by ${formatClock(over)}"))
            handler.postDelayed(this, OVERTIME_UPDATE_MS)
        }
    }

    private val stopwatchTick = object : Runnable {
        override fun run() {
            if (!running) return
            getSystemService(NotificationManager::class.java)
                .notify(NOTIFICATION_ID, buildNotification("Stopwatch ${formatClock(elapsedMs())}"))
            handler.postDelayed(this, OVERTIME_UPDATE_MS)
        }
    }

    /** Schedules the next repeating alert after [elapsed], if they're turned on. */
    private fun scheduleStopwatchAlert(elapsed: Long) {
        val every = stopwatchEveryMs
        if (every <= 0) return
        val next = nextStopwatchAlert(elapsed, every)
        handler.postDelayed({ fireStopwatchAlert(next) }, next - elapsed)
    }

    private fun fireStopwatchAlert(atMs: Long) {
        if (!running || paused) return

        // Read settings now, so changes made during a run take effect.
        val config = AlertSettings.load(this)[AlertSettings.STOPWATCH_SOUND]
        if (config.enabled) Alerts.play(this, AlertSettings.STOPWATCH_SOUND, config)

        getSystemService(NotificationManager::class.java)
            .notify(NOTIFICATION_ID, buildNotification("Stopwatch ${formatClock(atMs)}"))

        // If this fired a hair late, still aim for the next multiple, never the same one.
        scheduleStopwatchAlert(maxOf(elapsedMs(), atMs))
    }

    private fun fire(index: Int) {
        if (!running) return
        val mark = marks.getOrNull(index) ?: return
        firedCount = index + 1
        persist()

        // Read settings now, so changes made during a run take effect.
        val config = AlertSettings.load(this)[mark.sound]
        if (config.enabled) Alerts.play(this, mark.sound, config)

        getSystemService(NotificationManager::class.java)
            .notify(NOTIFICATION_ID, buildNotification(markAlertText(mark, windowsAt(index))))

        // The timer keeps running after the last alert as overtime, until Finish or Cancel.
        if (index == marks.lastIndex) {
            handler.postDelayed(overtimeTick, OVERTIME_UPDATE_MS)
        }
    }

    /**
     * The windows that should be done by mark [index], from the planned counts as they are
     * now, so counts edited mid-run are used. The same numbers the Timer screen shows.
     */
    private fun windowsAt(index: Int): Double? =
        windowsAtMarks(marks, interiorCount, exteriorCount).getOrNull(index)

    /** Saves the run to history, then shuts down. */
    private fun finish(intent: Intent) {
        if (!running || finishing) return
        finishing = true

        // Use the time captured when Finish was tapped, so time spent in the dialogs doesn't count.
        val actual = intent.getLongExtra(EXTRA_ACTUAL_MS, -1L)
            .takeIf { it >= 0 } ?: elapsedMs()
        // Windows actually done; defaults to the planned counts if the UI didn't say.
        val doneInterior = intent.getIntExtra(EXTRA_DONE_INTERIOR, interiorCount)
        val doneExterior = intent.getIntExtra(EXTRA_DONE_EXTERIOR, exteriorCount)

        // A stopwatch run with no windows entered up front has nothing "planned", so treat
        // what was done as the plan. That keeps it from showing as a partial job.
        val noPlan = stopwatch && interiorCount + exteriorCount == 0
        val doneBreakdown = intent.getStringExtra(EXTRA_DONE_BREAKDOWN).orEmpty()

        // Saved under the shared timer's id, so the crew's phones end up with one run.
        val runId = SessionLink.runId().orEmpty()
        val run = if (actual >= MIN_RECORD_MS) {
            Run(
                id = runId,
                jobName = jobName,
                startedAt = startedAt,
                plannedMs = totalMs,
                actualMs = actual,
                interior = doneInterior,
                exterior = doneExterior,
                plannedInterior = if (noPlan) doneInterior else interiorCount,
                plannedExterior = if (noPlan) doneExterior else exteriorCount,
                breakdown = doneBreakdown,
                plannedBreakdown = if (noPlan) doneBreakdown else plannedBreakdown,
                crew = Crew.decode(intent.getStringExtra(EXTRA_DONE_CREW).orEmpty()),
            )
        } else null

        scope.launch {
            try {
                run?.let { RunStore.add(applicationContext, it) }
                if (run != null) SessionLink.finish(applicationContext, runId)
                else SessionLink.cancel(applicationContext)
                // Saved, so there's nothing left to pick back up.
                ActiveRun.clear(applicationContext)
            } catch (e: Exception) {
                Log.e("TimerService", "Couldn't save the run", e)
            }
            // Only shut down once the save is done.
            withContext(Dispatchers.Main) { stop() }
        }
    }

    /** Shuts down without recording anything. */
    private fun stop() {
        Alerts.stop()
        handler.removeCallbacksAndMessages(null)
        running = false
        paused = false
        stopwatch = false
        finishing = false
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        ActiveRun.clear(this)
        SessionLink.detach(this)
        // This phone's invites for the run are closed, and it no longer counts as joined.
        Invites.runEnded(this)
        // Still waiting for an invited run: carry on, with its notification.
        if (waiting) {
            notifications().notify(NOTIFICATION_ID, waitingNotification(waitingFor))
            return
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        wakeLock?.let { if (it.isHeld) it.release() }
        running = false
        paused = false
        waiting = false
        scope.cancel()
        super.onDestroy()
    }

    private fun buildNotification(text: String): Notification {
        val openApp = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        val builder = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("Window Timer")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentIntent(openApp)
            .setOngoing(true)
        // Pause and resume without unlocking the phone and opening the app.
        if (running && !finishing) {
            val (label, action, code) = if (paused) Triple("Resume", ACTION_RESUME, 3) else Triple("Pause", ACTION_PAUSE, 2)
            val toggle = PendingIntent.getService(
                this, code,
                Intent(this, TimerService::class.java).setAction(action),
                PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(Notification.Action.Builder(null, label, toggle).build())
        }
        val invite = Invites.joinedFrom.value
        if (running && !finishing && invite != null) {
            builder.addAction(Notification.Action.Builder(null, "Not me", Invites.notMeIntent(this, invite)).build())
        }
        if (SessionLink.sharing.value.autoJoined) {
            val separate = PendingIntent.getService(
                this, 1,
                Intent(this, TimerService::class.java).setAction(ACTION_SEPARATE),
                PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(
                Notification.Action.Builder(null, "Keep separate", separate).build()
            )
        }
        return builder.build()
    }

    private fun notifications() = getSystemService(NotificationManager::class.java)

    /** While waiting for an invited run ([invite], once known), with "Not me". */
    private fun waitingNotification(invite: Invites.Incoming?): Notification {
        val builder = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle(invite?.let { Invites.title(it) } ?: "Window Timer")
            .setContentText(
                if (invite == null) "Looking for the crew's run…"
                else "Waiting for it to start. This phone joins when it does."
            )
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentIntent(Invites.openApp(this))
            .setOngoing(true)
        invite?.let {
            builder.addAction(Notification.Action.Builder(null, "Not me", Invites.notMeIntent(this, it.invite.id)).build())
        }
        return builder.build()
    }

    private fun endedNotification(text: String): Notification {
        val openApp = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("Window Timer")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentIntent(openApp)
            .setAutoCancel(true)
            .build()
    }
}