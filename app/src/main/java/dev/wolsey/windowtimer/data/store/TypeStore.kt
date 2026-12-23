package dev.wolsey.windowtimer.data.store

import android.content.Context
import androidx.room.withTransaction
import dev.wolsey.windowtimer.data.PaceSettings
import dev.wolsey.windowtimer.data.db.AppDatabase
import dev.wolsey.windowtimer.data.db.Ids
import dev.wolsey.windowtimer.data.db.WindowType
import dev.wolsey.windowtimer.data.sync.EditClock
import kotlinx.coroutines.flow.Flow

/**
 * Window types. Its writes stamp the edit time, mark rows for sync, and finish even if the screen
 * closes.
 */
object TypeStore {

    /** Every type that isn't deleted, Standard first, updating by itself. */
    fun types(context: Context): Flow<List<WindowType>> =
        AppDatabase.get(context).windowTypeDao().observeAll()

    /** Every type that isn't deleted, Standard first, read once. */
    suspend fun all(context: Context): List<WindowType> =
        AppDatabase.get(context).windowTypeDao().getAll()

    /** The Standard type, or null before it's made. */
    suspend fun standard(context: Context): WindowType? =
        AppDatabase.get(context).windowTypeDao().findStandard()

    /** Creates the Standard type from the current pace settings the first time it's needed. */
    suspend fun ensureStandard(context: Context) {
        val dao = AppDatabase.get(context).windowTypeDao()
        if (dao.findStandard() != null) return
        val pace = PaceSettings.load(context)
        dao.insert(
            WindowType(
                name = "Standard",
                interiorPace = pace.interior,
                exteriorPace = pace.exterior,
                isStandard = true,
                id = Ids.new(),
                editedAt = EditClock.now()
            )
        )
    }

    /** Adds or updates a type. Returns false if another type already has that name. */
    suspend fun save(context: Context, type: WindowType): Boolean = outlivingCaller(context) {
        val db = AppDatabase.get(context)
        db.withTransaction {
            val clash = db.windowTypeDao().findByName(type.name)
            if (clash != null && clash.id != type.id) return@withTransaction false
            val stamped = type.copy(editedAt = EditClock.now(), dirty = true)
            if (type.id.isEmpty()) db.windowTypeDao().insert(stamped.copy(id = Ids.new()))
            else db.windowTypeDao().update(stamped)
            true
        }
    }

    /** Marks a type deleted. Counts saved with it keep its name. Standard can't be deleted. */
    suspend fun delete(context: Context, type: WindowType): Unit = outlivingCaller(context) {
        AppDatabase.get(context).windowTypeDao().markDeleted(type.id, EditClock.now())
    }
}
