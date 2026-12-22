package dev.wolsey.windowtimer

import dev.wolsey.windowtimer.data.db.Job
import dev.wolsey.windowtimer.data.db.JobNote
import dev.wolsey.windowtimer.ui.jobs.NoteCounts
import dev.wolsey.windowtimer.ui.jobs.jobsUiState
import org.junit.Assert.assertEquals
import org.junit.Test

/** What the Jobs screen shows. */
class JobsStateTest {
    private val smith = Job(name = "Smith House", interior = 1, exterior = 0, savedAt = 0L, address = "1 Oak St", id = "1")
    private val jones = Job(name = "Jones", interior = 1, exterior = 0, savedAt = 0L, address = "9 Elm Rd", linkedJobId = "1", id = "2")
    private val jobs = listOf(smith, jones)

    @Test
    fun searchMatchesNameOrAddressIgnoringCaseAndSpaces() {
        assertEquals(jobs, jobsUiState(jobs, emptyList(), emptyList(), "  ").shownJobs)
        assertEquals(listOf(smith), jobsUiState(jobs, emptyList(), emptyList(), " smith ").shownJobs)
        assertEquals(listOf(jones), jobsUiState(jobs, emptyList(), emptyList(), "ELM").shownJobs)
        assertEquals(emptyList<Job>(), jobsUiState(jobs, emptyList(), emptyList(), "zzz").shownJobs)
    }

    @Test
    fun notesAndOpenRemindersAreCountedPerJob() {
        fun note(job: String, reminder: Boolean, done: Boolean = false) =
            JobNote(jobId = job, text = "x", createdAt = 0L, isReminder = reminder, done = done)
        val notes = listOf(note("1", false), note("1", false), note("1", true), note("1", true, done = true), note("2", true))

        val counts = jobsUiState(jobs, notes, emptyList(), "").noteCounts
        assertEquals(NoteCounts(notes = 2, reminders = 1), counts["1"])
        assertEquals(NoteCounts(notes = 0, reminders = 1), counts["2"])
    }

    @Test
    fun eachJobGetsItsOwnNotesInOrder() {
        val first = JobNote(jobId = "1", text = "gate code", createdAt = 1L, isReminder = false, id = "1")
        val other = JobNote(jobId = "2", text = "dog", createdAt = 2L, isReminder = true, id = "2")
        val second = JobNote(jobId = "1", text = "ladder", createdAt = 3L, isReminder = true, id = "3")

        val s = jobsUiState(jobs, listOf(first, other, second), emptyList(), "")
        assertEquals(listOf(first, second), s.notesFor(smith))
        assertEquals(listOf(other), s.notesFor(jones))
        assertEquals(emptyList<JobNote>(), s.notesFor(smith.copy(id = "99")))
    }

    @Test
    fun aLinkedJobIsFoundByItsId() {
        val s = jobsUiState(jobs, emptyList(), emptyList(), "")
        assertEquals(smith, s.linkedJob(jones))
        assertEquals(null, s.linkedJob(smith))
    }
}
