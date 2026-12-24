package dev.wolsey.windowtimer.data.store

import android.content.Context
import androidx.room.withTransaction
import dev.wolsey.windowtimer.data.db.AppDatabase
import dev.wolsey.windowtimer.data.db.Ids
import dev.wolsey.windowtimer.data.db.Visit
import dev.wolsey.windowtimer.data.db.VisitPerson
import dev.wolsey.windowtimer.data.db.VisitPersonRow
import dev.wolsey.windowtimer.data.db.VisitRow
import dev.wolsey.windowtimer.data.sync.EditClock
import dev.wolsey.windowtimer.data.visitPeopleFromRuns
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map

/**
 * Visits: marking arrival and departure, sweeping, and edits from History. Its writes stamp the
 * edit time, mark rows for sync, and finish even if the screen closes.
 */
object VisitStore {

    /**
     * Every visit, most recent arrival first, each under its job's current name. Updates by
     * itself when visits or jobs change.
     */
    fun visits(context: Context): Flow<List<Visit>> = combine(
        AppDatabase.get(context).visitDao().observeAll(),
        JobStore.namesById(context)
    ) { visits, names ->
        visits.map { it.toVisit(it.visit.jobId?.let(names::get) ?: it.visit.jobName) }
    }

    /** The latest visit to this job that's still open, or null. Updates by itself. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun openVisit(context: Context, jobName: String): Flow<Visit?> {
        val db = AppDatabase.get(context)
        val name = jobName.trim()
        return db.jobDao().observeByName(name).flatMapLatest { job ->
            db.visitDao().observeOpenVisit(job?.id, name).map { it?.toVisit(job?.name ?: it.visit.jobName) }
        }
    }

    /**
     * Who was at a visit, ready to save: each person once, with the name of anyone in the
     * app filled in (deleted people too), and anyone who isn't kept by the name they had,
     * without a link.
     */
    private suspend fun named(db: AppDatabase, people: List<VisitPerson>): List<VisitPerson> {
        val known = db.personDao().everyone().associateBy { it.id }
        return people.map { p ->
            val person = p.personId?.let { known[it] }
            if (person != null) VisitPerson(person.id, person.name) else VisitPerson(null, p.name)
        }.distinct()
    }

    /** Replaces a visit's people rows; [people] should come from [named]. */
    private suspend fun writePeople(db: AppDatabase, visitId: String, people: List<VisitPerson>) {
        db.visitDao().deletePeople(visitId)
        db.visitDao().insertPeople(people.mapIndexed { i, p -> VisitPersonRow(visitId, i, p.personId, p.name) })
    }

    /** Adds a visit from the past, linking any unattached runs for that job that started during it. */
    suspend fun add(context: Context, visit: Visit): Unit = outlivingCaller(context) {
        val db = AppDatabase.get(context)
        db.withTransaction {
            val now = EditClock.now()
            val clean = visit.copy(jobName = visit.jobName.trim(), id = Ids.new())
            val jobId = JobStore.resolve(db, clean.jobName, null)
            db.visitDao().insert(clean.toRow(jobId, now))
            writePeople(db, clean.id, named(db, clean.people))
            db.runDao().attachRunsInRange(jobId, clean.jobName, clean.id, clean.arrivedAt, clean.departedAt, now)
            refreshPeopleFromRuns(db, clean.id)
        }
    }

    /**
     * Sets who was at a visit to everyone who worked its runs. A visit with no runs keeps
     * the people it has. Call inside a transaction that changed the visit's runs.
     */
    suspend fun refreshPeopleFromRuns(db: AppDatabase, visitId: String) {
        val visit = db.visitDao().getById(visitId)?.toVisit() ?: return
        val runs = db.runDao().forVisit(visitId).map { it.toRun() }
        if (runs.isEmpty()) return
        // Without an owner, runs with no crew have nobody to count as.
        val ownerId = db.personDao().findOwner()?.id.orEmpty()
        val ids = visitPeopleFromRuns(runs, ownerId).filter { it.isNotEmpty() }
        // Someone deleted before version 14 has a stand-in id; keep them by name.
        val names = runs.flatMap { it.crew }.associate { it.personId to it.name }
        val people = named(db, ids.map { VisitPerson(it.takeUnless(Ids::isStandIn), names[it].orEmpty()) })
        if (people != visit.people) {
            writePeople(db, visitId, people)
            db.visitDao().touch(visitId, EditClock.now())
        }
    }

