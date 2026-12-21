package dev.wolsey.windowtimer.data.store

import android.content.Context
import androidx.room.withTransaction
import dev.wolsey.windowtimer.data.Breakdown
import dev.wolsey.windowtimer.data.db.AppDatabase
import dev.wolsey.windowtimer.data.db.Job
import dev.wolsey.windowtimer.data.db.JobKind
import kotlinx.coroutines.flow.Flow

object JobStore {

    /** Every saved job, most recently saved first. Updates by itself when jobs change. */
    fun jobs(context: Context): Flow<List<Job>> =
        AppDatabase.get(context).jobDao().observeAll()

    /** Saves a job. A job with the same name (ignoring case) is replaced. */
    suspend fun save(context: Context, job: Job): Unit = outlivingCaller(context) {
        val db = AppDatabase.get(context)
        db.withTransaction {
            val existing = db.jobDao().findByName(job.name)
            if (existing != null) {
                db.jobDao().update(
                    job.copy(id = existing.id, kind = existing.kind, linkedJobId = existing.linkedJobId)
                )
            } else {
                db.jobDao().insert(job)
            }
        }
    }

    /**
     * Replaces [original] with [updated], which may have a new name. If the name changed,
     * the job's recorded runs are moved to the new name in the same step.
     * Returns false, changing nothing, if the new name belongs to a different job.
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
            db.jobDao().update(updated.copy(id = original.id))
            if (original.name != updated.name) {
                db.runDao().renameJob(original.name, updated.name)
                db.visitDao().renameJob(original.name, updated.name)
            }
            relink(db, original.id, original.linkedJobId, updated.linkedJobId)
            true
        }
    }

    suspend fun delete(context: Context, job: Job): Unit = outlivingCaller(context) {
        val db = AppDatabase.get(context)
        db.withTransaction {
            db.jobDao().clearLinksTo(job.id)
            db.jobNoteDao().deleteForJob(job.id)
            db.jobDao().deleteById(job.id)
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
            db.jobDao().update(current.copy(kind = JobKind.STANDARD, breakdown = breakdown))
        }
    }

    /** Makes the link between two jobs point both ways, and drops any older partners' links. */
    private suspend fun relink(db: AppDatabase, id: Long, old: Long?, new: Long?) {
        if (old == new) return
        val dao = db.jobDao()
        old?.let { dao.setLink(it, null) }
        new?.let { partnerId ->
            // Whoever the new partner was linked to loses that link.
            dao.findById(partnerId)?.linkedJobId
                ?.takeIf { it != id }
                ?.let { dao.setLink(it, null) }
            dao.setLink(partnerId, id)
        }
    }
}