package dev.wolsey.windowtimer.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/**
 * Runs. "This job" in a query means: linked to the job [jobId] when there is one, or else
 * not linked to any job and saved under [name] (ignoring case).
 */
@Dao
interface RunDao {

    /** Links this job's runs that have no visit yet to [visitId] if they started within [from]..[to]. */
    @Query(
        "UPDATE runs SET visitId = :visitId, editedAt = :at, dirty = 1 " +
                "WHERE visitId IS NULL AND deleted = 0 AND " + THIS_JOB +
                " AND startedAt >= :from AND (:to IS NULL OR startedAt <= :to)"
    )
    suspend fun attachRunsInRange(jobId: String?, name: String, visitId: String, from: Long, to: Long?, at: Long)

    /** Every run that isn't deleted, with its crew, newest first. Emits again on any change. */
    @Transaction
    @Query("SELECT * FROM runs WHERE deleted = 0 ORDER BY startedAt DESC")
    fun observeAll(): Flow<List<RunWithCrew>>

    /** The runs that belong to a visit. */
    @Transaction
    @Query("SELECT * FROM runs WHERE visitId = :visitId AND deleted = 0")
    suspend fun forVisit(visitId: String): List<RunWithCrew>

    /** The run with this id and its crew, deleted or not. */
    @Transaction
    @Query("SELECT * FROM runs WHERE id = :id")
    suspend fun getById(id: String): RunWithCrew?

    /** Adds a run's row; its crew goes in with [insertCrew]. */
    @Insert
    suspend fun insert(run: RunRow)

    /** Adds several runs' rows at once, for the one-off import from the first versions. */
    @Insert
    suspend fun insertAll(runs: List<RunRow>)

    /** Replaces a run's row. */
    @Update
    suspend fun update(run: RunRow)

    /** Marks a run deleted; its crew rows stay with it. */
    @Query("UPDATE runs SET deleted = 1, editedAt = :at, dirty = 1 WHERE id = :id")
    suspend fun markDeleted(id: String, at: Long)

    /** Adds a run's crew rows. */
    @Insert
    suspend fun insertCrew(rows: List<RunCrewRow>)

    /** Removes a run's crew rows, before saving its new crew. */
    @Query("DELETE FROM run_crew WHERE runId = :runId")
    suspend fun deleteCrew(runId: String)

    /** Detaches every run from a visit, used when the visit is deleted. */
    @Query("UPDATE runs SET visitId = NULL, editedAt = :at, dirty = 1 WHERE visitId = :visitId")
    suspend fun detachFromVisit(visitId: String, at: Long)

    /** Links runs saved under [name] with no job to the job [jobId], once a job has that name. */
    @Query(
        "UPDATE runs SET jobId = :jobId, editedAt = :at, dirty = 1 " +
                "WHERE jobId IS NULL AND jobName = :name COLLATE NOCASE"
    )
    suspend fun linkJob(jobId: String, name: String, at: Long)

    companion object {
        const val THIS_JOB =
            "((:jobId IS NOT NULL AND jobId = :jobId) OR (jobId IS NULL AND jobName = :name COLLATE NOCASE))"
    }
}
