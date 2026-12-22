package dev.wolsey.windowtimer.data.store

import android.content.Context
import androidx.room.withTransaction
import dev.wolsey.windowtimer.data.db.AppDatabase
import dev.wolsey.windowtimer.data.db.Ids
import dev.wolsey.windowtimer.data.db.SavedCrew
import dev.wolsey.windowtimer.data.db.SavedCrewMemberRow
import dev.wolsey.windowtimer.data.sync.EditClock
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

object SavedCrewStore {

    fun crews(context: Context): Flow<List<SavedCrew>> =
        AppDatabase.get(context).savedCrewDao().observeAll().map { list -> list.map { it.toSavedCrew() } }

    /**
     * Saves a crew and who's in it; anyone deleted is left out. Returns false if another
     * crew already has that name.
     */
    suspend fun save(context: Context, crew: SavedCrew): Boolean = outlivingCaller(context) {
        val db = AppDatabase.get(context)
        val dao = db.savedCrewDao()
        db.withTransaction {
            val clash = dao.findByName(crew.name)
            if (clash != null && clash.id != crew.id) return@withTransaction false
            val id = crew.id.ifEmpty { Ids.new() }
            val row = crew.copy(id = id).toRow(EditClock.now())
            if (crew.id.isEmpty()) dao.insert(row) else dao.update(row)
            val live = db.personDao().getAll().map { it.id }.toSet()
            dao.deleteMembers(id)
            dao.insertMembers(crew.ids.distinct().filter { it in live }.mapIndexed { i, p ->
                SavedCrewMemberRow(id, p, i)
            })
            true
        }
    }

    suspend fun delete(context: Context, id: String): Unit = outlivingCaller(context) {
        AppDatabase.get(context).savedCrewDao().markDeleted(id, EditClock.now())
    }
}
