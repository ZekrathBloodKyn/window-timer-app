package dev.wolsey.windowtimer.timer

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * What [TimerService] needs to pick a run back up after Android has killed the app: the
 * run's details, its alerts, and where its clock was.
 *
 * The clock is kept two ways. [startRealtime] is exact but only means something until the
 * phone restarts, which [bootCount] tells apart; [zeroWallMs] is the wall-clock time the
 * run's elapsed time counts from, for after a restart.
 */
data class ServiceSnapshot(
    val jobName: String,
    val plannedBreakdown: String,
    val interior: Int,
    val exterior: Int,
    val startedAt: Long,
    val totalMs: Long,
    val marks: List<Mark>,
    val firedCount: Int,
    val stopwatch: Boolean,
    val stopwatchEveryMs: Long,
    val paused: Boolean,
    val pausedElapsedMs: Long,
    val startRealtime: Long,
    val zeroWallMs: Long,
    val bootCount: Int
) {
    /**
     * How long the run has been going at this moment. A paused run stays where it was;
     * a running one has kept counting while the app was gone.
     */
    fun elapsedAt(nowRealtime: Long, nowWallMs: Long, nowBootCount: Int): Long = when {
        paused -> pausedElapsedMs
        nowBootCount >= 0 && nowBootCount == bootCount && nowRealtime >= startRealtime ->
            nowRealtime - startRealtime
        else -> (nowWallMs - zeroWallMs).coerceAtLeast(0L)
    }

    /** The snapshot as JSON, for saving. */
    fun encode(): String = JSONObject()
        .put("jobName", jobName)
        .put("plannedBreakdown", plannedBreakdown)
        .put("interior", interior)
        .put("exterior", exterior)
        .put("startedAt", startedAt)
        .put("totalMs", totalMs)
        .put("marks", JSONArray().apply {
            marks.forEach {
                put(
                    JSONObject()
                        .put("timeMs", it.timeMs)
                        .put("label", it.label)
                        .put("sound", it.sound)
                        .put("group", it.group.name)
                )
            }
        })
        .put("firedCount", firedCount)
        .put("stopwatch", stopwatch)
        .put("stopwatchEveryMs", stopwatchEveryMs)
        .put("paused", paused)
        .put("pausedElapsedMs", pausedElapsedMs)
        .put("startRealtime", startRealtime)
        .put("zeroWallMs", zeroWallMs)
        .put("bootCount", bootCount)
        .toString()

    companion object {
        /** Reads what [encode] wrote; null if it's missing or can't be read. */
        fun decode(text: String?): ServiceSnapshot? {
            if (text.isNullOrBlank()) return null
            return try {
                val o = JSONObject(text)
                val marks = o.getJSONArray("marks")
                ServiceSnapshot(
                    jobName = o.getString("jobName"),
                    plannedBreakdown = o.getString("plannedBreakdown"),
                    interior = o.getInt("interior"),
                    exterior = o.getInt("exterior"),
                    startedAt = o.getLong("startedAt"),
                    totalMs = o.getLong("totalMs"),
                    marks = (0 until marks.length()).map { i ->
                        val m = marks.getJSONObject(i)
                        Mark(
                            timeMs = m.getLong("timeMs"),
                            label = m.getString("label"),
                            sound = m.getInt("sound"),
                            group = IntervalGroup.valueOf(m.getString("group"))
                        )
                    },
                    firedCount = o.getInt("firedCount"),
                    stopwatch = o.getBoolean("stopwatch"),
                    stopwatchEveryMs = o.getLong("stopwatchEveryMs"),
                    paused = o.getBoolean("paused"),
                    pausedElapsedMs = o.getLong("pausedElapsedMs"),
                    startRealtime = o.getLong("startRealtime"),
                    zeroWallMs = o.getLong("zeroWallMs"),
                    bootCount = o.getInt("bootCount")
                )
            } catch (_: JSONException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            }
        }
    }
}

/**
 * The run in progress, saved so it can be picked back up after Android kills the app.
 * The service saves its side; the timer screen saves what was entered (see RunInputs).
 * Both are cleared when the run is finished or cancelled.
 */
object ActiveRun {
    private const val PREFS = "active_run"
    private const val KEY_SERVICE = "service"
    private const val KEY_INPUTS = "inputs"

    /** Written at once, not in the background, so a kill right after can't lose it. */
    fun saveService(context: Context, snapshot: ServiceSnapshot) {
        prefs(context).edit(commit = true) { putString(KEY_SERVICE, snapshot.encode()) }
    }

    /** The saved snapshot, or null when there's no run to pick up. */
    fun loadService(context: Context): ServiceSnapshot? =
        ServiceSnapshot.decode(prefs(context).getString(KEY_SERVICE, null))

    /** Saves what the Timer screen entered for the run ([RunInputs], encoded). */
    fun saveInputs(context: Context, text: String) {
        prefs(context).edit { putString(KEY_INPUTS, text) }
    }

    /** What the timer screen saved, but only while there's a run to go with it. */
    fun loadInputs(context: Context): String? {
        val p = prefs(context)
        return if (p.contains(KEY_SERVICE)) p.getString(KEY_INPUTS, null) else null
    }

    /** Forgets the saved run, once it's finished or discarded. */
    fun clear(context: Context) {
        prefs(context).edit(commit = true) { clear() }
    }

    /** How long the saved run has been going now. */
    fun elapsedNow(context: Context, snapshot: ServiceSnapshot): Long =
        snapshot.elapsedAt(SystemClock.elapsedRealtime(), System.currentTimeMillis(), bootCount(context))

    /** How many times the phone has started, or -1 if it can't be read. */
    fun bootCount(context: Context): Int =
        Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
