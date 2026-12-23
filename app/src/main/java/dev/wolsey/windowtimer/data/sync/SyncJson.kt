package dev.wolsey.windowtimer.data.sync

import dev.wolsey.windowtimer.data.db.Job
import dev.wolsey.windowtimer.data.db.JobNote
import dev.wolsey.windowtimer.data.db.Person
import dev.wolsey.windowtimer.data.db.RunCrewRow
import dev.wolsey.windowtimer.data.db.RunRow
import dev.wolsey.windowtimer.data.db.RunWithCrew
import dev.wolsey.windowtimer.data.db.SavedCrewMemberRow
import dev.wolsey.windowtimer.data.db.SavedCrewRow
import dev.wolsey.windowtimer.data.db.SavedCrewWithMembers
import dev.wolsey.windowtimer.data.db.VisitPersonRow
import dev.wolsey.windowtimer.data.db.VisitRow
import dev.wolsey.windowtimer.data.db.VisitWithPeople
import dev.wolsey.windowtimer.data.db.WindowType
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/**
 * Turns rows into the server's records (server/pb_migrations/1798000002_shared.js) and back.
 *
 * The server's conventions: a missing link is "" (here null), an empty JSON field is null
 * (here ""), and a visit still under way has departedAt 0 (here null). A run's crew, a
 * visit's people and a crew's members travel inside their record as JSON lists, in order.
 * Pulled rows come back not dirty. The server's own fields (created, updated, editedBy)
 * aren't kept.
 */
object SyncJson {

    // ---- people

    /** A person as a server record. */
    fun person(p: Person): JSONObject = base(p.id, p.editedAt, p.deleted)
        .put("name", p.name)
        .put("interiorPace", p.interiorPace)
        .put("exteriorPace", p.exteriorPace)
        .put("typePaces", json(p.typePaces))
        .put("user", p.userId.orEmpty())

    /** [isOwner] is this phone's own: the server doesn't know which person a phone is. */
    fun personFrom(o: JSONObject, isOwner: Boolean) = Person(
        name = o.getString("name"),
        interiorPace = o.optInt("interiorPace"),
        exteriorPace = o.optInt("exteriorPace"),
        isOwner = isOwner,
        id = o.getString("id"),
        typePaces = text(o, "typePaces"),
        userId = link(o, "user"),
        editedAt = o.getLong("editedAt"),
        deleted = o.optBoolean("deleted"),
        dirty = false
    )

    // ---- window types

    /** A window type as a server record. */
    fun type(t: WindowType): JSONObject = base(t.id, t.editedAt, t.deleted)
        .put("name", t.name)
        .put("interiorPace", t.interiorPace)
        .put("exteriorPace", t.exteriorPace)
        .put("isStandard", t.isStandard)

    /** A window type from a server record. */
    fun typeFrom(o: JSONObject) = WindowType(
        name = o.getString("name"),
        interiorPace = o.optInt("interiorPace"),
        exteriorPace = o.optInt("exteriorPace"),
        isStandard = o.optBoolean("isStandard"),
        id = o.getString("id"),
        editedAt = o.getLong("editedAt"),
        deleted = o.optBoolean("deleted"),
        dirty = false
    )

    // ---- jobs and their notes

    /** A job as a server record. */
    fun job(j: Job): JSONObject = base(j.id, j.editedAt, j.deleted)
        .put("name", j.name)
        .put("interior", j.interior)
        .put("exterior", j.exterior)
        .put("savedAt", j.savedAt)
        .put("address", j.address)
        .put("breakdown", json(j.breakdown))
        .put("kind", j.kind)
        .put("linkedJobId", j.linkedJobId.orEmpty())

