package dev.wolsey.windowtimer.data

import dev.wolsey.windowtimer.data.db.Run
import dev.wolsey.windowtimer.data.db.Visit
import java.time.Instant
import java.time.ZoneId

/** Averages over a set of runs. */
data class RunSummary(
    val count: Int,
    val fullRunCount: Int,     // runs where every planned window was done
    val avgPlannedMs: Long,    // the three averages below use full runs only
    val avgActualMs: Long,
    val avgDiffMs: Long,       // positive = ran over the estimate
    val overallPace: Double?,  // by windows actually done, over the run's clock time
    val perPersonPace: Double? = null,  // everyone view only: windows per person-hour
    val visitPace: Double? = null,  // windows per hour of time on site, finished visits only
    val workDays: Int = 0,          // distinct days with at least one run
    val windowsPerDay: Double? = null  // windows done over [workDays]
)

/**
 * Who was at a visit that holds these runs: everyone who worked any of them, in the order
 * the runs started. Runs with no crew saved count as [ownerId].
 */
fun visitPeopleFromRuns(runs: List<Run>, ownerId: String): List<String> =
    runs.sortedBy { it.startedAt }
        .flatMap { run -> run.shares(ownerId).map { it.personId } }
        .distinct()

/** How many windows one person did in one run, and how long they were there. */
data class Share(val personId: String, val windows: Int, val presentMs: Long)

/**
 * Who worked this run. Runs recorded before crews existed count as [ownerId]
 * (the "Me" person) having done everything.
 */
fun Run.shares(ownerId: String): List<Share> {
    val members = crew
    return if (members.isEmpty()) listOf(Share(ownerId, windows, actualMs))
    else members.map { Share(it.personId, it.windows, it.presentMs(actualMs)) }
}

/**
 * Summarizes the runs, or returns null when there are none.
 *
 * With [personId] null this is the whole crew: pace is everyone's windows over the run's
 * clock time. With a person, only runs they worked count, and pace is their own windows
 * over the run's clock time (everyone shares one clock).
 */
fun summarize(
    runs: List<Run>,
    personId: String? = null,
    ownerId: String = "",
    visitsById: Map<String, Visit> = emptyMap(),
    zone: ZoneId = ZoneId.systemDefault()
): RunSummary? {
    val chosen = if (personId == null) runs
    else runs.filter { run -> run.shares(ownerId).any { it.personId == personId } }
    if (chosen.isEmpty()) return null

    /** The windows counted for [run]: everyone's, or only the chosen person's. */
    fun windowsIn(run: Run): Int =
        if (personId == null) run.windows
        else run.shares(ownerId).firstOrNull { it.personId == personId }?.windows ?: 0

    val full = chosen.filterNot { it.isPartial || it.plannedMs <= 0L }
    val nFull = full.size
    val fullPlanned = full.sumOf { it.plannedMs }
    val fullActual = full.sumOf { it.actualMs }

    val totalActual = chosen.sumOf { it.actualMs }
    val totalWindows = chosen.sumOf { windowsIn(it) }
    val personMs = chosen.sumOf { run -> run.shares(ownerId).sumOf { it.presentMs } }
    // One person's pace is over the time they were there; the crew's is over the run's time.
    val paceMs = if (personId == null) totalActual
    else chosen.sumOf { run ->
        run.shares(ownerId).firstOrNull { it.personId == personId }?.presentMs ?: 0L
    }

    // On-site pace: each finished visit counts once, even if it holds several runs.
    var visitMs = 0L
    var visitWindows = 0
    chosen.filter { it.visitId != null }
        .groupBy { it.visitId!! }
        .forEach { (visitId, visitRuns) ->
            val visit = visitsById[visitId] ?: return@forEach
            // Time spent sweeping isn't window time.
            if (visit.sweeping) return@forEach
            val left = visit.departedAt ?: return@forEach
            val onSite = left - visit.arrivedAt
            if (onSite > 0) {
                visitMs += onSite
                visitWindows += visitRuns.sumOf { windowsIn(it) }
            }
        }

    // Only days that had a run count, so days off don't drag the average down.
    val workDays = chosen.map { Instant.ofEpochMilli(it.startedAt).atZone(zone).toLocalDate() }
        .distinct().size

    return RunSummary(
        count = chosen.size,
        fullRunCount = nFull,
        avgPlannedMs = if (nFull > 0) fullPlanned / nFull else 0L,
        avgActualMs = if (nFull > 0) fullActual / nFull else 0L,
        avgDiffMs = if (nFull > 0) (fullActual - fullPlanned) / nFull else 0L,
        overallPace = if (paceMs > 0 && totalWindows > 0)
            totalWindows * 3_600_000.0 / paceMs
        else null,
        perPersonPace = if (personId == null && personMs > 0 && totalWindows > 0)
            totalWindows * 3_600_000.0 / personMs
        else null,
        visitPace = if (visitMs > 0 && visitWindows > 0)
            visitWindows * 3_600_000.0 / visitMs
        else null,
        workDays = workDays,
        windowsPerDay = if (workDays > 0) totalWindows.toDouble() / workDays else null
    )
}