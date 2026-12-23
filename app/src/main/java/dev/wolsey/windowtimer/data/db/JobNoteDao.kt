package dev.wolsey.windowtimer.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * Job notes and reminders. Most writes come through JobNoteStore, which stamps the sync
 * columns.
 */
@Dao
interface JobNoteDao {

    /** Every note and reminder that isn't deleted, oldest first. Emits again on any change. */
    @Query("SELECT * FROM job_notes WHERE deleted = 0 ORDER BY createdAt")
    fun observeAll(): Flow<List<JobNote>>

    /** A job's notes and reminders, oldest first. */
    @Query("SELECT * FROM job_notes WHERE jobId = :jobId AND deleted = 0 ORDER BY createdAt")
    fun observeForJob(jobId: String): Flow<List<JobNote>>

    /** A job's reminders that haven't been marked done yet, oldest first. */
    @Query(
        "SELECT * FROM job_notes WHERE jobId = :jobId AND isReminder = 1 AND done = 0 " +
                "AND deleted = 0 ORDER BY createdAt"
    )
    suspend fun pendingReminders(jobId: String): List<JobNote>

    /** Adds a note or reminder. */
    @Insert
    suspend fun insert(note: JobNote)

    /** Marks reminders done, so they stop popping up; changed at [at]. */
    @Query("UPDATE job_notes SET done = 1, editedAt = :at, dirty = 1 WHERE id IN (:ids)")
    suspend fun markDone(ids: List<String>, at: Long)

    /** Marks a note deleted, changed at [at]. */
    @Query("UPDATE job_notes SET deleted = 1, editedAt = :at, dirty = 1 WHERE id = :id")
    suspend fun markDeleted(id: String, at: Long)

    /** Marks every note of a job deleted, for when the job is deleted. */
    @Query("UPDATE job_notes SET deleted = 1, editedAt = :at, dirty = 1 WHERE jobId = :jobId AND deleted = 0")
    suspend fun markDeletedForJob(jobId: String, at: Long)
}
