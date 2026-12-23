package dev.wolsey.windowtimer.ui.jobs

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import dev.wolsey.windowtimer.data.db.Job
import dev.wolsey.windowtimer.data.db.JobNote
import dev.wolsey.windowtimer.data.store.JobNoteStore
import dev.wolsey.windowtimer.data.store.JobStore
import dev.wolsey.windowtimer.data.store.TypeStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * The Jobs screen's list, search and edits. It belongs to the screen's visit; the search is
 * kept over rotation and if Android kills the app.
 */
class JobsViewModel(
    private val app: Application,
    private val handle: SavedStateHandle
) : AndroidViewModel(app) {

    /**
     * The search box. Compose state, so the field reads what's typed straight back; it's
     * kept over rotation and if Android kills the app.
     */
    var search: String by mutableStateOf(handle[KEY_SEARCH] ?: "")
        private set

    /** The job being edited and why its last save was refused, if it was. */
    private val edit = MutableStateFlow<Pair<Job, String?>?>(null)

    val state: StateFlow<JobsUiState> =
        combine(JobStore.jobs(app), JobNoteStore.all(app), TypeStore.types(app), snapshotFlow { search }, edit) {
                jobs, notes, types, query, editing ->
            jobsUiState(jobs, notes, types, query, editing?.first, editing?.second)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), JobsUiState())

    /** Filters the list by what's typed, kept to 40 characters. */
    fun onSearchChange(text: String) {
        search = text.take(40)
        handle[KEY_SEARCH] = search
    }

    /** Adds a note, or a reminder if [isReminder], to [job]. */
    fun addNote(job: Job, text: String, isReminder: Boolean) {
        viewModelScope.launch { JobNoteStore.add(app, job.id, text, isReminder) }
    }

    /** Deletes a note. */
    fun deleteNote(note: JobNote) {
        viewModelScope.launch { JobNoteStore.delete(app, note) }
    }

    /** Opens the editor for [job]. */
    fun startEdit(job: Job) {
        edit.value = job to null
    }

    /** Closes the editor without saving. */
    fun cancelEdit() {
        edit.value = null
    }

    /** The name was changed, so a refusal about it no longer applies. */
    fun clearEditError() {
        edit.value = edit.value?.let { it.first to null }
    }

    /**
     * Saves [updated] over the job being edited; renaming also moves its recorded runs, in
     * one step. Closes the editor, or keeps it open with the reason it was refused.
     */
    fun saveEdit(updated: Job) {
        val original = edit.value?.first ?: return
        viewModelScope.launch {
            edit.value =
                if (JobStore.update(app, original, updated)) null
                else original to "Another job already has that name"
        }
    }

    /** Deletes a job and its notes. Its runs stay in History. */
    fun delete(job: Job) {
        viewModelScope.launch { JobStore.delete(app, job) }
    }

    /**
     * Makes a construction job a standard one: Construction windows in its counts become Standard.
     */
    fun convertToStandard(job: Job) {
        viewModelScope.launch { JobStore.convertToStandard(app, job) }
    }

    private companion object {
        const val KEY_SEARCH = "search"
    }
}
