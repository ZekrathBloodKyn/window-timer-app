package dev.wolsey.windowtimer.data.sync

import androidx.room.withTransaction
import dev.wolsey.windowtimer.data.db.AppDatabase
import dev.wolsey.windowtimer.data.db.SyncState
import org.json.JSONObject

/**
 * One sync with one server: push what changed here, then pull what changed there, then
 * make sure this phone's own person is the one linked to the account. Blocking network
 * calls: run it off the main thread, one at a time (see [Sync]).
 *
 * [onMerged] hears about records merged into another with the same name (old id to new),
 * so settings that hold ids can follow.
 */
class SyncEngine(
    private val db: AppDatabase,
    private val api: PocketBase,
    private val userId: String,
    private val onMerged: (people: Map<String, String>, types: Map<String, String>) -> Unit = { _, _ -> }
) {
    private val dao = db.syncDao()

    /** Changes the server refused for good, and why, to show in Settings. */
    val refused = mutableListOf<String>()

    /** One full sync: push, pull, then make sure the owner is the person linked to the account. */
    suspend fun run() {
        push()
        pull()
        linkOwner()
    }

    // ---------------------------------------------------------------- push

    /** A dirty row, ready to send. */
    private class Pending(val id: String, val editedAt: Long, val json: JSONObject, val name: String?)

    /**
     * Sends every changed row, collection by collection in [SyncRules.COLLECTIONS] order (parents
     * first), in batches.
     */
    suspend fun push() {
        for (collection in SyncRules.COLLECTIONS) {
            dirty(collection).chunked(SyncRules.BATCH_SIZE).forEach { send(collection, it) }
        }
    }

    private suspend fun dirty(collection: String): List<Pending> = when (collection) {
        "people" -> {
            val people = dao.dirtyPeople()
            // This phone's own person, while still called "Me" and not linked to the
            // account, stays here: every phone has a "Me", and they'd all merge into one.
            people.filterNot { it.isOwner && it.userId == null && it.name.trim().equals("Me", ignoreCase = true) }
                .map { Pending(it.id, it.editedAt, SyncJson.person(it), it.name) }
        }
        "window_types" -> dao.dirtyTypes().map { Pending(it.id, it.editedAt, SyncJson.type(it), it.name) }
        "jobs" -> dao.dirtyJobs().map { Pending(it.id, it.editedAt, SyncJson.job(it), it.name) }
        "job_notes" -> dao.dirtyNotes().map { Pending(it.id, it.editedAt, SyncJson.note(it), null) }
        "visits" -> dao.dirtyVisits().map { Pending(it.visit.id, it.visit.editedAt, SyncJson.visit(it), null) }
        "runs" -> dao.dirtyRuns().map { Pending(it.run.id, it.run.editedAt, SyncJson.run(it), null) }
        "crews" -> dao.dirtyCrews().map { Pending(it.crew.id, it.crew.editedAt, SyncJson.crew(it), it.crew.name) }
        else -> emptyList()
    }

    /**
     * Sends one batch. If the server refuses a record, nothing in the batch was saved: deal
     * with that record and send the rest again.
     */
    private suspend fun send(collection: String, batch: List<Pending>) {
        var left = batch
        while (left.isNotEmpty()) {
            try {
                api.upsert(collection, left.map { it.json })
                db.withTransaction { left.forEach { sent(collection, it.id, it.editedAt) } }
                return
            } catch (e: BatchException) {
                val bad = left.getOrNull(e.index) ?: throw e
                refusedRecord(collection, bad, e)
                left = left - bad
            }
        }
    }

    private suspend fun refusedRecord(collection: String, record: Pending, e: ApiException) {
        if (e.isNotUnique() && record.name != null) {
            adopt(collection, record)
            return
        }
        // A newer edit is on the server (409), or this account may not make this change
        // (403), or the record isn't valid (400). This phone's change is dropped: take the
        // server's copy, if there is one.
        val server = api.get(collection, record.id)
        db.withTransaction {
            if (server != null) apply(collection, server, force = true)
            else sent(collection, record.id, record.editedAt)
        }
        if (e.status != 409) refused += "${label(collection)} ${record.name ?: record.id}: ${e.message}"
    }

    // ---------------------------------------------------------------- name clashes

    /**
     * Two records with the same name (two phones added "Smith" while offline, or this phone
     * joined a team): take the server's, point this phone's references at it, and mark this
     * phone's copy deleted. The server's copy wins, paces included.
     */
    private suspend fun adopt(collection: String, record: Pending) {
        val server = api.find(collection, SyncRules.sameNameFilter(record.name!!))
        if (server == null) {
            // Gone again by now; try again next time.
            return
        }
        val serverId = server.getString("id")
        db.withTransaction {
            apply(collection, server, force = true)
            if (serverId != record.id) merge(collection, record.id, serverId)
        }
    }

    /** Points everything that used [from] at [to], and marks [from] deleted. */
    suspend fun merge(collection: String, from: String, to: String) {
        val at = EditClock.now()
        when (collection) {
            "people" -> {
                val wasOwner = dao.isOwner(from) == true
                dao.touchRunsWithPerson(from, at)
                dao.moveRunCrew(from, to)
                dao.touchVisitsWithPerson(from, at)
                dao.moveVisitPeople(from, to)
                dao.touchCrewsWithPerson(from, at)
                dao.moveCrewMembers(from, to)
                dao.dropCrewMembers(from)
                dao.retirePerson(from, at)
                if (wasOwner) dao.makeOwner(to)
                onMerged(mapOf(from to to), emptyMap())
            }
            "window_types" -> {
                dao.jobsMentioning(from).forEach { job ->
                    val b = SyncRules.renameTypeInCounts(job.breakdown, from, to)
                    if (b != job.breakdown) db.jobDao().update(job.copy(breakdown = b, editedAt = at, dirty = true))
                }
                dao.crewRowsMentioning(from).forEach { row ->
                    val c = SyncRules.renameTypeInCounts(row.counts, from, to)
                    if (c != row.counts) dao.updateCrewRow(row.copy(counts = c))
                }
                dao.runsMentioning(from).forEach { run ->
                    db.runDao().update(
                        run.copy(
                            breakdown = SyncRules.renameTypeInCounts(run.breakdown, from, to),
                            plannedBreakdown = SyncRules.renameTypeInCounts(run.plannedBreakdown, from, to),
                            editedAt = at,
                            dirty = true
                        )
                    )
                }
                dao.peopleMentioning(from).forEach { p ->
                    val paces = SyncRules.renameTypeInPaces(p.typePaces, from, to)
                    if (paces != p.typePaces) db.personDao().update(p.copy(typePaces = paces, editedAt = at, dirty = true))
                }
                dao.retireType(from, at)
                onMerged(emptyMap(), mapOf(from to to))
            }
            "jobs" -> {
                dao.moveRunsToJob(from, to, at)
                dao.moveVisitsToJob(from, to, at)
                dao.moveNotesToJob(from, to, at)
                dao.moveJobLinks(from, to, at)
                dao.retireJob(from, at)
            }
            "crews" -> dao.retireCrew(from, at)
        }
    }

    // ---------------------------------------------------------------- pull

    /**
     * Pulls what changed on the server since each collection's cursor, page by page, and applies
     * it.
     */
    suspend fun pull() {
        for (collection in SyncRules.COLLECTIONS) {
            val start = SyncRules.firstPageFilter(dao.cursor(collection))
            var filter = start
            while (true) {
                val page = api.page(collection, filter, SyncRules.PAGE_SIZE)
                if (page.isEmpty()) break
                val last = page.last()
                db.withTransaction {
                    page.forEach { apply(collection, it, force = false) }
                    dao.setCursor(SyncState(collection, last.getString("updated"), last.getString("id")))
                }
                if (page.size < SyncRules.PAGE_SIZE) break
                filter = SyncRules.nextPageFilter(start, last.getString("updated"), last.getString("id"))
            }
        }
    }

    /**
     * Saves a record from the server, with its child rows, unless this phone has a newer
     * change of its own waiting to go ([force] saves it anyway).
     */
    suspend fun apply(collection: String, o: JSONObject, force: Boolean) {
        val id = o.getString("id")
        val editedAt = o.getLong("editedAt")
        fun skip(local: dev.wolsey.windowtimer.data.db.LocalEdit?) = !force && SyncRules.keepLocal(local, editedAt)
        when (collection) {
            "people" -> if (!skip(dao.personEdit(id))) {
                dao.putPerson(SyncJson.personFrom(o, isOwner = dao.isOwner(id) == true))
            }
            "window_types" -> if (!skip(dao.typeEdit(id))) dao.putType(SyncJson.typeFrom(o))
            "jobs" -> if (!skip(dao.jobEdit(id))) dao.putJob(SyncJson.jobFrom(o))
            "job_notes" -> if (!skip(dao.noteEdit(id))) dao.putNote(SyncJson.noteFrom(o))
            "visits" -> if (!skip(dao.visitEdit(id))) {
                val (row, people) = SyncJson.visitFrom(o)
                dao.putVisit(row)
                dao.putVisitPeople(people)
            }
            "runs" -> if (!skip(dao.runEdit(id))) {
                val (row, crew) = SyncJson.runFrom(o)
                dao.putRun(row)
                dao.putRunCrew(crew)
            }
            "crews" -> if (!skip(dao.crewEdit(id))) {
                val (row, members) = SyncJson.crewFrom(o)
                dao.putCrew(row)
                dao.putCrewMembers(members)
            }
        }
    }

    // ---------------------------------------------------------------- the owner

    /**
     * This phone's person ("Me") is the one an admin linked to the account. Once there is
     * one, it becomes the owner, and the person this phone had before is merged into it.
     */
    suspend fun linkOwner() {
        val mine = dao.personForUser(userId) ?: return
        val owner = dao.owner()
        if (owner?.id == mine.id) return
        db.withTransaction {
            if (owner != null) merge("people", owner.id, mine.id) else dao.makeOwner(mine.id)
        }
    }

    private suspend fun sent(collection: String, id: String, editedAt: Long) = when (collection) {
        "people" -> dao.sentPerson(id, editedAt)
        "window_types" -> dao.sentType(id, editedAt)
        "jobs" -> dao.sentJob(id, editedAt)
        "job_notes" -> dao.sentNote(id, editedAt)
        "visits" -> dao.sentVisit(id, editedAt)
        "runs" -> dao.sentRun(id, editedAt)
        "crews" -> dao.sentCrew(id, editedAt)
        else -> Unit
    }

    private fun label(collection: String) = when (collection) {
        "people" -> "Person"
        "window_types" -> "Window type"
        "jobs" -> "Job"
        "job_notes" -> "Note"
        "visits" -> "Visit"
        "runs" -> "Run"
        "crews" -> "Crew"
        else -> collection
    }
}
