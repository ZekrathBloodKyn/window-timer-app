package dev.wolsey.windowtimer.data.store

import android.content.Context
import androidx.room.withTransaction
import dev.wolsey.windowtimer.data.CrewMember
import dev.wolsey.windowtimer.data.db.AppDatabase
import dev.wolsey.windowtimer.data.db.Run
import dev.wolsey.windowtimer.data.db.RunCrewRow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

object RunStore {

    /** Every run, newest first. Updates by itself when runs change. */
    fun runs(context: Context): Flow<List<Run>> =
        AppDatabase.get(context).runDao().observeAll().map { list -> list.map { it.toRun() } }

    /** Saves a new run and its crew, and returns its id. */
    private suspend fun insert(db: AppDatabase, run: Run): Long {
        val id = db.runDao().insert(run.toRow())
        writeCrew(db, id, run.crew)
        return id
    }

    /**
     * Replaces a run's crew rows. Anyone who's no longer in the app (deleted since, or a
     * stand-in id from [RunCrewRow.toMember]) is kept by name, without a link.
     */
    private suspend fun writeCrew(db: AppDatabase, runId: Long, crew: List<CrewMember>) {
        val live = db.personDao().everyone().map { it.id }.toSet()
        db.runDao().deleteCrew(runId)
        db.runDao().insertCrew(crew.mapIndexed { i, m ->
            RunCrewRow.of(runId, i, m, m.personId.takeIf { it in live })
        })
    }

    private const val ATTACH_WINDOW_MS = 24 * 60 * 60 * 1000L

    /**
     * Adds a run, linking it to the job's latest recent visit when there is one.
     */
    suspend fun add(context: Context, run: Run): Unit = outlivingCaller(context) {
        val db = AppDatabase.get(context)
        db.withTransaction {
            val visit = if (run.visitId == null && run.jobName.isNotBlank()) {
                db.visitDao().findAttachable(run.jobName.trim(), run.startedAt - ATTACH_WINDOW_MS)?.visit
            } else null

            insert(db, if (visit != null) run.copy(visitId = visit.id) else run)
            if (visit != null) VisitStore.refreshPeopleFromRuns(db, visit.id)
        }
    }

    /** Adds a run from the past, linking it to the visit that was in progress at its start. */
    suspend fun addHistorical(context: Context, run: Run): Unit = outlivingCaller(context) {
        val db = AppDatabase.get(context)
        db.withTransaction {
            val visit = if (run.jobName.isNotBlank()) {
                db.visitDao().findContaining(run.jobName.trim(), run.startedAt)?.visit
            } else null

            insert(db, if (visit != null) run.copy(visitId = visit.id) else run)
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
            db.runDao().update(run.toRow())
            writeCrew(db, run.id, run.crew)
            setOfNotNull(before?.visitId, run.visitId)
                .forEach { VisitStore.refreshPeopleFromRuns(db, it) }
        }
    }

    /** Deletes a run. Its visit's people are worked out again from the runs it has left. */
    suspend fun delete(context: Context, run: Run): Unit = outlivingCaller(context) {
        val db = AppDatabase.get(context)
        db.withTransaction {
            db.runDao().deleteById(run.id)
            run.visitId?.let { VisitStore.refreshPeopleFromRuns(db, it) }
        }
    }
}