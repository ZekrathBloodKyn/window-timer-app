package dev.wolsey.windowtimer.data.store

import android.content.Context
import androidx.room.withTransaction
import dev.wolsey.windowtimer.data.db.AppDatabase
import dev.wolsey.windowtimer.data.db.Visit
import dev.wolsey.windowtimer.data.db.VisitPerson
import dev.wolsey.windowtimer.data.db.VisitPersonRow
import dev.wolsey.windowtimer.data.db.VisitRow
import dev.wolsey.windowtimer.data.visitPeopleFromRuns
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

object VisitStore {

    /** Every visit, most recent arrival first. Updates by itself when visits change. */
    fun visits(context: Context): Flow<List<Visit>> =
        AppDatabase.get(context).visitDao().observeAll().map { list -> list.map { it.toVisit() } }

    /** The latest visit to this job that's still open, or null. Updates by itself. */
    fun openVisit(context: Context, jobName: String): Flow<Visit?> =
        AppDatabase.get(context).visitDao().observeOpenVisit(jobName.trim()).map { it?.toVisit() }

    /**
     * Who was at a visit, ready to save: each person once, with the name of anyone still in
     * the app filled in, and anyone who isn't kept by the name they had, without a link.
     */
    private suspend fun named(db: AppDatabase, people: List<VisitPerson>): List<VisitPerson> {
        val live = db.personDao().everyone().associateBy { it.id }
        return people.map { p ->
            val person = p.personId?.let { live[it] }
            if (person != null) VisitPerson(person.id, person.name) else VisitPerson(null, p.name)
        }.distinct()
    }

    /** Replaces a visit's people rows; [people] should come from [named]. */
    private suspend fun writePeople(db: AppDatabase, visitId: Long, people: List<VisitPerson>) {
        db.visitDao().deletePeople(visitId)
        db.visitDao().insertPeople(people.mapIndexed { i, p -> VisitPersonRow(visitId, i, p.personId, p.name) })
    }

    /** Adds a visit from the past, linking any unattached runs for that job that started during it. */
    suspend fun add(context: Context, visit: Visit): Unit = outlivingCaller(context) {
        val db = AppDatabase.get(context)
        db.withTransaction {
            val clean = visit.copy(jobName = visit.jobName.trim())
            val id = db.visitDao().insert(clean.toRow())
            writePeople(db, id, named(db, clean.people))
            db.runDao().attachRunsInRange(clean.jobName, id, clean.arrivedAt, clean.departedAt)
            refreshPeopleFromRuns(db, id)
        }
    }

    /**
     * Sets who was at a visit to everyone who worked its runs. A visit with no runs keeps
     * the people it has. Call inside a transaction that changed the visit's runs.
     */
    suspend fun refreshPeopleFromRuns(db: AppDatabase, visitId: Long) {
        val visit = db.visitDao().getById(visitId)?.toVisit() ?: return
        val runs = db.runDao().forVisit(visitId).map { it.toRun() }
        if (runs.isEmpty()) return
        // Without an owner, runs with no crew have nobody to count as.
        val ownerId = db.personDao().findOwner()?.id ?: 0L
        val ids = visitPeopleFromRuns(runs, ownerId).filter { it != 0L }
        // Someone deleted since has a stand-in id below zero; keep them by name.
        val names = runs.flatMap { it.crew }.associate { it.personId to it.name }
        val people = named(db, ids.map { VisitPerson(it.takeIf { id -> id > 0 }, names[it].orEmpty()) })
        if (people != visit.people) writePeople(db, visitId, people)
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
            val visit = db.visitDao().getById(visitId)?.toVisit() ?: return@withTransaction
            if (db.runDao().forVisit(visitId).isNotEmpty()) return@withTransaction
            val named = named(db, Visit.peopleOf(people))
            if (named != visit.people) writePeople(db, visitId, named)
        }
    }

    /** Records arriving at a job, with the people who are there, and whether it's for sweeping. */
    suspend fun markArrival(
        context: Context,
        jobName: String,
        people: List<Long>,
        sweeping: Boolean = false,
        at: Long = System.currentTimeMillis()
    ): Unit = outlivingCaller(context) {
        val db = AppDatabase.get(context)
        db.withTransaction {
            val id = db.visitDao().insert(VisitRow(jobName.trim(), at, null, sweeping))
            writePeople(db, id, named(db, Visit.peopleOf(people)))
        }
    }

    /** Records leaving a job that was previously marked as arrived. */
    suspend fun markDeparture(
        context: Context,
        visit: Visit,
        at: Long = System.currentTimeMillis()
    ): Unit = outlivingCaller(context) {
        AppDatabase.get(context).visitDao().update(visit.toRow().copy(departedAt = at))
    }

    /** Marks a visit as a sweeping visit, or not. */
    suspend fun setSweeping(context: Context, visitId: Long, sweeping: Boolean): Unit = outlivingCaller(context) {
        AppDatabase.get(context).visitDao().setSweeping(visitId, sweeping)
    }

    /** Saves changes to a visit, such as corrected times. It's matched by its id. */
    suspend fun update(context: Context, visit: Visit): Unit = outlivingCaller(context) {
        val db = AppDatabase.get(context)
        db.withTransaction {
            db.visitDao().update(visit.toRow())
            writePeople(db, visit.id, named(db, visit.people))
        }
    }

    /** Deletes a visit. Any runs that belonged to it are kept, just no longer linked. */
    suspend fun delete(context: Context, visit: Visit): Unit = outlivingCaller(context) {
        val db = AppDatabase.get(context)
        db.withTransaction {
            db.runDao().detachFromVisit(visit.id)
            db.visitDao().deleteById(visit.id)
        }
    }
}