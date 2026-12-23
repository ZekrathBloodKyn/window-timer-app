package dev.wolsey.windowtimer.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import dev.wolsey.windowtimer.data.db.RunDao.Companion.THIS_JOB
import kotlinx.coroutines.flow.Flow

/** Visits. "This job" in a query is as on [RunDao]. */
@Dao
interface VisitDao {

    /** Every visit that isn't deleted, most recent arrival first. */
    @Transaction
    @Query("SELECT * FROM visits WHERE deleted = 0 ORDER BY arrivedAt DESC")
    fun observeAll(): Flow<List<VisitWithPeople>>

    /** The latest visit to this job that hasn't had its departure marked, if any. */
    @Transaction
    @Query(
        "SELECT * FROM visits WHERE deleted = 0 AND " + THIS_JOB +
                " AND departedAt IS NULL ORDER BY arrivedAt DESC LIMIT 1"
    )
    fun observeOpenVisit(jobId: String?, name: String): Flow<VisitWithPeople?>

    /**
     * The visit a newly finished run should attach to: the newest visit to this job
     * since [since] that either has no run yet or is still open.
     */
    @Transaction
    @Query(
        "SELECT * FROM visits WHERE deleted = 0 AND " + THIS_JOB +
                " AND arrivedAt >= :since " +
                "AND (departedAt IS NULL OR id NOT IN " +
                "(SELECT visitId FROM runs WHERE visitId IS NOT NULL AND deleted = 0)) " +
                "ORDER BY arrivedAt DESC LIMIT 1"
    )
    suspend fun findAttachable(jobId: String?, name: String, since: Long): VisitWithPeople?

    /** The visit to this job that was in progress at [time]: arrived by then and not yet departed. */
    @Transaction
    @Query(
        "SELECT * FROM visits WHERE deleted = 0 AND " + THIS_JOB +
                " AND arrivedAt <= :time AND (departedAt IS NULL OR departedAt >= :time) " +
                "ORDER BY arrivedAt DESC LIMIT 1"
    )
    suspend fun findContaining(jobId: String?, name: String, time: Long): VisitWithPeople?

    /** The visit with this id and its people, deleted or not. */
    @Transaction
    @Query("SELECT * FROM visits WHERE id = :id")
    suspend fun getById(id: String): VisitWithPeople?

    /** Adds a visit's row; its people go in with [insertPeople]. */
    @Insert
    suspend fun insert(visit: VisitRow)

    /** Replaces a visit's row. */
    @Update
    suspend fun update(visit: VisitRow)

    /** Marks a visit changed, for when only its people changed. */
    @Query("UPDATE visits SET editedAt = :at, dirty = 1 WHERE id = :id")
    suspend fun touch(id: String, at: Long)

    /** Marks a visit deleted; its people rows stay with it. */
    @Query("UPDATE visits SET deleted = 1, editedAt = :at, dirty = 1 WHERE id = :id")
    suspend fun markDeleted(id: String, at: Long)

    /** Marks a visit as a sweeping visit, or not, changed at [at]. */
    @Query("UPDATE visits SET sweeping = :sweeping, editedAt = :at, dirty = 1 WHERE id = :id")
    suspend fun setSweeping(id: String, sweeping: Boolean, at: Long)

    /** Adds the people at a visit. */
    @Insert
    suspend fun insertPeople(rows: List<VisitPersonRow>)

    /** Removes the people at a visit, before saving its new ones. */
    @Query("DELETE FROM visit_people WHERE visitId = :visitId")
    suspend fun deletePeople(visitId: String)

    /** Links visits saved under [name] with no job to the job [jobId], once a job has that name. */
    @Query(
        "UPDATE visits SET jobId = :jobId, editedAt = :at, dirty = 1 " +
                "WHERE jobId IS NULL AND jobName = :name COLLATE NOCASE"
    )
    suspend fun linkJob(jobId: String, name: String, at: Long)
}
