package dev.wolsey.windowtimer.data.store

import android.content.Context
import androidx.room.withTransaction
import dev.wolsey.windowtimer.data.db.AppDatabase
import dev.wolsey.windowtimer.data.db.Visit
import dev.wolsey.windowtimer.data.visitPeopleFromRuns
import kotlinx.coroutines.flow.Flow

object VisitStore {

    /** Every visit, most recent arrival first. Updates by itself when visits change. */
    fun visits(context: Context): Flow<List<Visit>> =
        AppDatabase.get(context).visitDao().observeAll()

    /** The latest visit to this job that's still open, or null. Updates by itself. */
    fun openVisit(context: Context, jobName: String): Flow<Visit?> =
        AppDatabase.get(context).visitDao().observeOpenVisit(jobName.trim())

    /** Adds a visit from the past, linking any unattached runs for that job that started during it. */
    suspend fun add(context: Context, visit: Visit): Unit = outlivingCaller(context) {
        val db = AppDatabase.get(context)
        db.withTransaction {
            val clean = visit.copy(jobName = visit.jobName.trim())
            val id = db.visitDao().insert(clean)
            db.runDao().attachRunsInRange(clean.jobName, id, clean.arrivedAt, clean.departedAt)
            refreshPeopleFromRuns(db, id)
        }
    }

    /**
     * Sets who was at a visit to everyone who worked its runs. A visit with no runs keeps
     * the people it has. Call inside a transaction that changed the visit's runs.
     */
    suspend fun refreshPeopleFromRuns(db: AppDatabase, visitId: Long) {
        val visit = db.visitDao().getById(visitId) ?: return
        val runs = db.runDao().forVisit(visitId)
        if (runs.isEmpty()) return
        // Without an owner, runs with no crew have nobody to count as.
        val ownerId = db.personDao().findOwner()?.id ?: 0L
        val ids = visitPeopleFromRuns(runs, ownerId).filter { it != 0L }
        val people = Visit.encodePeople(ids)
        if (people != visit.people) db.visitDao().update(visit.copy(people = people))
    }

    /**
     * Sets who's at a visit from the crew chips, but only before any run is saved to it;
     * after that its people come from its runs.
     */
    suspend fun setPeopleIfNoRuns(
        context: Context, visitId: Long, people: List<Long>
    ): Unit = outlivingCaller(context) {
        val db = AppDatabase.get(context)
        db.withTransaction {
            val visit = db.visitDao().getById(visitId) ?: return@withTransaction
            if (db.runDao().forVisit(visitId).isNotEmpty()) return@withTransaction
            val encoded = Visit.encodePeople(people)
            if (encoded != visit.people) db.visitDao().update(visit.copy(people = encoded))
        }
    }

    /** Records arriving at a job, with the people who are there. */
    suspend fun markArrival(
        context: Context,
        jobName: String,
        people: List<Long>,
        at: Long = System.currentTimeMillis()
    ): Unit = outlivingCaller(context) {
        AppDatabase.get(context).visitDao().insert(
            Visit(
                jobName = jobName.trim(),
                arrivedAt = at,
                people = Visit.encodePeople(people)
            )
        )
    }

    /** Records leaving a job that was previously marked as arrived. */
    suspend fun markDeparture(
        context: Context,
        visit: Visit,
        at: Long = System.currentTimeMillis()
    ): Unit = outlivingCaller(context) {
        AppDatabase.get(context).visitDao().update(visit.copy(departedAt = at))
    }

    /** Saves changes to a visit, such as corrected times. It's matched by its id. */
    suspend fun update(context: Context, visit: Visit): Unit = outlivingCaller(context) {
        AppDatabase.get(context).visitDao().update(visit)
    }

    /** Deletes a visit. Any runs that belonged to it are kept, just no longer linked. */
    suspend fun delete(context: Context, visit: Visit): Unit = outlivingCaller(context) {
        val db = AppDatabase.get(context)
        db.withTransaction {
            db.runDao().detachFromVisit(visit.id)
            db.visitDao().delete(visit)
        }
    }
}