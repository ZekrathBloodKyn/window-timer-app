package dev.wolsey.windowtimer.data

import dev.wolsey.windowtimer.data.db.Person
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * One person's part in a run. The name and paces are saved with the run, so history
 * stays correct if the person is later renamed, retimed or deleted.
 */
data class CrewMember(
    val personId: String,
    val name: String,
    val interiorPace: Int,
    val exteriorPace: Int,
    val counts: List<TypeCount> = emptyList(),   // windows this person actually did
    val startMs: Long = 0L,                      // when they started, from the run's start
    val endMs: Long? = null,                     // when they left; null = stayed to the end
    val away: List<Gap> = emptyList()            // times they stepped away and came back
) {
    val interior: Int get() = counts.sumOf { it.interior }
    val exterior: Int get() = counts.sumOf { it.exterior }
    val windows: Int get() = interior + exterior

    /** How long they worked, given the run lasted [runMs]. */
    fun presentMs(runMs: Long): Long {
        val end = (endMs ?: runMs).coerceAtMost(runMs)
        return workedMs(startMs.coerceAtLeast(0L), end, away)
    }
}

/**
 * Reads and writes a list of [CrewMember] as text. That's how a finished run's crew is
 * handed to the timer service, and how runs stored their crew before database version 12.
 */
object Crew {

    /** A member's time away, as stored on their row of a run's crew. */
    fun encodeAway(away: List<Gap>): String =
        if (away.isEmpty()) "" else JSONArray().apply {
            away.forEach { put(JSONArray().put(it.fromMs).put(it.toMs)) }
        }.toString()

    /** Reads time away written by [encodeAway]. Text that can't be read gives none. */
    fun decodeAway(text: String): List<Gap> {
        if (text.isBlank()) return emptyList()
        return try {
            gaps(JSONArray(text))
        } catch (_: JSONException) {
            emptyList()
        }
    }

    private fun gaps(a: JSONArray): List<Gap> = List(a.length()) { j ->
        val g = a.getJSONArray(j)
        Gap(g.getLong(0), g.getLong(1))
    }

    /** Writes the crew as JSON, or "" when there's no one. */
    fun encode(members: List<CrewMember>): String {
        if (members.isEmpty()) return ""
        val array = JSONArray()
        members.forEach { m ->
            val o = JSONObject()
                .put("id", m.personId)
                .put("name", m.name)
                .put("ip", m.interiorPace)
                .put("ep", m.exteriorPace)
                .put("counts", JSONArray(Breakdown.encode(m.counts).ifEmpty { "[]" }))
            if (m.startMs > 0) o.put("s", m.startMs)
            m.endMs?.let { o.put("e", it) }
            if (m.away.isNotEmpty()) o.put("a", JSONArray(encodeAway(m.away)))
            array.put(o)
        }
        return array.toString()
    }

    /** Reads a crew written by [encode]. Text that can't be read gives no one. */
    fun decode(text: String): List<CrewMember> {
        if (text.isBlank()) return emptyList()
        return try {
            val array = JSONArray(text)
            List(array.length()) { i ->
                val o = array.getJSONObject(i)
                CrewMember(
                    personId = o.get("id").toString(),
                    name = o.getString("name"),
                    interiorPace = o.getInt("ip"),
                    exteriorPace = o.getInt("ep"),
                    counts = Breakdown.decode(o.optJSONArray("counts")?.toString().orEmpty()),
                    startMs = o.optLong("s", 0L),
                    endMs = if (o.has("e")) o.getLong("e") else null,
                    away = o.optJSONArray("a")?.let { gaps(it) }.orEmpty()
                )
            }
        } catch (_: JSONException) {
            emptyList()
        }
    }

    /**
     * Splits planned counts between the crew in proportion to their paces (interior and
     * exterior separately), and to how long each worked when [presentMs] is given. Returns one
     * list per person, in the same order as [crew]. The totals always add back up.
     */
    fun split(
        planned: List<TypeCount>,
        crew: List<Person>,
        presentMs: Map<String, Long> = emptyMap()
    ): List<List<TypeCount>> {
        if (crew.isEmpty()) return emptyList()
        fun time(p: Person) = presentMs[p.id]?.toDouble() ?: 1.0
        val interior = planned.map { allocate(it.interior, crew.map { p -> p.interiorPace * time(p) }) }
        val exterior = planned.map { allocate(it.exterior, crew.map { p -> p.exteriorPace * time(p) }) }
        return crew.indices.map { p ->
            planned.indices.map { t ->
                planned[t].copy(interior = interior[t][p], exterior = exterior[t][p])
            }
        }
    }

    /** Shares [total] out by [weights], giving leftovers to the largest fractions. */
    private fun allocate(total: Int, weights: List<Double>): List<Int> {
        val sum = weights.sum()
        if (total <= 0 || sum <= 0) return weights.mapIndexed { i, _ -> if (i == 0) total else 0 }
        val exact = weights.map { total * it / sum }
        val shares = exact.map { it.toInt() }.toMutableList()
        var leftover = total - shares.sum()
        exact.indices.sortedByDescending { exact[it] - shares[it] }.forEach {
            if (leftover > 0) { shares[it]++; leftover-- }
        }
        return shares
    }

    /** Everyone's counts added together, by window type. */
    fun totals(members: List<CrewMember>): List<TypeCount> =
        members.flatMap { it.counts }
            .groupBy { it.typeId }
            .map { (typeId, list) ->
                TypeCount(
                    typeId,
                    list.first().name,
                    list.sumOf { it.interior },
                    list.sumOf { it.exterior }
                )
            }
}