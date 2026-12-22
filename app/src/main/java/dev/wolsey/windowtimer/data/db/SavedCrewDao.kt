package dev.wolsey.windowtimer.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface SavedCrewDao {
    @Transaction
    @Query("SELECT * FROM crews ORDER BY name COLLATE NOCASE")
    fun observeAll(): Flow<List<SavedCrewWithMembers>>

    @Insert
    suspend fun insert(crew: SavedCrewRow): Long

    @Update
    suspend fun update(crew: SavedCrewRow)

    @Insert
    suspend fun insertMembers(rows: List<SavedCrewMemberRow>)

    @Query("DELETE FROM crew_members WHERE crewId = :crewId")
    suspend fun deleteMembers(crewId: Long)

    @Query("DELETE FROM crews WHERE id = :id")
    suspend fun deleteById(id: Long)
}