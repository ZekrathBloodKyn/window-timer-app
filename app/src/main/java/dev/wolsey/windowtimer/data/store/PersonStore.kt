package dev.wolsey.windowtimer.data.store

import android.content.Context
import androidx.core.content.edit
import androidx.room.withTransaction
import dev.wolsey.windowtimer.data.PaceSettings
import dev.wolsey.windowtimer.data.db.AppDatabase
import dev.wolsey.windowtimer.data.db.Ids
import dev.wolsey.windowtimer.data.db.Person
import dev.wolsey.windowtimer.data.sync.EditClock
import kotlinx.coroutines.flow.Flow

/**
 * People, the owner ("Me"), and the last crew picked on the Timer. Its writes stamp the edit time,
 * mark rows for sync, and finish even if the screen closes.
 */
object PersonStore {

    // Also read by the upgrade to database version 14 (Migration13To14), which rewrites it.
    private const val PREFS = "crew"
    private const val KEY_LAST = "last"
    private const val KEY_STARTING = "starting"

    /** Everyone who isn't deleted, the owner first. */
    fun people(context: Context): Flow<List<Person>> =
        AppDatabase.get(context).personDao().observeAll()

    /** Everyone who isn't deleted, the owner first, read once. */
    suspend fun all(context: Context): List<Person> =
        AppDatabase.get(context).personDao().getAll()

    /** Creates "Me" from the Standard paces the first time it's needed. */
    suspend fun ensureOwner(context: Context) {
        val dao = AppDatabase.get(context).personDao()
        if (dao.findOwner() != null) return
        val standard = TypeStore.standard(context)
        val pace = PaceSettings.load(context)
        dao.insert(
            Person(
                name = "Me",
                interiorPace = standard?.interiorPace ?: pace.interior,
                exteriorPace = standard?.exteriorPace ?: pace.exterior,
                isOwner = true,
                id = Ids.new(),
                editedAt = EditClock.now()
            )
        )
    }

    /** Adds or updates a person. Returns false if someone else already has that name. */
    suspend fun save(context: Context, person: Person): Boolean = outlivingCaller(context) {
        val db = AppDatabase.get(context)
        db.withTransaction {
            val clash = db.personDao().findByName(person.name)
            if (clash != null && clash.id != person.id) return@withTransaction false
            val stamped = person.copy(editedAt = EditClock.now(), dirty = true)
            if (person.id.isEmpty()) db.personDao().insert(stamped.copy(id = Ids.new()))
            else db.personDao().update(stamped)
            true
        }
    }

    /**
     * Marks someone deleted and takes them out of every saved crew. Their runs and visits
     * keep them. The owner can't be deleted.
     */
    suspend fun delete(context: Context, person: Person): Unit = outlivingCaller(context) {
        if (person.isOwner) return@outlivingCaller
        val db = AppDatabase.get(context)
        db.withTransaction {
            val now = EditClock.now()
            db.savedCrewDao().touchCrewsWith(person.id, now)
            db.savedCrewDao().removePerson(person.id)
            db.personDao().markDeleted(person.id, now)
        }
    }

    /** The people who worked the last run, so the next one starts with the same crew. */
    fun lastCrewIds(context: Context): List<String> =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_LAST, "").orEmpty()
            .split(',')
            .filter { it.isNotBlank() }

    /**
     * Remembers who was picked on the Timer when a run started here, or just before this phone
     * joined one, to put back when it ends ([takeStartingCrew]). Kept on this phone only.
     */
    fun saveStartingCrew(context: Context, ids: List<String>) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit {
            putString(KEY_STARTING, ids.joinToString(","))
        }
    }

    /** Who was picked when the run started ([saveStartingCrew]), once; null when nothing is kept. */
    fun takeStartingCrew(context: Context): List<String>? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val saved = prefs.getString(KEY_STARTING, null) ?: return null
        prefs.edit { remove(KEY_STARTING) }
        return saved.split(',').filter { it.isNotBlank() }
    }

    /** Remembers who was picked on the Timer, for the next run. Kept on this phone only. */
    fun saveLastCrew(context: Context, ids: List<String>) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit {
            putString(KEY_LAST, ids.joinToString(","))
        }
    }
}
