package dev.wolsey.windowtimer.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction

/** A row's sync columns, to decide whether a pulled record replaces it. */
data class LocalEdit(val editedAt: Long, val dirty: Boolean)

/**
 * What the sync engine reads and writes. Everything else goes through the stores. Pulled
 * records are written as they came (not dirty), replacing the row and its child rows.
 */
@Dao
interface SyncDao {

    // ---- Push: rows changed on this phone

    @Query("SELECT * FROM people WHERE dirty = 1")
    suspend fun dirtyPeople(): List<Person>

    @Query("SELECT * FROM window_types WHERE dirty = 1")
    suspend fun dirtyTypes(): List<WindowType>

    @Query("SELECT * FROM jobs WHERE dirty = 1")
    suspend fun dirtyJobs(): List<Job>

    @Query("SELECT * FROM job_notes WHERE dirty = 1")
    suspend fun dirtyNotes(): List<JobNote>

    @Transaction
    @Query("SELECT * FROM visits WHERE dirty = 1")
    suspend fun dirtyVisits(): List<VisitWithPeople>

    @Transaction
    @Query("SELECT * FROM runs WHERE dirty = 1")
    suspend fun dirtyRuns(): List<RunWithCrew>

    @Transaction
    @Query("SELECT * FROM crews WHERE dirty = 1")
    suspend fun dirtyCrews(): List<SavedCrewWithMembers>

    @Query(
        "SELECT (SELECT COUNT(*) FROM people WHERE dirty = 1) + (SELECT COUNT(*) FROM window_types WHERE dirty = 1)" +
                " + (SELECT COUNT(*) FROM jobs WHERE dirty = 1) + (SELECT COUNT(*) FROM job_notes WHERE dirty = 1)" +
                " + (SELECT COUNT(*) FROM visits WHERE dirty = 1) + (SELECT COUNT(*) FROM runs WHERE dirty = 1)" +
                " + (SELECT COUNT(*) FROM crews WHERE dirty = 1)"
    )
    suspend fun dirtyCount(): Int

    // Sent and accepted: no longer dirty, unless it changed again while it was being sent.
    @Query("UPDATE people SET dirty = 0 WHERE id = :id AND editedAt = :editedAt")
    suspend fun sentPerson(id: String, editedAt: Long)

    @Query("UPDATE window_types SET dirty = 0 WHERE id = :id AND editedAt = :editedAt")
    suspend fun sentType(id: String, editedAt: Long)

    @Query("UPDATE jobs SET dirty = 0 WHERE id = :id AND editedAt = :editedAt")
    suspend fun sentJob(id: String, editedAt: Long)

    @Query("UPDATE job_notes SET dirty = 0 WHERE id = :id AND editedAt = :editedAt")
    suspend fun sentNote(id: String, editedAt: Long)

    @Query("UPDATE visits SET dirty = 0 WHERE id = :id AND editedAt = :editedAt")
    suspend fun sentVisit(id: String, editedAt: Long)

    @Query("UPDATE runs SET dirty = 0 WHERE id = :id AND editedAt = :editedAt")
    suspend fun sentRun(id: String, editedAt: Long)

    @Query("UPDATE crews SET dirty = 0 WHERE id = :id AND editedAt = :editedAt")
    suspend fun sentCrew(id: String, editedAt: Long)

    // ---- Pull: the local copy of a record, if any

    @Query("SELECT editedAt, dirty FROM people WHERE id = :id")
    suspend fun personEdit(id: String): LocalEdit?

    @Query("SELECT editedAt, dirty FROM window_types WHERE id = :id")
    suspend fun typeEdit(id: String): LocalEdit?

    @Query("SELECT editedAt, dirty FROM jobs WHERE id = :id")
    suspend fun jobEdit(id: String): LocalEdit?

    @Query("SELECT editedAt, dirty FROM job_notes WHERE id = :id")
    suspend fun noteEdit(id: String): LocalEdit?

    @Query("SELECT editedAt, dirty FROM visits WHERE id = :id")
    suspend fun visitEdit(id: String): LocalEdit?

    @Query("SELECT editedAt, dirty FROM runs WHERE id = :id")
    suspend fun runEdit(id: String): LocalEdit?

    @Query("SELECT editedAt, dirty FROM crews WHERE id = :id")
    suspend fun crewEdit(id: String): LocalEdit?

    @Query("SELECT isOwner FROM people WHERE id = :id")
    suspend fun isOwner(id: String): Boolean?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putPerson(person: Person)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putType(type: WindowType)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putJob(job: Job)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putNote(note: JobNote)

    // Replacing a run, visit or crew also removes its child rows (their foreign keys
    // cascade), so put them back afterwards.
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putVisit(visit: VisitRow)

