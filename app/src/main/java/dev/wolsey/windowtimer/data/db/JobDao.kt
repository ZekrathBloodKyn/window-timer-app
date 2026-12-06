package dev.wolsey.windowtimer.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface JobDao {

    /** Every job, most recently saved first. Emits again whenever the table changes. */
    @Query("SELECT * FROM jobs ORDER BY savedAt DESC")
    fun observeAll(): Flow<List<Job>>

    /** The job with this name. The name column is case-insensitive, so case doesn't matter. */
    @Query("SELECT * FROM jobs WHERE name = :name LIMIT 1")
    suspend fun findByName(name: String): Job?

    @Insert
    suspend fun insert(job: Job): Long

    /** Used by the one-time import; a name that already exists is skipped. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(jobs: List<Job>)

    @Update
    suspend fun update(job: Job)

    @Query("DELETE FROM jobs WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("SELECT * FROM jobs WHERE id = :id")
    suspend fun findById(id: Long): Job?

    @Query("UPDATE jobs SET linkedJobId = :link WHERE id = :id")
    suspend fun setLink(id: Long, link: Long?)

    @Query("UPDATE jobs SET kind = :kind WHERE id = :id")
    suspend fun setKind(id: Long, kind: String)

    /** Forgets every link that points at this job, for when it's deleted. */
    @Query("UPDATE jobs SET linkedJobId = NULL WHERE linkedJobId = :id")
    suspend fun clearLinksTo(id: Long)
}