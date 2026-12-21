package dev.wolsey.windowtimer.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface JobNoteDao {

    /** Every note and reminder, oldest first. Emits again whenever the table changes. */
    @Query("SELECT * FROM job_notes ORDER BY createdAt")
    fun observeAll(): Flow<List<JobNote>>

    /** A job's notes and reminders, oldest first. */
    @Query("SELECT * FROM job_notes WHERE jobId = :jobId ORDER BY createdAt")
    fun observeForJob(jobId: Long): Flow<List<JobNote>>

    /** A job's reminders that haven't been marked done yet, oldest first. */
    @Query("SELECT * FROM job_notes WHERE jobId = :jobId AND isReminder = 1 AND done = 0 ORDER BY createdAt")
    suspend fun pendingReminders(jobId: Long): List<JobNote>

    @Insert
    suspend fun insert(note: JobNote): Long

    @Query("UPDATE job_notes SET done = 1 WHERE id IN (:ids)")
    suspend fun markDone(ids: List<Long>)

    @Query("DELETE FROM job_notes WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM job_notes WHERE jobId = :jobId")
    suspend fun deleteForJob(jobId: Long)
}
