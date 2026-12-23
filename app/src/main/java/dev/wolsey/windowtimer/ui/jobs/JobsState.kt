package dev.wolsey.windowtimer.ui.jobs

import dev.wolsey.windowtimer.data.db.Job
import dev.wolsey.windowtimer.data.db.JobNote
import dev.wolsey.windowtimer.data.db.WindowType

/** A job's notes and open reminders, counted for its card. */
data class NoteCounts(val notes: Int = 0, val reminders: Int = 0)

/** Everything the Jobs screen draws. Built by [jobsUiState]. */
data class JobsUiState(
    val jobs: List<Job> = emptyList(),
    val types: List<WindowType> = emptyList(),
    val search: String = "",
    /** The jobs matching [search] by name or address, ignoring case. */
    val shownJobs: List<Job> = emptyList(),
    val noteCounts: Map<String, NoteCounts> = emptyMap(),
    /** Each job's notes and reminders, oldest first. */
    val notesByJob: Map<String, List<JobNote>> = emptyMap(),
    /** The job being edited, and why its last save was refused. */
    val editing: Job? = null,
    val editError: String? = null
) {
    /** The job [job] is linked to, if it's in the list. */
    fun linkedJob(job: Job): Job? = jobs.firstOrNull { it.id == job.linkedJobId }
    /** The notes and open reminders of [job]. */
    fun notesFor(job: Job): List<JobNote> = notesByJob[job.id].orEmpty()
}

/** Works out what the Jobs screen shows. */
fun jobsUiState(
    jobs: List<Job>,
    notes: List<JobNote>,
    types: List<WindowType>,
    search: String,
    editing: Job? = null,
    editError: String? = null
): JobsUiState {
    val query = search.trim()
    val byJob = notes.groupBy { it.jobId }
    return JobsUiState(
        jobs = jobs,
        types = types,
        search = search,
        shownJobs = if (query.isEmpty()) jobs else jobs.filter {
            it.name.contains(query, ignoreCase = true) || it.address.contains(query, ignoreCase = true)
        },
        notesByJob = byJob,
        noteCounts = byJob.mapValues { (_, list) ->
            NoteCounts(
                notes = list.count { !it.isReminder },
                reminders = list.count { it.isReminder && !it.done }
            )
        },
        editing = editing,
        editError = editError
    )
}
