package dev.wolsey.windowtimer.ui.history

import dev.wolsey.windowtimer.data.Breakdown
import dev.wolsey.windowtimer.data.db.Run
import dev.wolsey.windowtimer.data.db.Visit
import dev.wolsey.windowtimer.data.db.WindowType

/** One item in the History list: a run (with its visit, if any) or a visit that had no run. */
sealed interface HistoryEntry {
    val jobName: String
    val sortTime: Long

    data class RunEntry(val run: Run, val visit: Visit?) : HistoryEntry {
        override val jobName: String get() = run.jobName
        override val sortTime: Long get() = run.startedAt
    }

    data class VisitEntry(val visit: Visit) : HistoryEntry {
        override val jobName: String get() = visit.jobName
        override val sortTime: Long get() = visit.arrivedAt
    }
}

/** Combines runs and visits into one list, newest first. */
fun buildEntries(runs: List<Run>, visits: List<Visit>): List<HistoryEntry> {
    val visitsById = visits.associateBy { it.id }
    val attachedIds = runs.mapNotNull { it.visitId }.toSet()

    val runEntries = runs.map { HistoryEntry.RunEntry(it, it.visitId?.let { id -> visitsById[id] }) }
    val visitOnly = visits
        .filter { it.id !in attachedIds }
        .map { HistoryEntry.VisitEntry(it) }

    return (runEntries + visitOnly).sortedByDescending { it.sortTime }
}

/** Distinct job names across all entries, sorted, ignoring case and spacing. */
fun entryJobNames(entries: List<HistoryEntry>): List<String> =
    entries.map { it.jobName.trim() }
        .distinctBy { it.lowercase() }
        .sortedBy { it.lowercase() }

/** True when the entry belongs to one of the chosen jobs; none chosen means all jobs. */
fun HistoryEntry.matchesJobs(jobs: Collection<String>): Boolean =
    jobs.isEmpty() || jobs.any { jobName.trim().equals(it, ignoreCase = true) }

/** The types this run actually did windows of. Runs saved before types existed count as Standard. */
private fun Run.doneTypeIds(standard: WindowType?): Set<Long> =
    Breakdown.resolve(breakdown, interior, exterior, standard)
        .filter { it.windows > 0 }
        .map { it.typeId }
        .toSet()

/**
 * The window types that appear in these runs, as (type id, name) pairs. Types that still
 * exist come first, in the order of [types] and under their current names; types that have
 * since been deleted follow under the name saved with the run.
 */
fun runTypes(runs: List<Run>, types: List<WindowType>): List<Pair<Long, String>> {
    val standard = types.firstOrNull { it.isStandard }
    val savedNames = mutableMapOf<Long, String>()
    runs.forEach { run ->
        Breakdown.resolve(run.breakdown, run.interior, run.exterior, standard)
            .filter { it.windows > 0 }
            .forEach { savedNames.putIfAbsent(it.typeId, it.name) }
    }
    val known = types.filter { it.id in savedNames }.map { it.id to it.name }
    val gone = savedNames.filterKeys { id -> types.none { it.id == id } }
        .toList()
        .sortedBy { it.second.lowercase() }
    return known + gone
}

/**
 * True when the entry is a run that did at least one window of any of the chosen types; an
 * empty choice means all types. Visits without a run have no windows, so a type filter hides them.
 */
fun HistoryEntry.matchesTypes(typeIds: Set<Long>, standard: WindowType?): Boolean = when {
    typeIds.isEmpty() -> true
    this is HistoryEntry.RunEntry -> run.doneTypeIds(standard).any { it in typeIds }
    else -> false
}
