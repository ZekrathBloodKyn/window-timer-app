package dev.wolsey.windowtimer.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/** People. Most writes come through PersonStore, which stamps the sync columns. */
@Dao
interface PersonDao {

    /** Everyone who isn't deleted, the owner first. */
    @Query("SELECT * FROM people WHERE deleted = 0 ORDER BY isOwner DESC, name COLLATE NOCASE")
    fun observeAll(): Flow<List<Person>>

    /** Everyone who isn't deleted, the owner first, read once. */
    @Query("SELECT * FROM people WHERE deleted = 0 ORDER BY isOwner DESC, name COLLATE NOCASE")
    suspend fun getAll(): List<Person>

    /** Everyone, deleted people too, for saving who was on a run or at a visit. */
    @Query("SELECT * FROM people")
    suspend fun everyone(): List<Person>

    /**
     * The owner ("Me", or the person linked to the signed-in account), or null before one is made.
     */
    @Query("SELECT * FROM people WHERE isOwner = 1 AND deleted = 0 LIMIT 1")
    suspend fun findOwner(): Person?

    /** The person with this name who isn't deleted. The name column ignores case. */
    @Query("SELECT * FROM people WHERE name = :name AND deleted = 0 LIMIT 1")
    suspend fun findByName(name: String): Person?

    /** Adds a person. */
    @Insert
    suspend fun insert(person: Person)

    /** Replaces a person's row. */
    @Update
    suspend fun update(person: Person)

    /** The owner can never be deleted. */
    @Query("UPDATE people SET deleted = 1, editedAt = :at, dirty = 1 WHERE id = :id AND isOwner = 0")
    suspend fun markDeleted(id: String, at: Long)
}
