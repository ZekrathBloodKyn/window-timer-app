package dev.wolsey.windowtimer.data.db

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * Rewrites record ids kept inside text, for the upgrade to database version 13, which
 * replaces every numeric id with a text one. Each function takes the old-to-new maps and
 * returns the text with ids replaced. An id with no new one (its record was deleted
 * before the upgrade) is left out, or for window types in counts, kept as a stand-in that
 * matches nothing, so the counts and their names survive.
 *
 * An id already in the new form is kept as it is, so rewriting twice changes nothing.
 *
 * Covers the columns that hold ids (breakdowns, per-type paces) and the settings that do:
 * the last crew, and a run in progress (what the service saved and what the timer screen
 * saved). Text that can't be read is returned unchanged.
 */
internal object IdRewrite {

    /** A window type count list: [{"id": typeId, "name", "int", "ext"}]. */
    fun breakdown(text: String, types: Map<String, String>): String {
        if (text.isBlank()) return text
        return try {
            val array = JSONArray(text)
            for (i in 0 until array.length()) {
                val o = array.getJSONObject(i)
                o.put("id", type(o.get("id").toString(), types))
            }
            array.toString()
        } catch (_: JSONException) {
            text
        }
    }

    /** A person's paces per window type: {"typeId": {"i", "e"}}. Paces for gone types are dropped. */
    fun typePaces(text: String, types: Map<String, String>): String {
        if (text.isBlank()) return text
        return try {
            val old = JSONObject(text)
            val new = JSONObject()
            old.keys().forEach { key -> types[key]?.let { new.put(it, old.get(key)) } }
            if (new.length() == 0) "" else new.toString()
        } catch (_: JSONException) {
            text
        }
    }

    /** Comma-separated person ids, such as the last crew or who's marked unknown. */
    fun idList(text: String, people: Map<String, String>): String =
        text.split(',').map { it.trim() }.filter { it.isNotEmpty() }
            .mapNotNull { person(it, people) }.joinToString(",")

    /** Each person's times on a run in progress: "id:fields;id:fields". */
    fun availability(text: String, people: Map<String, String>): String =
        text.split(';').filter { it.isNotEmpty() }.mapNotNull { part ->
            val id = part.substringBefore(':')
            person(id, people)?.let { it + part.substring(id.length) }
        }.joinToString(";")

    /** What the timer service saved for a run in progress; only its planned counts hold ids. */
    fun serviceSnapshot(text: String, types: Map<String, String>): String = try {
        val o = JSONObject(text)
        o.put("plannedBreakdown", breakdown(o.get("plannedBreakdown").toString(), types))
        o.toString()
    } catch (_: JSONException) {
        text
    }

    /** What the timer screen saved for a run in progress: count rows, crew, times, unknowns. */
    fun runInputs(text: String, people: Map<String, String>, types: Map<String, String>): String = try {
        val o = JSONObject(text)
        val rows = o.getJSONArray("rows")
        for (i in 0 until rows.length()) {
            val row = rows.getJSONObject(i)
            row.put("typeId", type(row.get("typeId").toString(), types))
        }
        val crew = o.getJSONArray("crewIds")
        o.put("crewIds", JSONArray((0 until crew.length()).mapNotNull { person(crew.get(it).toString(), people) }))
        o.put("availability", availability(o.get("availability").toString(), people))
        o.put("unknownIds", idList(o.get("unknownIds").toString(), people))
        o.toString()
    } catch (_: JSONException) {
        text
    }

    /** A person's new id, or null if they're gone. */
    private fun person(old: String, people: Map<String, String>): String? =
        people[old] ?: old.takeUnless(Ids::isOld)

    private fun type(old: String, types: Map<String, String>): String =
        types[old] ?: if (Ids.isOld(old)) Ids.standIn(old.toLong()) else old
}
