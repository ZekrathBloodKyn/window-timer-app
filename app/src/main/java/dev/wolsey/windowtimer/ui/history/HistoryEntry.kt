package dev.wolsey.windowtimer.ui.history

import dev.wolsey.windowtimer.data.Breakdown
import dev.wolsey.windowtimer.data.db.Run
import dev.wolsey.windowtimer.data.db.Visit
import dev.wolsey.windowtimer.data.db.WindowType
import dev.wolsey.windowtimer.data.shares

/**
 * One item in the History list: a run (with its visit, if it was the visit's only run), a
 * visit that had several runs, or a visit that had no run.
 */
sealed interface HistoryEntry {
    val jobName: String
    val sortTime: Long

    /** A run, with its visit if it was that visit's only run. */
    data class RunEntry(val run: Run, val visit: Visit?) : HistoryEntry {
        override val jobName: String get() = run.jobName
        override val sortTime: Long get() = run.startedAt
    }

    /**
     * A visit with more than one run. [allRuns] is every run of the visit, oldest first;
     * [runs] is the ones the filters let through, which may be fewer.
     */
    data class MultiRunVisitEntry(
        val visit: Visit,
        val allRuns: List<Run>,
        val runs: List<Run> = allRuns
    ) : HistoryEntry {
        override val jobName: String get() = visit.jobName
        override val sortTime: Long get() = visit.arrivedAt
    }

    /** A visit with no runs. */
    data class VisitEntry(val visit: Visit) : HistoryEntry {
        override val jobName: String get() = visit.jobName
        override val sortTime: Long get() = visit.arrivedAt
    }
}

/**
 * Combines runs and visits into one list, newest first. A visit with several runs becomes
 * one entry holding them; a run whose visit is missing stands alone.
 */
fun buildEntries(runs: List<Run>, visits: List<Visit>): List<HistoryEntry> {
    val visitsById = visits.associateBy { it.id }
    val runsByVisit = runs.filter { it.visitId in visitsById }.groupBy { it.visitId!! }

    val single = runs.filter { (runsByVisit[it.visitId]?.size ?: 1) == 1 }
        .map { HistoryEntry.RunEntry(it, it.visitId?.let { id -> visitsById[id] }) }
    val multi = runsByVisit.filterValues { it.size > 1 }
        .map { (id, visitRuns) ->
            HistoryEntry.MultiRunVisitEntry(visitsById.getValue(id), visitRuns.sortedBy { it.startedAt })
        }
    val visitOnly = visits
        .filter { it.id !in runsByVisit }
        .map { HistoryEntry.VisitEntry(it) }

    return (single + multi + visitOnly).sortedByDescending { it.sortTime }
}

/** The runs this entry shows: its run, a multi-run visit's shown runs, or none. */
val HistoryEntry.shownRuns: List<Run>
    get() = when (this) {
        is HistoryEntry.RunEntry -> listOf(run)
        is HistoryEntry.MultiRunVisitEntry -> runs
        is HistoryEntry.VisitEntry -> emptyList()
    }

/**
 * The entry as the type and person filters leave it, or null when it's hidden. A multi-run
 * visit keeps only the runs that match, and is hidden when none do.
 */
fun HistoryEntry.narrowed(
    typeIds: Set<String>,
    standard: WindowType?,
    personId: String?,
    ownerId: String
): HistoryEntry? {
    /** Whether this run passes the window type and person filters. */
    fun Run.matches() = matchesTypes(typeIds, standard) && matchesPerson(personId, ownerId)
    return when (this) {
        is HistoryEntry.MultiRunVisitEntry -> allRuns.filter { it.matches() }
            .takeIf { it.isNotEmpty() }
            ?.let { copy(runs = it) }
        else -> takeIf { matchesTypes(typeIds, standard) && matchesPerson(personId, ownerId) }
    }
}

/** Distinct job names across all entries, sorted, ignoring case and spacing. */
fun entryJobNames(entries: List<HistoryEntry>): List<String> =
    entries.map { it.jobName.trim() }
        .distinctBy { it.lowercase() }
        .sortedBy { it.lowercase() }

/** True when the entry belongs to one of the chosen jobs; none chosen means all jobs. */
fun HistoryEntry.matchesJobs(jobs: Collection<String>): Boolean =
    jobs.isEmpty() || jobs.any { jobName.trim().equals(it, ignoreCase = true) }

/**
 * True when [personId] worked the run, or was at the visit; null means everyone. Runs and
 * visits saved without anyone recorded count as the owner's.
 */
fun HistoryEntry.matchesPerson(personId: String?, ownerId: String): Boolean = when (this) {
    is HistoryEntry.RunEntry -> run.matchesPerson(personId, ownerId)
    is HistoryEntry.MultiRunVisitEntry -> runs.any { it.matchesPerson(personId, ownerId) }
    is HistoryEntry.VisitEntry -> personId == null || personId in visit.personIdsOr(ownerId)
}

private fun Run.matchesPerson(personId: String?, ownerId: String): Boolean =
    personId == null || shares(ownerId).any { it.personId == personId }

/** The types this run actually did windows of. Runs saved before types existed count as Standard. */
private fun Run.doneTypeIds(standard: WindowType?): Set<String> =
    Breakdown.resolve(breakdown, interior, exterior, standard)
        .filter { it.windows > 0 }
        .map { it.typeId }
        .toSet()

/**
 * The window types that appear in these runs, as (type id, name) pairs. Types that still
 * exist come first, in the order of [types] and under their current names; types that have
 * since been deleted follow under the name saved with the run.
 */
fun runTypes(runs: List<Run>, types: List<WindowType>): List<Pair<String, String>> {
    val standard = types.firstOrNull { it.isStandard }
    val savedNames = mutableMapOf<String, String>()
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
 * True when the entry has a run that did at least one window of any of the chosen types; an
 * empty choice means all types. Visits without a run have no windows, so a type filter hides them.
 */
fun HistoryEntry.matchesTypes(typeIds: Set<String>, standard: WindowType?): Boolean = when (this) {
    is HistoryEntry.RunEntry -> run.matchesTypes(typeIds, standard)
    is HistoryEntry.MultiRunVisitEntry -> runs.any { it.matchesTypes(typeIds, standard) }
    is HistoryEntry.VisitEntry -> typeIds.isEmpty()
}

private fun Run.matchesTypes(typeIds: Set<String>, standard: WindowType?): Boolean =
    typeIds.isEmpty() || doneTypeIds(standard).any { it in typeIds }
