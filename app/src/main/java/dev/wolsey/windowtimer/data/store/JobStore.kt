package dev.wolsey.windowtimer.data.store

import android.content.Context
import androidx.room.withTransaction
import dev.wolsey.windowtimer.data.Breakdown
import dev.wolsey.windowtimer.data.db.AppDatabase
import dev.wolsey.windowtimer.data.db.Ids
import dev.wolsey.windowtimer.data.db.Job
import dev.wolsey.windowtimer.data.db.JobKind
import dev.wolsey.windowtimer.data.sync.EditClock
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Saved jobs: saving, renaming, linking, converting and deleting. Saving a job links the runs and
 * visits saved under its name, and renaming keeps them. Its writes stamp the edit time, mark rows
 * for sync, and finish even if the screen closes.
 */
object JobStore {

    /** Every saved job, most recently saved first. Updates by itself when jobs change. */
    fun jobs(context: Context): Flow<List<Job>> =
        AppDatabase.get(context).jobDao().observeAll()

    /** Every job's current name by id, deleted jobs too, for showing a run's or visit's job. */
    internal fun namesById(context: Context): Flow<Map<String, String>> =
        AppDatabase.get(context).jobDao().observeAllIncludingDeleted().map { jobs -> jobs.associate { it.id to it.name } }

    /**
     * The job a run or visit saved under [name] belongs to: [previous] if that job still has
     * this name (even if it's been deleted since), otherwise the saved job with this name, or
     * none.
     */
    internal suspend fun resolve(db: AppDatabase, name: String, previous: String?): String? {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return null
        previous?.let { db.jobDao().findById(it) }
            ?.takeIf { it.name.equals(trimmed, ignoreCase = true) }
            ?.let { return it.id }
        return db.jobDao().findByName(trimmed)?.id
    }

    /** Saves a job. A job with the same name (ignoring case) is replaced. */
    suspend fun save(context: Context, job: Job): Unit = outlivingCaller(context) {
        val db = AppDatabase.get(context)
        db.withTransaction {
            val now = EditClock.now()
            val existing = db.jobDao().findByName(job.name)
            if (existing != null) {
                db.jobDao().update(
                    job.copy(
                        id = existing.id, kind = existing.kind, linkedJobId = existing.linkedJobId,
                        editedAt = now, deleted = false, dirty = true
                    )
                )
            } else {
                val id = Ids.new()
                db.jobDao().insert(job.copy(id = id, editedAt = now, deleted = false, dirty = true))
                linkRecords(db, id, job.name, now)
            }
        }
    }

    /**
     * Replaces [original] with [updated], which may have a new name. Its runs and visits are
     * linked by id, so they follow a rename. Returns false, changing nothing, if the new
     * name belongs to a different job.
     */
    suspend fun update(
        context: Context, original: Job, updated: Job
    ): Boolean = outlivingCaller(context) {
        val db = AppDatabase.get(context)
        db.withTransaction {
            val clash = db.jobDao().findByName(updated.name)
            if (clash != null && clash.id != original.id) {
                return@withTransaction false
            }
            val now = EditClock.now()
            db.jobDao().update(updated.copy(id = original.id, editedAt = now, dirty = true))
            if (!original.name.equals(updated.name, ignoreCase = true)) {
                linkRecords(db, original.id, updated.name, now)
            }
            relink(db, original.id, original.linkedJobId, updated.linkedJobId, now)
            true
        }
    }

    /** Marks a job deleted, with its notes. Its runs and visits keep it, by name. */
    suspend fun delete(context: Context, job: Job): Unit = outlivingCaller(context) {
        val db = AppDatabase.get(context)
        db.withTransaction {
            val now = EditClock.now()
            db.jobDao().clearLinksTo(job.id, now)
            db.jobNoteDao().markDeletedForJob(job.id, now)
            db.jobDao().markDeleted(job.id, now)
        }
    }

    /**
     * Turns a construction job into a standard one: its kind changes and its Construction
     * window counts become Standard counts, with the same numbers. Runs and visits are
     * left alone.
     */
    suspend fun convertToStandard(context: Context, job: Job): Unit = outlivingCaller(context) {
        val db = AppDatabase.get(context)
        db.withTransaction {
            val current = db.jobDao().findById(job.id) ?: return@withTransaction
            val standard = db.windowTypeDao().findStandard()
            val breakdown = if (standard == null) current.breakdown else Breakdown.encode(
                Breakdown.convertType(Breakdown.decode(current.breakdown), "Construction", standard)
            )
            db.jobDao().update(
                current.copy(kind = JobKind.STANDARD, breakdown = breakdown, editedAt = EditClock.now(), dirty = true)
            )
        }
    }

    /** Runs and visits saved under [name] with no job now belong to the job [id]. */
    private suspend fun linkRecords(db: AppDatabase, id: String, name: String, now: Long) {
        db.runDao().linkJob(id, name.trim(), now)
        db.visitDao().linkJob(id, name.trim(), now)
    }

    /** Makes the link between two jobs point both ways, and drops any older partners' links. */
    private suspend fun relink(db: AppDatabase, id: String, old: String?, new: String?, now: Long) {
        if (old == new) return
        val dao = db.jobDao()
        old?.let { dao.setLink(it, null, now) }
        new?.let { partnerId ->
            // Whoever the new partner was linked to loses that link.
            dao.findById(partnerId)?.linkedJobId
                ?.takeIf { it != id }
                ?.let { dao.setLink(it, null, now) }
            dao.setLink(partnerId, id, now)
        }
    }
}