    /** A job from a server record. */
    fun jobFrom(o: JSONObject) = Job(
        name = o.getString("name"),
        interior = o.optInt("interior"),
        exterior = o.optInt("exterior"),
        savedAt = o.optLong("savedAt"),
        address = o.optString("address"),
        breakdown = text(o, "breakdown"),
        kind = o.optString("kind").ifEmpty { "standard" },
        linkedJobId = link(o, "linkedJobId"),
        id = o.getString("id"),
        editedAt = o.getLong("editedAt"),
        deleted = o.optBoolean("deleted"),
        dirty = false
    )

    /** A note as a server record. */
    fun note(n: JobNote): JSONObject = base(n.id, n.editedAt, n.deleted)
        .put("jobId", n.jobId)
        .put("text", n.text)
        .put("createdAt", n.createdAt)
        .put("isReminder", n.isReminder)
        .put("done", n.done)

    /** A note from a server record. */
    fun noteFrom(o: JSONObject) = JobNote(
        jobId = o.optString("jobId"),
        text = o.optString("text"),
        createdAt = o.optLong("createdAt"),
        isReminder = o.optBoolean("isReminder"),
        done = o.optBoolean("done"),
        id = o.getString("id"),
        editedAt = o.getLong("editedAt"),
        deleted = o.optBoolean("deleted"),
        dirty = false
    )

    // ---- visits, with who was there

    /** A visit as a server record, with its people inside. */
    fun visit(v: VisitWithPeople): JSONObject = base(v.visit.id, v.visit.editedAt, v.visit.deleted)
        .put("jobId", v.visit.jobId.orEmpty())
        .put("jobName", v.visit.jobName)
        .put("arrivedAt", v.visit.arrivedAt)
        .put("departedAt", v.visit.departedAt ?: 0L)
        .put("sweeping", v.visit.sweeping)
        .put("people", JSONArray().apply {
            v.people.sortedBy { it.position }.forEach {
                put(JSONObject().put("personId", it.personId.orEmpty()).put("name", it.name))
            }
        })

    /** A visit from a server record, with its people. */
    fun visitFrom(o: JSONObject): Pair<VisitRow, List<VisitPersonRow>> {
        val id = o.getString("id")
        val row = VisitRow(
            jobName = o.optString("jobName"),
            jobId = link(o, "jobId"),
            arrivedAt = o.optLong("arrivedAt"),
            departedAt = o.optLong("departedAt").takeIf { it != 0L },
            id = id,
            editedAt = o.getLong("editedAt"),
            deleted = o.optBoolean("deleted"),
            dirty = false,
            sweeping = o.optBoolean("sweeping")
        )
        val people = list(o, "people").mapIndexed { i, p ->
            VisitPersonRow(id, i, link(p, "personId"), p.optString("name"))
        }
        return row to people
    }

    // ---- runs, with their crew

    /** A run as a server record, with its crew inside. */
    fun run(r: RunWithCrew): JSONObject = base(r.run.id, r.run.editedAt, r.run.deleted)
        .put("jobId", r.run.jobId.orEmpty())
        .put("jobName", r.run.jobName)
        .put("startedAt", r.run.startedAt)
        .put("plannedMs", r.run.plannedMs)
        .put("actualMs", r.run.actualMs)
        .put("interior", r.run.interior)
        .put("exterior", r.run.exterior)
        .put("plannedInterior", r.run.plannedInterior)
        .put("plannedExterior", r.run.plannedExterior)
        .put("visitId", r.run.visitId.orEmpty())
        .put("breakdown", json(r.run.breakdown))
        .put("plannedBreakdown", json(r.run.plannedBreakdown))
        .put("crew", JSONArray().apply {
            r.crew.sortedBy { it.position }.forEach { c ->
                put(
                    JSONObject()
                        .put("personId", c.personId.orEmpty())
                        .put("name", c.name)
                        .put("interiorPace", c.interiorPace)
                        .put("exteriorPace", c.exteriorPace)
                        .put("counts", jsonOrNull(c.counts) ?: JSONArray())
                        .put("startMs", c.startMs)
                        .put("endMs", c.endMs ?: JSONObject.NULL)
                        .put("away", jsonOrNull(c.away) ?: JSONArray())
                )
            }
        })

