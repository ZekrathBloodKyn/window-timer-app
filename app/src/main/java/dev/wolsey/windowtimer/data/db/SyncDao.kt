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

    /** People changed on this phone and not sent yet. */
    @Query("SELECT * FROM people WHERE dirty = 1")
    suspend fun dirtyPeople(): List<Person>

    /** Window types changed on this phone and not sent yet. */
    @Query("SELECT * FROM window_types WHERE dirty = 1")
    suspend fun dirtyTypes(): List<WindowType>

    /** Jobs changed on this phone and not sent yet. */
    @Query("SELECT * FROM jobs WHERE dirty = 1")
    suspend fun dirtyJobs(): List<Job>

    /** Job notes changed on this phone and not sent yet. */
    @Query("SELECT * FROM job_notes WHERE dirty = 1")
    suspend fun dirtyNotes(): List<JobNote>

    /** Visits, with their people, changed on this phone and not sent yet. */
    @Transaction
    @Query("SELECT * FROM visits WHERE dirty = 1")
    suspend fun dirtyVisits(): List<VisitWithPeople>

    /** Runs, with their crews, changed on this phone and not sent yet. */
    @Transaction
    @Query("SELECT * FROM runs WHERE dirty = 1")
    suspend fun dirtyRuns(): List<RunWithCrew>

    /** Saved crews, with their members, changed on this phone and not sent yet. */
    @Transaction
    @Query("SELECT * FROM crews WHERE dirty = 1")
    suspend fun dirtyCrews(): List<SavedCrewWithMembers>

    /** How many rows are waiting to be sent, across every shared table. */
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

    /** Marks a window type sent, unless it changed again after the copy sent at [editedAt]. */
    @Query("UPDATE window_types SET dirty = 0 WHERE id = :id AND editedAt = :editedAt")
    suspend fun sentType(id: String, editedAt: Long)

    /** Marks a job sent, unless it changed again after the copy sent at [editedAt]. */
    @Query("UPDATE jobs SET dirty = 0 WHERE id = :id AND editedAt = :editedAt")
    suspend fun sentJob(id: String, editedAt: Long)

    /** Marks a note sent, unless it changed again after the copy sent at [editedAt]. */
    @Query("UPDATE job_notes SET dirty = 0 WHERE id = :id AND editedAt = :editedAt")
    suspend fun sentNote(id: String, editedAt: Long)

    /** Marks a visit sent, unless it changed again after the copy sent at [editedAt]. */
    @Query("UPDATE visits SET dirty = 0 WHERE id = :id AND editedAt = :editedAt")
    suspend fun sentVisit(id: String, editedAt: Long)

    /** Marks a run sent, unless it changed again after the copy sent at [editedAt]. */
    @Query("UPDATE runs SET dirty = 0 WHERE id = :id AND editedAt = :editedAt")
    suspend fun sentRun(id: String, editedAt: Long)

    /** Marks a crew sent, unless it changed again after the copy sent at [editedAt]. */
    @Query("UPDATE crews SET dirty = 0 WHERE id = :id AND editedAt = :editedAt")
    suspend fun sentCrew(id: String, editedAt: Long)

    // ---- Pull: the local copy of a record, if any

    /** This phone's edit time and dirty flag for a person, or null if it doesn't have it. */
    @Query("SELECT editedAt, dirty FROM people WHERE id = :id")
    suspend fun personEdit(id: String): LocalEdit?

    /** This phone's edit time and dirty flag for a window type, or null if it doesn't have it. */
    @Query("SELECT editedAt, dirty FROM window_types WHERE id = :id")
    suspend fun typeEdit(id: String): LocalEdit?

    /** This phone's edit time and dirty flag for a job, or null if it doesn't have it. */
    @Query("SELECT editedAt, dirty FROM jobs WHERE id = :id")
    suspend fun jobEdit(id: String): LocalEdit?

    /** This phone's edit time and dirty flag for a note, or null if it doesn't have it. */
    @Query("SELECT editedAt, dirty FROM job_notes WHERE id = :id")
    suspend fun noteEdit(id: String): LocalEdit?

    /** This phone's edit time and dirty flag for a visit, or null if it doesn't have it. */
    @Query("SELECT editedAt, dirty FROM visits WHERE id = :id")
    suspend fun visitEdit(id: String): LocalEdit?

    /** This phone's edit time and dirty flag for a run, or null if it doesn't have it. */
    @Query("SELECT editedAt, dirty FROM runs WHERE id = :id")
    suspend fun runEdit(id: String): LocalEdit?

    /** This phone's edit time and dirty flag for a crew, or null if it doesn't have it. */
    @Query("SELECT editedAt, dirty FROM crews WHERE id = :id")
    suspend fun crewEdit(id: String): LocalEdit?

    /** Whether the person [id] is this phone's owner, or null if there's no such person. */
    @Query("SELECT isOwner FROM people WHERE id = :id")
    suspend fun isOwner(id: String): Boolean?

    /** Writes a pulled person as it came, replacing this phone's copy. */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putPerson(person: Person)

    /** Writes a pulled window type as it came, replacing this phone's copy. */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putType(type: WindowType)

    /** Writes a pulled job as it came, replacing this phone's copy. */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putJob(job: Job)

    /** Writes a pulled note as it came, replacing this phone's copy. */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putNote(note: JobNote)

    // Replacing a run, visit or crew also removes its child rows (their foreign keys
    // cascade), so put them back afterwards.
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putVisit(visit: VisitRow)

    /** Puts back a pulled visit's people, after [putVisit]. */
    @Insert
    suspend fun putVisitPeople(rows: List<VisitPersonRow>)

    /** Writes a pulled run, replacing this phone's copy; its old crew rows go with it. */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putRun(run: RunRow)

    /** Puts back a pulled run's crew, after [putRun]. */
    @Insert
    suspend fun putRunCrew(rows: List<RunCrewRow>)

    /** Writes a pulled crew, replacing this phone's copy; its old members go with it. */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putCrew(crew: SavedCrewRow)

    /** Puts back a pulled crew's members, after [putCrew]. A member already there is skipped. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun putCrewMembers(rows: List<SavedCrewMemberRow>)

    // ---- Cursors

    /** How far this phone has pulled [collection], or null before its first pull. */
    @Query("SELECT * FROM sync_state WHERE collection = :collection")
    suspend fun cursor(collection: String): SyncState?

    /** Saves how far a collection has been pulled. */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun setCursor(state: SyncState)

    /**
     * Forgets every collection's cursor, so the next sync pulls everything. Used on sign-in and
     * sign-out.
     */
    @Query("DELETE FROM sync_state")
    suspend fun clearCursors()

    // ---- The owner: the person this phone's user is

    /** The owner, deleted or not. */
    @Query("SELECT * FROM people WHERE isOwner = 1 LIMIT 1")
    suspend fun owner(): Person?

    /** The person linked to the server account [userId], if this phone has them. */
    @Query("SELECT * FROM people WHERE userId = :userId AND deleted = 0 LIMIT 1")
    suspend fun personForUser(userId: String): Person?

    /** Makes [id] the owner and nobody else. */
    @Query("UPDATE people SET isOwner = (id = :id)")
    suspend fun makeOwner(id: String)

    // ---- Merging a record into another with the same name (see SyncEngine.adopt)

    /** Moves runs from the job [from] to the job [to], for merging two jobs with the same name. */
    @Query("UPDATE runs SET jobId = :to, editedAt = :at, dirty = 1 WHERE jobId = :from")
    suspend fun moveRunsToJob(from: String, to: String, at: Long)

    /** Moves visits from the job [from] to the job [to]. */
    @Query("UPDATE visits SET jobId = :to, editedAt = :at, dirty = 1 WHERE jobId = :from")
    suspend fun moveVisitsToJob(from: String, to: String, at: Long)

    /** Moves notes from the job [from] to the job [to]. */
    @Query("UPDATE job_notes SET jobId = :to, editedAt = :at, dirty = 1 WHERE jobId = :from")
    suspend fun moveNotesToJob(from: String, to: String, at: Long)

    /** Points jobs linked to [from] at [to] instead. */
    @Query("UPDATE jobs SET linkedJobId = :to, editedAt = :at, dirty = 1 WHERE linkedJobId = :from")
    suspend fun moveJobLinks(from: String, to: String, at: Long)

    /**
     * Marks every run [from] worked as changed, before [moveRunCrew] moves them to someone else.
     */
    @Query("UPDATE runs SET editedAt = :at, dirty = 1 WHERE id IN (SELECT runId FROM run_crew WHERE personId = :from)")
    suspend fun touchRunsWithPerson(from: String, at: Long)

    /** Moves [from]'s place in every run's crew to [to]. */
    @Query("UPDATE run_crew SET personId = :to WHERE personId = :from")
    suspend fun moveRunCrew(from: String, to: String)

    /** Marks every visit [from] was at as changed, before [moveVisitPeople]. */
    @Query("UPDATE visits SET editedAt = :at, dirty = 1 WHERE id IN (SELECT visitId FROM visit_people WHERE personId = :from)")
    suspend fun touchVisitsWithPerson(from: String, at: Long)

    /** Moves [from]'s place at every visit to [to]. */
    @Query("UPDATE visit_people SET personId = :to WHERE personId = :from")
    suspend fun moveVisitPeople(from: String, to: String)

    /** Marks every crew [from] is in as changed, before [moveCrewMembers]. */
    @Query("UPDATE crews SET editedAt = :at, dirty = 1 WHERE id IN (SELECT crewId FROM crew_members WHERE personId = :from)")
    suspend fun touchCrewsWithPerson(from: String, at: Long)

    // A crew that already had both keeps one.
    @Query("UPDATE OR IGNORE crew_members SET personId = :to WHERE personId = :from")
    suspend fun moveCrewMembers(from: String, to: String)

    /** Takes [from] out of every crew, for whatever [moveCrewMembers] couldn't move. */
    @Query("DELETE FROM crew_members WHERE personId = :from")
    suspend fun dropCrewMembers(from: String)

    /** Marks a person merged into another as deleted, and no longer the owner. */
    @Query("UPDATE people SET deleted = 1, isOwner = 0, editedAt = :at, dirty = 1 WHERE id = :id")
    suspend fun retirePerson(id: String, at: Long)

    /** Marks a window type merged into another as deleted, and no longer Standard. */
    @Query("UPDATE window_types SET deleted = 1, isStandard = 0, editedAt = :at, dirty = 1 WHERE id = :id")
    suspend fun retireType(id: String, at: Long)

    /** Marks a job merged into another as deleted. */
    @Query("UPDATE jobs SET deleted = 1, editedAt = :at, dirty = 1 WHERE id = :id")
    suspend fun retireJob(id: String, at: Long)

    /** Marks a crew merged into another as deleted. */
    @Query("UPDATE crews SET deleted = 1, editedAt = :at, dirty = 1 WHERE id = :id")
    suspend fun retireCrew(id: String, at: Long)

    // Window type ids live inside JSON; these find the rows that mention one.
    @Query("SELECT * FROM jobs WHERE breakdown LIKE '%' || :id || '%'")
    suspend fun jobsMentioning(id: String): List<Job>

    /** Runs whose counts, planned counts or crew counts mention the window type [id]. */
    @Query("SELECT * FROM runs WHERE breakdown LIKE '%' || :id || '%' OR plannedBreakdown LIKE '%' || :id || '%' OR id IN (SELECT runId FROM run_crew WHERE counts LIKE '%' || :id || '%')")
    suspend fun runsMentioning(id: String): List<RunRow>

    /** Crew rows whose counts mention the window type [id]. */
    @Query("SELECT * FROM run_crew WHERE counts LIKE '%' || :id || '%'")
    suspend fun crewRowsMentioning(id: String): List<RunCrewRow>

    /** People with their own pace for the window type [id]. */
    @Query("SELECT * FROM people WHERE typePaces LIKE '%' || :id || '%'")
    suspend fun peopleMentioning(id: String): List<Person>

    /** Replaces a crew row, after its window type ids are rewritten. */
    @androidx.room.Update
    suspend fun updateCrewRow(row: RunCrewRow)
}
