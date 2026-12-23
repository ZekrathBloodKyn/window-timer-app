package dev.wolsey.windowtimer.data.store

import android.content.Context
import androidx.room.withTransaction
import dev.wolsey.windowtimer.data.CrewMember
import dev.wolsey.windowtimer.data.db.AppDatabase
import dev.wolsey.windowtimer.data.db.Ids
import dev.wolsey.windowtimer.data.db.Run
import dev.wolsey.windowtimer.data.db.RunCrewRow
import dev.wolsey.windowtimer.data.sync.EditClock
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

/**
 * Finished runs and their crews. Saving a run fills in its job, its visit and who was at the visit.
 * Its writes stamp the edit time, mark rows for sync, and finish even if the screen closes.
 */
object RunStore {

    /**
     * Every run, newest first, each under its job's current name (a job renamed since keeps
     * its runs). Updates by itself when runs or jobs change.
     */
    fun runs(context: Context): Flow<List<Run>> = combine(
        AppDatabase.get(context).runDao().observeAll(),
        JobStore.namesById(context)
    ) { runs, names ->
        runs.map { it.toRun(it.run.jobId?.let(names::get) ?: it.run.jobName) }
    }

    /** Saves a new run and its crew, linked to its job, and returns its id. */
    /** Saves [run] under its own id when it has one (a shared timer's run), otherwise a new one. */
    private suspend fun insert(db: AppDatabase, run: Run, jobId: String?): String {
        val id = run.id.ifEmpty { Ids.new() }
        db.runDao().insert(run.copy(id = id).toRow(jobId, EditClock.now()))
        writeCrew(db, id, run.crew)
        return id
    }

    /**
     * Replaces a run's crew rows. Everyone is linked to their person, deleted people too;
     * a stand-in id from [RunCrewRow.toMember] matches nobody, so they stay unlinked.
     */
    private suspend fun writeCrew(db: AppDatabase, runId: String, crew: List<CrewMember>) {
        val known = db.personDao().everyone().map { it.id }.toSet()
        db.runDao().deleteCrew(runId)
        db.runDao().insertCrew(crew.mapIndexed { i, m ->
            RunCrewRow.of(runId, i, m, m.personId.takeIf { it in known })
        })
    }

    private const val ATTACH_WINDOW_MS = 24 * 60 * 60 * 1000L

    /**
     * Adds a run, linking it to the job's latest recent visit when there is one.
     */
    suspend fun add(context: Context, run: Run): Unit = outlivingCaller(context) {
        val db = AppDatabase.get(context)
        db.withTransaction {
            val name = run.jobName.trim()
            val jobId = JobStore.resolve(db, name, null)
            val visit = if (run.visitId == null && name.isNotEmpty()) {
                db.visitDao().findAttachable(jobId, name, run.startedAt - ATTACH_WINDOW_MS)?.visit
            } else null
            insert(db, if (visit != null) run.copy(visitId = visit.id) else run, jobId)
            if (visit != null) VisitStore.refreshPeopleFromRuns(db, visit.id)
        }
    }

    /** Adds a run from the past, linking it to the visit that was in progress at its start. */
    suspend fun addHistorical(context: Context, run: Run): Unit = outlivingCaller(context) {
        val db = AppDatabase.get(context)
        db.withTransaction {
            val name = run.jobName.trim()
            val jobId = JobStore.resolve(db, name, null)
            val visit = if (name.isNotEmpty()) {
                db.visitDao().findContaining(jobId, name, run.startedAt)?.visit
            } else null
            insert(db, if (visit != null) run.copy(visitId = visit.id) else run, jobId)
            if (visit != null) VisitStore.refreshPeopleFromRuns(db, visit.id)
        }
    }

    /**
     * Saves changes to a run. It's matched by its id, which edits don't change. Its visit's
     * people follow its crew, and so do those of a visit it was moved off.
     */
    suspend fun update(context: Context, run: Run): Unit = outlivingCaller(context) {
        val db = AppDatabase.get(context)
        db.withTransaction {
            val before = db.runDao().getById(run.id)?.run
            val jobId = JobStore.resolve(db, run.jobName, before?.jobId)
            db.runDao().update(run.toRow(jobId, EditClock.now()))
            writeCrew(db, run.id, run.crew)
            setOfNotNull(before?.visitId, run.visitId)
                .forEach { VisitStore.refreshPeopleFromRuns(db, it) }
        }
    }

    /** Marks a run deleted. Its visit's people are worked out again from the runs it has left. */
    suspend fun delete(context: Context, run: Run): Unit = outlivingCaller(context) {
        val db = AppDatabase.get(context)
        db.withTransaction {
            db.runDao().markDeleted(run.id, EditClock.now())
            run.visitId?.let { VisitStore.refreshPeopleFromRuns(db, it) }
        }
    }
}