    @Insert
    suspend fun putVisitPeople(rows: List<VisitPersonRow>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putRun(run: RunRow)

    @Insert
    suspend fun putRunCrew(rows: List<RunCrewRow>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putCrew(crew: SavedCrewRow)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun putCrewMembers(rows: List<SavedCrewMemberRow>)

    // ---- Cursors

    @Query("SELECT * FROM sync_state WHERE collection = :collection")
    suspend fun cursor(collection: String): SyncState?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun setCursor(state: SyncState)

    @Query("DELETE FROM sync_state")
    suspend fun clearCursors()

    // ---- The owner: the person this phone's user is

    @Query("SELECT * FROM people WHERE isOwner = 1 LIMIT 1")
    suspend fun owner(): Person?

    @Query("SELECT * FROM people WHERE userId = :userId AND deleted = 0 LIMIT 1")
    suspend fun personForUser(userId: String): Person?

    @Query("UPDATE people SET isOwner = (id = :id)")
    suspend fun makeOwner(id: String)

    // ---- Merging a record into another with the same name (see SyncEngine.adopt)

    @Query("UPDATE runs SET jobId = :to, editedAt = :at, dirty = 1 WHERE jobId = :from")
    suspend fun moveRunsToJob(from: String, to: String, at: Long)

    @Query("UPDATE visits SET jobId = :to, editedAt = :at, dirty = 1 WHERE jobId = :from")
    suspend fun moveVisitsToJob(from: String, to: String, at: Long)

    @Query("UPDATE job_notes SET jobId = :to, editedAt = :at, dirty = 1 WHERE jobId = :from")
    suspend fun moveNotesToJob(from: String, to: String, at: Long)

    @Query("UPDATE jobs SET linkedJobId = :to, editedAt = :at, dirty = 1 WHERE linkedJobId = :from")
    suspend fun moveJobLinks(from: String, to: String, at: Long)

    @Query("UPDATE runs SET editedAt = :at, dirty = 1 WHERE id IN (SELECT runId FROM run_crew WHERE personId = :from)")
    suspend fun touchRunsWithPerson(from: String, at: Long)

    @Query("UPDATE run_crew SET personId = :to WHERE personId = :from")
    suspend fun moveRunCrew(from: String, to: String)

    @Query("UPDATE visits SET editedAt = :at, dirty = 1 WHERE id IN (SELECT visitId FROM visit_people WHERE personId = :from)")
    suspend fun touchVisitsWithPerson(from: String, at: Long)

    @Query("UPDATE visit_people SET personId = :to WHERE personId = :from")
    suspend fun moveVisitPeople(from: String, to: String)

    @Query("UPDATE crews SET editedAt = :at, dirty = 1 WHERE id IN (SELECT crewId FROM crew_members WHERE personId = :from)")
    suspend fun touchCrewsWithPerson(from: String, at: Long)

    // A crew that already had both keeps one.
    @Query("UPDATE OR IGNORE crew_members SET personId = :to WHERE personId = :from")
    suspend fun moveCrewMembers(from: String, to: String)

    @Query("DELETE FROM crew_members WHERE personId = :from")
    suspend fun dropCrewMembers(from: String)

    @Query("UPDATE people SET deleted = 1, isOwner = 0, editedAt = :at, dirty = 1 WHERE id = :id")
    suspend fun retirePerson(id: String, at: Long)

    @Query("UPDATE window_types SET deleted = 1, isStandard = 0, editedAt = :at, dirty = 1 WHERE id = :id")
    suspend fun retireType(id: String, at: Long)

    @Query("UPDATE jobs SET deleted = 1, editedAt = :at, dirty = 1 WHERE id = :id")
    suspend fun retireJob(id: String, at: Long)

    @Query("UPDATE crews SET deleted = 1, editedAt = :at, dirty = 1 WHERE id = :id")
    suspend fun retireCrew(id: String, at: Long)

    // Window type ids live inside JSON; these find the rows that mention one.
    @Query("SELECT * FROM jobs WHERE breakdown LIKE '%' || :id || '%'")
    suspend fun jobsMentioning(id: String): List<Job>

    @Query("SELECT * FROM runs WHERE breakdown LIKE '%' || :id || '%' OR plannedBreakdown LIKE '%' || :id || '%' OR id IN (SELECT runId FROM run_crew WHERE counts LIKE '%' || :id || '%')")
    suspend fun runsMentioning(id: String): List<RunRow>

    @Query("SELECT * FROM run_crew WHERE counts LIKE '%' || :id || '%'")
    suspend fun crewRowsMentioning(id: String): List<RunCrewRow>

    @Query("SELECT * FROM people WHERE typePaces LIKE '%' || :id || '%'")
    suspend fun peopleMentioning(id: String): List<Person>

    @androidx.room.Update
    suspend fun updateCrewRow(row: RunCrewRow)
}
