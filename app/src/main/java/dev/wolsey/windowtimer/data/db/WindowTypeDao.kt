package dev.wolsey.windowtimer.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface WindowTypeDao {

    /** Every type that isn't deleted, Standard first. */
    @Query("SELECT * FROM window_types WHERE deleted = 0 ORDER BY isStandard DESC, name COLLATE NOCASE")
    fun observeAll(): Flow<List<WindowType>>

    @Query("SELECT * FROM window_types WHERE deleted = 0 ORDER BY isStandard DESC, name COLLATE NOCASE")
    suspend fun getAll(): List<WindowType>

    @Query("SELECT * FROM window_types WHERE isStandard = 1 AND deleted = 0 LIMIT 1")
    suspend fun findStandard(): WindowType?

    /** The type with this name that isn't deleted. The name column ignores case. */
    @Query("SELECT * FROM window_types WHERE name = :name AND deleted = 0 LIMIT 1")
    suspend fun findByName(name: String): WindowType?

    @Insert
    suspend fun insert(type: WindowType)

    @Update
    suspend fun update(type: WindowType)

    /** The Standard type can never be deleted. */
    @Query("UPDATE window_types SET deleted = 1, editedAt = :at, dirty = 1 WHERE id = :id AND isStandard = 0")
    suspend fun markDeleted(id: String, at: Long)
}
