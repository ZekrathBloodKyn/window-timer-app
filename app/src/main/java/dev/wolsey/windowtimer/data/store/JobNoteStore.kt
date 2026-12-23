package dev.wolsey.windowtimer.data.store

import android.content.Context
import dev.wolsey.windowtimer.data.db.AppDatabase
import dev.wolsey.windowtimer.data.db.Ids
import dev.wolsey.windowtimer.data.db.JobNote
import dev.wolsey.windowtimer.data.sync.EditClock
import kotlinx.coroutines.flow.Flow

/**
 * Job notes and reminders. Like every store, its writes stamp the edit time, mark the row for sync,
 * and finish even if the screen closes.
 */
object JobNoteStore {

    /** Every note and reminder, for showing counts per job. */
    fun all(context: Context): Flow<List<JobNote>> =
        AppDatabase.get(context).jobNoteDao().observeAll()

    /** A job's notes and reminders, oldest first. Updates by itself when they change. */
    fun forJob(context: Context, jobId: String): Flow<List<JobNote>> =
        AppDatabase.get(context).jobNoteDao().observeForJob(jobId)

    /** The reminders to pop up when this job is picked. */
    suspend fun pendingReminders(context: Context, jobId: String): List<JobNote> =
        AppDatabase.get(context).jobNoteDao().pendingReminders(jobId)

    /** Adds a note, or a reminder if [isReminder], to the job [jobId]. */
    suspend fun add(
        context: Context, jobId: String, text: String, isReminder: Boolean
    ): Unit = outlivingCaller(context) {
        AppDatabase.get(context).jobNoteDao().insert(
            JobNote(
                jobId = jobId,
                text = text,
                createdAt = System.currentTimeMillis(),
                isReminder = isReminder,
                id = Ids.new(),
                editedAt = EditClock.now()
            )
        )
    }

    /** Stops these reminders from popping up again. */
    suspend fun markDone(context: Context, notes: List<JobNote>): Unit = outlivingCaller(context) {
        if (notes.isEmpty()) return@outlivingCaller
        AppDatabase.get(context).jobNoteDao().markDone(notes.map { it.id }, EditClock.now())
    }

    /** Deletes a note. */
    suspend fun delete(context: Context, note: JobNote): Unit = outlivingCaller(context) {
        AppDatabase.get(context).jobNoteDao().markDeleted(note.id, EditClock.now())
    }
}
