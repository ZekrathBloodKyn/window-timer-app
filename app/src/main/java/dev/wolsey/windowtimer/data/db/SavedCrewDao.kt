package dev.wolsey.windowtimer.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface SavedCrewDao {

    /** Every crew that isn't deleted, by name. */
    @Transaction
    @Query("SELECT * FROM crews WHERE deleted = 0 ORDER BY name COLLATE NOCASE")
    fun observeAll(): Flow<List<SavedCrewWithMembers>>

    /** The crew with this name that isn't deleted. The name column ignores case. */
    @Query("SELECT * FROM crews WHERE name = :name AND deleted = 0 LIMIT 1")
    suspend fun findByName(name: String): SavedCrewRow?

    @Insert
    suspend fun insert(crew: SavedCrewRow)

    @Update
    suspend fun update(crew: SavedCrewRow)

    @Insert
    suspend fun insertMembers(rows: List<SavedCrewMemberRow>)

    @Query("DELETE FROM crew_members WHERE crewId = :crewId")
    suspend fun deleteMembers(crewId: String)

    @Query("UPDATE crews SET deleted = 1, editedAt = :at, dirty = 1 WHERE id = :id")
    suspend fun markDeleted(id: String, at: Long)

    /** Marks every crew this person is in as changed; call before [removePerson]. */
    @Query(
        "UPDATE crews SET editedAt = :at, dirty = 1 " +
                "WHERE id IN (SELECT crewId FROM crew_members WHERE personId = :personId)"
    )
    suspend fun touchCrewsWith(personId: String, at: Long)

    /** Takes someone out of every crew. */
    @Query("DELETE FROM crew_members WHERE personId = :personId")
    suspend fun removePerson(personId: String)
}
