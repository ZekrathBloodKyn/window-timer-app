package dev.wolsey.windowtimer.ui.history

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import dev.wolsey.windowtimer.data.db.Job
import dev.wolsey.windowtimer.data.db.Run
import dev.wolsey.windowtimer.data.db.SavedCrew
import dev.wolsey.windowtimer.data.db.Visit
import dev.wolsey.windowtimer.data.store.JobStore
import dev.wolsey.windowtimer.data.store.PersonStore
import dev.wolsey.windowtimer.data.store.RunStore
import dev.wolsey.windowtimer.data.store.SavedCrewStore
import dev.wolsey.windowtimer.data.store.TypeStore
import dev.wolsey.windowtimer.data.store.VisitStore
import dev.wolsey.windowtimer.ui.NameCheckedEditor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch

/**
 * The History screen's filters, what they show, and the edits made there. It belongs to
 * the screen's visit, so the filters start fresh each time; [SavedStateHandle] keeps them
 * over rotation and if Android kills the app.
 */
class HistoryViewModel(
    private val app: Application,
    private val handle: SavedStateHandle
) : AndroidViewModel(app) {

    private val filters = MutableStateFlow(restoreFilters())
    private val filtersOpen = MutableStateFlow(HistoryPanels.filtersOpen(app))
    private val summaryOpen = MutableStateFlow(HistoryPanels.summaryOpen(app))

    // Live views of the database; they update by themselves whenever anything changes.
    private val data = combine(
        RunStore.runs(app), VisitStore.visits(app), PersonStore.people(app), TypeStore.types(app)
    ) { runs, visits, people, types -> HistoryData(runs, visits, people, types) }

    val state: StateFlow<HistoryUiState> =
        combine(filters, data, filtersOpen, summaryOpen) { f, d, fOpen, sOpen ->
            historyUiState(f, d, System.currentTimeMillis(), fOpen, sOpen)
        }.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            historyUiState(filters.value, HistoryData(), System.currentTimeMillis())
        )

    /** For the add and edit dialogs. */
    val choices: StateFlow<DialogChoices> =
        combine(TypeStore.types(app), PersonStore.people(app), JobStore.jobs(app), SavedCrewStore.crews(app)) {
                types, people, jobs, crews ->
            DialogChoices(types, people, jobs, crews, PersonStore.lastCrewIds(app))
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DialogChoices())

    /** Saving the crew picked in a run dialog as a new saved crew. */
    val crewEditor = NameCheckedEditor<SavedCrew>(viewModelScope) { SavedCrewStore.save(app, it) }

    // ---- Filters -----------------------------------------------------------------------

    /** Shows only these jobs; none means every job. */
    fun setJobs(jobs: List<String>) = update { it.copy(jobs = jobs) }
    /** Shows a preset range of dates. */
    fun setPreset(preset: TimeFramePreset) = update { it.copy(preset = preset) }
    /** Shows one person's work, or everyone's. */
    fun setPerson(id: String) = update { it.copy(personId = id) }
    /** Shows only these window types; none means every type. */
    fun setTypes(ids: Collection<String>) = update { it.copy(typeIds = ids.toSet()) }
    /** The first day of a custom range. */
    fun setCustomFrom(ms: Long) = update { it.copy(customFrom = ms) }
    /** The last day of a custom range. */
    fun setCustomTo(ms: Long) = update { it.copy(customTo = ms) }

    /** Folding the filters or the summary away is remembered for next time. */
    fun toggleFilters() = HistoryPanels.setFiltersOpen(app, filtersOpen.updateAndGet { !it })
    /** Opens or folds away the summary, and remembers it. */
    fun toggleSummary() = HistoryPanels.setSummaryOpen(app, summaryOpen.updateAndGet { !it })

    // ---- Edits -------------------------------------------------------------------------

    /** Adds a run from the past. */
    fun addRun(run: Run) = save { RunStore.addHistorical(app, run) }
    /** Saves changes to a run. */
    fun updateRun(run: Run) = save { RunStore.update(app, run) }
    /** Deletes a run. */
    fun deleteRun(run: Run) = save { RunStore.delete(app, run) }
    /** Adds a visit from the past. */
    fun addVisit(visit: Visit) = save { VisitStore.add(app, visit) }
    /** Saves changes to a visit. */
    fun updateVisit(visit: Visit) = save { VisitStore.update(app, visit) }
    /** Deletes a visit. Its runs stay, no longer part of a visit. */
    fun deleteVisit(visit: Visit) = save { VisitStore.delete(app, visit) }

    /** From a job-name dropdown in the add dialogs. */
    fun deleteJob(job: Job) = save { JobStore.delete(app, job) }

    /** The stores finish a save even if this screen closes first (see outlivingCaller). */
    private fun save(block: suspend () -> Unit) {
        viewModelScope.launch { block() }
    }

    // ---- Saved filters -----------------------------------------------------------------

    private fun update(change: (HistoryFilterState) -> HistoryFilterState) {
        val f = filters.updateAndGet(change)
        handle[KEY_JOBS] = f.jobs.toTypedArray()
        handle[KEY_PRESET] = f.preset.name
        handle[KEY_FROM] = f.customFrom
        handle[KEY_TO] = f.customTo
        handle[KEY_PERSON] = f.personId
        handle[KEY_TYPES] = f.typeIds.toTypedArray()
    }

    private fun restoreFilters(): HistoryFilterState {
        val now = System.currentTimeMillis()
        return HistoryFilterState(
            jobs = handle.get<Array<String>>(KEY_JOBS)?.toList().orEmpty(),
            preset = TimeFramePreset.entries.firstOrNull { it.name == handle.get<String>(KEY_PRESET) }
                ?: TimeFramePreset.LAST_30,
            customFrom = handle[KEY_FROM] ?: now,
            customTo = handle[KEY_TO] ?: now,
            // Read loosely: state saved before ids became text (version 14) held numbers.
            personId = handle.get<Any>(KEY_PERSON) as? String ?: HistoryFilterState.NOT_CHOSEN,
            typeIds = (handle.get<Any>(KEY_TYPES) as? Array<*>)?.filterIsInstance<String>()?.toSet().orEmpty()
        )
    }

    private companion object {
        const val KEY_JOBS = "jobs"
        const val KEY_PRESET = "preset"
        const val KEY_FROM = "from"
        const val KEY_TO = "to"
        const val KEY_PERSON = "person"
        const val KEY_TYPES = "types"
    }
}