    /**
     * Sets who's at a visit from the crew chips, but only before any run is saved to it;
     * after that its people come from its runs.
     */
    suspend fun setPeopleIfNoRuns(
        context: Context, visitId: String, people: List<String>
    ): Unit = outlivingCaller(context) {
        val db = AppDatabase.get(context)
        db.withTransaction {
            val visit = db.visitDao().getById(visitId)?.toVisit() ?: return@withTransaction
            if (db.runDao().forVisit(visitId).isNotEmpty()) return@withTransaction
            val named = named(db, Visit.peopleOf(people))
            if (named != visit.people) {
                writePeople(db, visitId, named)
                db.visitDao().touch(visitId, EditClock.now())
            }
        }
    }

    /** Records arriving at a job, with the people who are there, and whether it's for sweeping. */
    suspend fun markArrival(
        context: Context,
        jobName: String,
        people: List<String>,
        sweeping: Boolean = false,
        at: Long = System.currentTimeMillis()
    ): Unit = outlivingCaller(context) {
        val db = AppDatabase.get(context)
        db.withTransaction {
            val name = jobName.trim()
            val id = Ids.new()
            val jobId = JobStore.resolve(db, name, null)
            db.visitDao().insert(VisitRow(name, jobId, at, null, id, EditClock.now(), sweeping = sweeping))
            writePeople(db, id, named(db, Visit.peopleOf(people)))
        }
    }

    /**
     * [personId] marks their own arrival at an open visit someone else marked (a crew member
     * with the app, on their own phone).
     */
    suspend fun addPerson(context: Context, visitId: String, personId: String): Unit = outlivingCaller(context) {
        val db = AppDatabase.get(context)
        db.withTransaction {
            val visit = db.visitDao().getById(visitId)?.toVisit() ?: return@withTransaction
            if (personId in visit.personIds) return@withTransaction
            writePeople(db, visitId, named(db, visit.people + VisitPerson(personId)))
            db.visitDao().touch(visitId, EditClock.now())
        }
    }

    /** Records leaving a job that was previously marked as arrived. */
    suspend fun markDeparture(
        context: Context,
        visit: Visit,
        at: Long = System.currentTimeMillis()
    ): Unit = outlivingCaller(context) {
        val dao = AppDatabase.get(context).visitDao()
        val row = dao.getById(visit.id)?.visit ?: return@outlivingCaller
        dao.update(row.copy(departedAt = at, editedAt = EditClock.now(), dirty = true))
    }

    /** Marks a visit as a sweeping visit, or not. */
    suspend fun setSweeping(context: Context, visitId: String, sweeping: Boolean): Unit = outlivingCaller(context) {
        AppDatabase.get(context).visitDao().setSweeping(visitId, sweeping, EditClock.now())
    }

    /** Saves changes to a visit, such as corrected times. It's matched by its id. */
    suspend fun update(context: Context, visit: Visit): Unit = outlivingCaller(context) {
        val db = AppDatabase.get(context)
        db.withTransaction {
            val before = db.visitDao().getById(visit.id)?.visit
            val jobId = JobStore.resolve(db, visit.jobName, before?.jobId)
            db.visitDao().update(visit.toRow(jobId, EditClock.now()))
            writePeople(db, visit.id, named(db, visit.people))
        }
    }

    /** Marks a visit deleted. Any runs that belonged to it are kept, just no longer linked. */
    suspend fun delete(context: Context, visit: Visit): Unit = outlivingCaller(context) {
        val db = AppDatabase.get(context)
        db.withTransaction {
            val now = EditClock.now()
            db.runDao().detachFromVisit(visit.id, now)
            db.visitDao().markDeleted(visit.id, now)
        }
    }
}
