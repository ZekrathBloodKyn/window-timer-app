package dev.wolsey.windowtimer.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface PersonDao {

    /** Everyone who isn't deleted, the owner first. */
    @Query("SELECT * FROM people WHERE deleted = 0 ORDER BY isOwner DESC, name COLLATE NOCASE")
    fun observeAll(): Flow<List<Person>>

    @Query("SELECT * FROM people WHERE deleted = 0 ORDER BY isOwner DESC, name COLLATE NOCASE")
    suspend fun getAll(): List<Person>

    /** Everyone, deleted people too, for saving who was on a run or at a visit. */
    @Query("SELECT * FROM people")
    suspend fun everyone(): List<Person>

    @Query("SELECT * FROM people WHERE isOwner = 1 AND deleted = 0 LIMIT 1")
    suspend fun findOwner(): Person?

    /** The person with this name who isn't deleted. The name column ignores case. */
    @Query("SELECT * FROM people WHERE name = :name AND deleted = 0 LIMIT 1")
    suspend fun findByName(name: String): Person?

    @Insert
    suspend fun insert(person: Person)

    @Update
    suspend fun update(person: Person)

    /** The owner can never be deleted. */
    @Query("UPDATE people SET deleted = 1, editedAt = :at, dirty = 1 WHERE id = :id AND isOwner = 0")
    suspend fun markDeleted(id: String, at: Long)
}
