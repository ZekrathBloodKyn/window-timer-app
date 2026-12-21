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
    val noteCounts: Map<Long, NoteCounts> = emptyMap(),
    /** The job being edited, and why its last save was refused. */
    val editing: Job? = null,
    val editError: String? = null
) {
    fun linkedJob(job: Job): Job? = jobs.firstOrNull { it.id == job.linkedJobId }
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
    return JobsUiState(
        jobs = jobs,
        types = types,
        search = search,
        shownJobs = if (query.isEmpty()) jobs else jobs.filter {
            it.name.contains(query, ignoreCase = true) || it.address.contains(query, ignoreCase = true)
        },
        noteCounts = notes.groupBy { it.jobId }.mapValues { (_, list) ->
            NoteCounts(
                notes = list.count { !it.isReminder },
                reminders = list.count { it.isReminder && !it.done }
            )
        },
        editing = editing,
        editError = editError
    )
}
