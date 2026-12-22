package dev.wolsey.windowtimer.ui.history

import dev.wolsey.windowtimer.data.RunSummary
import dev.wolsey.windowtimer.data.db.Job
import dev.wolsey.windowtimer.data.db.Person
import dev.wolsey.windowtimer.data.db.Run
import dev.wolsey.windowtimer.data.db.SavedCrew
import dev.wolsey.windowtimer.data.db.Visit
import dev.wolsey.windowtimer.data.db.WindowType
import dev.wolsey.windowtimer.data.summarize
import dev.wolsey.windowtimer.data.visitPeopleFromRuns

/** What the History filters are set to. */
data class HistoryFilterState(
    /** The jobs to show; empty = all jobs. "" stands for entries saved without a name. */
    val jobs: List<String> = emptyList(),
    val preset: TimeFramePreset = TimeFramePreset.LAST_30,
    val customFrom: Long = 0L,
    val customTo: Long = 0L,
    /** [NOT_CHOSEN] = not chosen yet (start on the owner); [EVERYONE] = everyone. */
    val personId: String = NOT_CHOSEN,
    /** Empty = all types. */
    val typeIds: Set<String> = emptySet()
) {
    companion object {
        const val NOT_CHOSEN = ""
        const val EVERYONE = "*"
    }
}

/** What's saved in the database that History shows. */
data class HistoryData(
    val runs: List<Run> = emptyList(),
    val visits: List<Visit> = emptyList(),
    val people: List<Person> = emptyList(),
    val types: List<WindowType> = emptyList()
)

/** Everything the History screen draws. Built by [historyUiState]. */
data class HistoryUiState(
    val filters: HistoryFilterState,
    val data: HistoryData,
    /** Every entry, before filtering. */
    val entries: List<HistoryEntry>,
    /** The job names there are to choose from. */
    val jobNames: List<String>,
    /** The chosen jobs that still have entries; empty = all jobs. */
    val activeJobs: List<String>,
    /** The types any run has, as (id, name), to choose from. */
    val typeOptions: List<Pair<String, String>>,
    /** The chosen types that some run still has; empty = all types. */
    val activeTypes: List<Pair<String, String>>,
    val range: TimeRange?,
    /** The person chosen, or null for everyone (or when there's only one person). */
    val activePerson: Person?,
    val ownerId: String,
    /** The entries that match the filters, narrowed to the runs that match. */
    val shown: List<HistoryEntry>,
    /** Averages over the runs shown; null with none. */
    val summary: RunSummary?,
    /** Each visit's windows, over all its runs. */
    val visitWindowTotals: Map<String, Int>,
    val filtersOpen: Boolean,
    val summaryOpen: Boolean
) {
    /** Names of people at an entry, by id; empty with only one person, as they add nothing. */
    fun names(ids: List<String>): List<String> =
        if (data.people.size < 2) emptyList()
        else ids.mapNotNull { id -> data.people.firstOrNull { it.id == id }?.name }

    /** Names of who was at a visit; anyone since deleted shows by the name saved with it. */
    fun visitNames(visit: Visit): List<String> = when {
        data.people.size < 2 -> emptyList()
        visit.people.isEmpty() -> names(listOf(ownerId))
        else -> visit.people.mapNotNull { p ->
            p.personId?.let { id -> data.people.firstOrNull { it.id == id }?.name } ?: p.name.ifBlank { null }
        }
    }

    /** Names of everyone who worked these runs; anyone since deleted shows by their saved name. */
    fun runNames(runs: List<Run>): List<String> {
        if (data.people.size < 2) return emptyList()
        val saved = runs.flatMap { it.crew }.associate { it.personId to it.name }
        return visitPeopleFromRuns(runs, ownerId)
            .mapNotNull { id -> data.people.firstOrNull { it.id == id }?.name ?: saved[id] }
            .distinct()
    }
}

/** Works out what History shows from its filters and what's saved. [now] sets the time frame. */
fun historyUiState(
    filters: HistoryFilterState,
    data: HistoryData,
    now: Long,
    filtersOpen: Boolean = true,
    summaryOpen: Boolean = true
): HistoryUiState {
    val entries = buildEntries(data.runs, data.visits)
    val names = entryJobNames(entries)
    // Jobs whose last entry is gone drop out; if none are left, that means all jobs.
    val activeJobs = filters.jobs
        .mapNotNull { f -> names.firstOrNull { it.equals(f, ignoreCase = true) } }
        .distinctBy { it.lowercase() }
    val standard = data.types.firstOrNull { it.isStandard }
    val typeOptions = runTypes(data.runs, data.types)
    // Types no run has any more drop out; if none are left, that means all types.
    val activeTypes = typeOptions.filter { it.first in filters.typeIds }
    val activeTypeIds = activeTypes.map { it.first }.toSet()
    val range = timeRangeFor(filters.preset, filters.customFrom, filters.customTo, now)
    val people = data.people
    val ownerId = people.firstOrNull { it.isOwner }?.id.orEmpty()
    // With more than one person, start on the owner. Choosing "Everyone" is remembered.
    // A person who has been deleted also falls back to the owner.
    val activePerson = when {
        people.size < 2 || filters.personId == HistoryFilterState.EVERYONE -> null
        else -> people.firstOrNull { it.id == filters.personId }
            ?: people.firstOrNull { it.isOwner }
            ?: people.first()
    }
    val shown = entries.mapNotNull { entry ->
        if (!entry.matchesJobs(activeJobs) || (range != null && entry.sortTime !in range)) null
        // Choosing a person shows the runs they worked and the visits they were at. A visit
        // with several runs keeps just the runs that match.
        else entry.narrowed(activeTypeIds, standard, activePerson?.id, ownerId)
    }
    return HistoryUiState(
        filters = filters,
        data = data,
        entries = entries,
        jobNames = names,
        activeJobs = activeJobs,
        typeOptions = typeOptions,
        activeTypes = activeTypes,
        range = range,
        activePerson = activePerson,
        ownerId = ownerId,
        shown = shown,
        // Averages are about runs only; visits that had no run don't count.
        summary = summarize(
            shown.flatMap { it.shownRuns }, activePerson?.id, ownerId, data.visits.associateBy { it.id }
        ),
        visitWindowTotals = data.runs.mapNotNull { r -> r.visitId?.let { it to r.windows } }
            .groupBy({ it.first }, { it.second })
            .mapValues { it.value.sum() },
        filtersOpen = filtersOpen,
        summaryOpen = summaryOpen
    )
}

/**
 * What the add and edit dialogs pick from: window types, people, saved jobs and crews, and
 * the crew from the last run, which a new run or visit starts with.
 */
data class DialogChoices(
    val types: List<WindowType> = emptyList(),
    val people: List<Person> = emptyList(),
    val jobs: List<Job> = emptyList(),
    val crews: List<SavedCrew> = emptyList(),
    val lastCrewIds: List<String> = emptyList()
) {
    val standard: WindowType? get() = types.firstOrNull { it.isStandard }
}