    /** A run from a server record, with its crew. */
    fun runFrom(o: JSONObject): Pair<RunRow, List<RunCrewRow>> {
        val id = o.getString("id")
        val row = RunRow(
            jobName = o.optString("jobName"),
            jobId = link(o, "jobId"),
            startedAt = o.optLong("startedAt"),
            plannedMs = o.optLong("plannedMs"),
            actualMs = o.optLong("actualMs"),
            interior = o.optInt("interior"),
            exterior = o.optInt("exterior"),
            plannedInterior = o.optInt("plannedInterior"),
            plannedExterior = o.optInt("plannedExterior"),
            visitId = link(o, "visitId"),
            breakdown = text(o, "breakdown"),
            plannedBreakdown = text(o, "plannedBreakdown"),
            id = id,
            editedAt = o.getLong("editedAt"),
            deleted = o.optBoolean("deleted"),
            dirty = false
        )
        val crew = list(o, "crew").mapIndexed { i, c ->
            RunCrewRow(
                runId = id,
                position = i,
                personId = link(c, "personId"),
                name = c.optString("name"),
                interiorPace = c.optInt("interiorPace"),
                exteriorPace = c.optInt("exteriorPace"),
                counts = text(c, "counts").takeUnless { it == "[]" }.orEmpty(),
                startMs = c.optLong("startMs"),
                endMs = if (c.isNull("endMs")) null else c.optLong("endMs"),
                away = text(c, "away").takeUnless { it == "[]" }.orEmpty()
            )
        }
        return row to crew
    }

    // ---- saved crews

    /** A saved crew as a server record, with its members' ids inside. */
    fun crew(c: SavedCrewWithMembers): JSONObject = base(c.crew.id, c.crew.editedAt, c.crew.deleted)
        .put("name", c.crew.name)
        .put("members", JSONArray(c.members.sortedBy { it.position }.map { it.personId }))

    /** A saved crew from a server record, with its members. */
    fun crewFrom(o: JSONObject): Pair<SavedCrewRow, List<SavedCrewMemberRow>> {
        val id = o.getString("id")
        val row = SavedCrewRow(
            name = o.getString("name"),
            id = id,
            editedAt = o.getLong("editedAt"),
            deleted = o.optBoolean("deleted"),
            dirty = false
        )
        val members = o.optJSONArray("members") ?: JSONArray()
        val rows = (0 until members.length()).map { members.getString(it) }
            .filter { it.isNotEmpty() }.distinct()
            .mapIndexed { i, p -> SavedCrewMemberRow(id, p, i) }
        return row to rows
    }

    // ---- helpers

    private fun base(id: String, editedAt: Long, deleted: Boolean) =
        JSONObject().put("id", id).put("editedAt", editedAt).put("deleted", deleted)

    /**
     * Stored JSON text as a JSON value for the server; JSON null when there's none. (A plain
     * null would leave the key out, and the server would keep the old value.)
     */
    internal fun json(text: String?): Any = jsonOrNull(text) ?: JSONObject.NULL

    private fun jsonOrNull(text: String?): Any? {
        if (text.isNullOrBlank()) return null
        return try {
            JSONTokener(text).nextValue()
        } catch (_: Exception) {
            text   // not JSON: send it as it is rather than lose it
        }
    }

    /** A JSON field as stored text; "" when it's null or missing. */
    internal fun text(o: JSONObject, key: String): String {
        if (!o.has(key) || o.isNull(key)) return ""
        return when (val v = o.get(key)) {
            is String -> v
            else -> v.toString()
        }
    }

    private fun link(o: JSONObject, key: String): String? = o.optString(key).ifEmpty { null }

    private fun list(o: JSONObject, key: String): List<JSONObject> {
        val a = o.optJSONArray(key) ?: return emptyList()
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }
    }
}
