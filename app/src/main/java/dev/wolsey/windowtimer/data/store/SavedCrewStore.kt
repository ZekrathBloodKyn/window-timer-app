package dev.wolsey.windowtimer.data.store

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.room.withTransaction
import dev.wolsey.windowtimer.data.db.AppDatabase
import dev.wolsey.windowtimer.data.db.SavedCrew
import dev.wolsey.windowtimer.data.db.SavedCrewMemberRow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

object SavedCrewStore {
    fun crews(context: Context): Flow<List<SavedCrew>> =
        AppDatabase.get(context).savedCrewDao().observeAll().map { list -> list.map { it.toSavedCrew() } }

    /**
     * Saves a crew and who's in it; anyone no longer in the app is left out. Returns false
     * if another crew already has that name.
     */
    suspend fun save(context: Context, crew: SavedCrew): Boolean = outlivingCaller(context) {
        val db = AppDatabase.get(context)
        val dao = db.savedCrewDao()
        try {
            db.withTransaction {
                val id = if (crew.id == 0L) dao.insert(crew.toRow()) else crew.id.also { dao.update(crew.toRow()) }
                val live = db.personDao().everyone().map { it.id }.toSet()
                dao.deleteMembers(id)
                dao.insertMembers(crew.ids.distinct().filter { it in live }.mapIndexed { i, p ->
                    SavedCrewMemberRow(id, p, i)
                })
            }
            true
        } catch (e: SQLiteConstraintException) {
            false
        }
    }

    suspend fun delete(context: Context, id: Long): Unit = outlivingCaller(context) {
        AppDatabase.get(context).savedCrewDao().deleteById(id)
    }
}