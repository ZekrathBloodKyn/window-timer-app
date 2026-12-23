package dev.wolsey.windowtimer.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/** Saved jobs. Most writes come through JobStore, which stamps the sync columns. */
@Dao
interface JobDao {

    /** Every job that isn't deleted, most recently saved first. Emits again on any change. */
    @Query("SELECT * FROM jobs WHERE deleted = 0 ORDER BY savedAt DESC")
    fun observeAll(): Flow<List<Job>>

    /** Every job's id and name, deleted ones too, for showing the current name of a run's job. */
    @Query("SELECT * FROM jobs")
    fun observeAllIncludingDeleted(): Flow<List<Job>>

    /** The job with this name that isn't deleted. The name column ignores case. */
    @Query("SELECT * FROM jobs WHERE name = :name AND deleted = 0 LIMIT 1")
    suspend fun findByName(name: String): Job?

    /** As [findByName], updating by itself. */
    @Query("SELECT * FROM jobs WHERE name = :name AND deleted = 0 LIMIT 1")
    fun observeByName(name: String): Flow<Job?>

    /** The job with this id, deleted or not. */
    @Query("SELECT * FROM jobs WHERE id = :id")
    suspend fun findById(id: String): Job?

    /** Adds a job. The row comes with its id and sync columns set. */
    @Insert
    suspend fun insert(job: Job)

    /** Replaces a job's row. */
    @Update
    suspend fun update(job: Job)

    /** Points the job [id] at the job [link] (or at none), marked as changed at [at]. */
    @Query("UPDATE jobs SET linkedJobId = :link, editedAt = :at, dirty = 1 WHERE id = :id")
    suspend fun setLink(id: String, link: String?, at: Long)

    /** Forgets every link that points at this job, for when it's deleted. */
    @Query("UPDATE jobs SET linkedJobId = NULL, editedAt = :at, dirty = 1 WHERE linkedJobId = :id")
    suspend fun clearLinksTo(id: String, at: Long)

    /** Marks a job deleted, changed at [at]. The row is kept so the delete reaches other phones. */
    @Query("UPDATE jobs SET deleted = 1, editedAt = :at, dirty = 1 WHERE id = :id")
    suspend fun markDeleted(id: String, at: Long)
}
