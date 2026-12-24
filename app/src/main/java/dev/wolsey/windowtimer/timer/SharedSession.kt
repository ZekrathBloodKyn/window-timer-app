package dev.wolsey.windowtimer.timer

import dev.wolsey.windowtimer.data.Gap
import dev.wolsey.windowtimer.data.db.IdRewrite
import org.json.JSONArray
import org.json.JSONObject

/** Where a shared timer is. Running and paused are active; the others have ended. */
enum class SessionStatus(val wire: String) {
    RUNNING("running"), PAUSED("paused"), FINISHED("finished"), CANCELLED("cancelled");

    val ended: Boolean get() = this == FINISHED || this == CANCELLED

    companion object {
        fun of(wire: String) = entries.firstOrNull { it.wire == wire } ?: CANCELLED
    }
}

/**
 * What the crew entered for the run, shared with the timer: the planned counts (Breakdown
 * JSON), who's on the crew, their arrival and leaving times (AvailabilityCodec text, as
 * offsets from the timer's start), who has "times unknown" on, and the job's address.
 */
data class SessionInputs(
    val breakdown: String = "",
    val crewIds: List<String> = emptyList(),
    val availability: String = "",
    val unknownIds: String = "",
    val address: String = ""
)

/**
 * The same inputs after sync merged people ([people], old id to new) or window types
 * ([types]) into others: everything follows the record merged into.
 */
fun SessionInputs.rewritten(people: Map<String, String>, types: Map<String, String>): SessionInputs = copy(
    breakdown = IdRewrite.breakdown(breakdown, types),
    crewIds = crewIds.map { people[it] ?: it }.distinct(),
    availability = IdRewrite.availability(availability, people)
        .split(';').filter { it.isNotEmpty() }.distinctBy { it.substringBefore(':') }.joinToString(";"),
    unknownIds = IdRewrite.idList(unknownIds, people).split(',').filter { it.isNotEmpty() }.distinct().joinToString(",")
)

/** [rewritten] for a whole timer. */
fun SharedSession.rewritten(people: Map<String, String>, types: Map<String, String>): SharedSession =
    copy(inputs = inputs.rewritten(people, types))

/**
 * The crew's shared timer: one record on the server (the `sessions` collection) that every
 * phone on the job follows. Times are server time, so phones whose clocks differ agree.
 * [version] is 0 for a timer this phone hasn't been able to upload yet.
 */
data class SharedSession(
    val id: String,
    val jobId: String,
    val jobName: String,
    val status: SessionStatus,
    val startedAtServer: Long,
    val pausedAtServer: Long = 0L,      // 0 = not paused
    val pausedTotalMs: Long = 0L,
    val totalMs: Long,
    val interiorMs: Long,
    val stopwatch: Boolean,
    val plan: IntervalPlan,
    val stopwatchEveryMs: Long = 0L,
    val inputs: SessionInputs = SessionInputs(),
    val startedBy: String = "",
    val version: Int = 0
) {
    val uploaded: Boolean get() = version > 0
    val paused: Boolean get() = status == SessionStatus.PAUSED

    /** The alerts, built the same way on every phone from the shared plan. */
    val marks: List<Mark> get() = if (stopwatch) emptyList() else buildMarks(totalMs, interiorMs, plan)

    /** Everything, for creating it on the server. */
    fun toCreate(): JSONObject = fields().put("id", id).put("jobId", jobId).put("startedAtServer", startedAtServer)

    /** What a change can touch, with the version it's based on. */
    fun toUpdate(basedOn: Int): JSONObject = fields().put("version", basedOn)

    private fun fields(): JSONObject = JSONObject()
        .put("jobName", jobName)
        .put("status", status.wire)
        .put("pausedAtServer", pausedAtServer)
        .put("pausedTotalMs", pausedTotalMs)
        .put("totalMs", totalMs)
        .put("interiorMs", interiorMs)
        .put("stopwatch", stopwatch)
        .put("plan", JSONObject()
            .put("count", plan.count)
            .put("separate", plan.separate)
            .put("interiorCount", plan.interiorCount)
            .put("exteriorCount", plan.exteriorCount)
            .put("interiorFirst", plan.interiorFirst)
            .put("stopwatchAlerts", plan.stopwatchAlerts)
            .put("stopwatchMinutes", plan.stopwatchMinutes)
            .put("stopwatchEveryMs", stopwatchEveryMs)
            .put("address", inputs.address))
        .put("breakdown", if (inputs.breakdown.isBlank()) JSONArray() else JSONArray(inputs.breakdown))
        .put("crew", JSONObject().put("ids", JSONArray(inputs.crewIds)).put("unknown", inputs.unknownIds))
        .put("availability", JSONObject().put("times", inputs.availability))

    /** As this phone keeps it between app starts. */
    fun encode(): String = toCreate().put("version", version).put("startedBy", startedBy).toString()

    companion object {
        /** Reads a record from the server, or what [encode] wrote. */
        fun fromJson(o: JSONObject): SharedSession {
            val plan = o.optJSONObject("plan") ?: JSONObject()
            val d = IntervalPlan()
            val crew = o.optJSONObject("crew") ?: JSONObject()
            val ids = crew.optJSONArray("ids") ?: JSONArray()
            val breakdown = o.optJSONArray("breakdown")
            return SharedSession(
                id = o.getString("id"),
                jobId = o.optString("jobId"),
                jobName = o.optString("jobName"),
                status = SessionStatus.of(o.optString("status")),
                startedAtServer = o.optLong("startedAtServer"),
                pausedAtServer = o.optLong("pausedAtServer"),
                pausedTotalMs = o.optLong("pausedTotalMs"),
                totalMs = o.optLong("totalMs"),
                interiorMs = o.optLong("interiorMs"),
                stopwatch = o.optBoolean("stopwatch"),
                plan = IntervalPlan(
                    count = plan.optInt("count", d.count),
                    separate = plan.optBoolean("separate", d.separate),
                    interiorCount = plan.optInt("interiorCount", d.interiorCount),
                    exteriorCount = plan.optInt("exteriorCount", d.exteriorCount),
                    interiorFirst = plan.optBoolean("interiorFirst", d.interiorFirst),
                    stopwatchAlerts = plan.optBoolean("stopwatchAlerts", d.stopwatchAlerts),
                    stopwatchMinutes = plan.optInt("stopwatchMinutes", d.stopwatchMinutes)
                ),
                stopwatchEveryMs = plan.optLong("stopwatchEveryMs"),
                inputs = SessionInputs(
                    breakdown = if (breakdown == null || breakdown.length() == 0) "" else breakdown.toString(),
                    crewIds = (0 until ids.length()).map { ids.get(it).toString() },
                    availability = o.optJSONObject("availability")?.optString("times").orEmpty(),
                    unknownIds = crew.optString("unknown"),
                    address = plan.optString("address")
                ),
                startedBy = o.optString("startedBy"),
                version = o.optInt("version")
            )
        }

        fun decode(text: String?): SharedSession? = try {
            text?.let { fromJson(JSONObject(it)) }
        } catch (_: Exception) {
            null
        }
    }
}

/** The shared timer's clock: how long it has run, and pausing and resuming it. */
object SessionClock {

    /** How long [s] has been timing at server time [serverNow], leaving out pauses. */
    fun elapsedMs(s: SharedSession, serverNow: Long): Long {
        val until = if (s.paused && s.pausedAtServer > 0) s.pausedAtServer else serverNow
        return (until - s.startedAtServer - s.pausedTotalMs).coerceAtLeast(0L)
    }

    /** The timer paused at [at] (server time), if it was running. */
    fun paused(s: SharedSession, at: Long): SharedSession =
        if (s.status != SessionStatus.RUNNING) s
        else s.copy(status = SessionStatus.PAUSED, pausedAtServer = at)

    /** The timer resumed at [at], if it was paused, adding the time it spent paused. */
    fun resumed(s: SharedSession, at: Long): SharedSession =
        if (s.status != SessionStatus.PAUSED) s
        else s.copy(
            status = SessionStatus.RUNNING,
            pausedTotalMs = s.pausedTotalMs + (at - s.pausedAtServer).coerceAtLeast(0L),
            pausedAtServer = 0L
        )
}

/**
 * Something done to the shared timer on this phone. Each is sent as a change to the latest
 * copy; when another phone changed the timer first, it's worked out again on the newer copy,
 * and dropped if it no longer makes sense (pausing a timer that's already paused).
 */
sealed interface SessionAction {
    /** The changed timer, or null when there's nothing to change. */
    fun applyTo(s: SharedSession): SharedSession?

    /** Pause the timer at [at], server time. */
    data class Pause(val at: Long) : SessionAction {
        override fun applyTo(s: SharedSession) =
            if (s.status == SessionStatus.RUNNING) SessionClock.paused(s, at) else null
    }

    /** Resume the timer at [at], server time. */
    data class Resume(val at: Long) : SessionAction {
        override fun applyTo(s: SharedSession) =
            if (s.status == SessionStatus.PAUSED) SessionClock.resumed(s, at) else null
    }

    /** A new estimate, for example after someone arrives or the counts change. */
    data class Retime(val totalMs: Long, val interiorMs: Long) : SessionAction {
        override fun applyTo(s: SharedSession) =
            if (s.status.ended || (s.totalMs == totalMs && s.interiorMs == interiorMs)) null
            else s.copy(totalMs = totalMs, interiorMs = interiorMs)
    }

    /**
     * What was entered for the run changed on this phone, from [base] (what this phone had
     * when it was changed) to [inputs]. Only the differences are applied, so whatever another
     * phone changed meanwhile (someone joining or leaving, other counts) is kept, including
     * when this is sent again after a conflict. Without [base] (queued by an older version),
     * [inputs] replaces everything.
     */
    data class Inputs(val inputs: SessionInputs, val base: SessionInputs? = null) : SessionAction {
        override fun applyTo(s: SharedSession): SharedSession? {
            if (s.status.ended) return null
            val merged = onto(s.inputs)
            return if (merged == s.inputs) null else s.copy(inputs = merged)
        }

        /** This change made to [latest]. */
        fun onto(latest: SessionInputs): SessionInputs = base?.let { SessionMerge.inputs(it, inputs, latest) } ?: inputs

        /** This change and then [later] as one, for sending once. */
        fun then(later: Inputs): Inputs = Inputs(later.onto(inputs), base)
    }

    /** Finish the timer, for everyone. */
    data object Finish : SessionAction {
        override fun applyTo(s: SharedSession) = if (s.status.ended) null else s.copy(status = SessionStatus.FINISHED)
    }

    /** Cancel the timer, for everyone. The server allows only whoever started it, or an admin. */
    data object Cancel : SessionAction {
        override fun applyTo(s: SharedSession) = if (s.status.ended) null else s.copy(status = SessionStatus.CANCELLED)
    }

    /** This phone's person joins the crew (see [SessionMerge.join]). */
    data class Join(val personId: String, val startedAtServer: Long, val away: List<Gap>) : SessionAction {
        override fun applyTo(s: SharedSession) =
            if (s.status.ended) null else SessionMerge.join(s, personId, startedAtServer, away)
    }

    /** This phone's person leaves the crew, as when keeping their timer separate. */
    data class Leave(val personId: String) : SessionAction {
        override fun applyTo(s: SharedSession) =
            if (s.status.ended) null else SessionMerge.leave(s, personId)
    }

    /**
     * This phone's person, put on the crew elsewhere, isn't here yet: left out of the estimate
     * until they join (see [SessionMerge.joiningLater]).
     */
    data class JoiningLater(val personId: String) : SessionAction {
        override fun applyTo(s: SharedSession) =
            if (s.status.ended) null else SessionMerge.joiningLater(s, personId)
    }

    /** The same action after sync merged people or window types (see [SessionInputs.rewritten]). */
    fun rewritten(people: Map<String, String>, types: Map<String, String>): SessionAction = when (this) {
        is Inputs -> Inputs(inputs.rewritten(people, types), base?.rewritten(people, types))
        is Join -> copy(personId = people[personId] ?: personId)
        is Leave -> Leave(people[personId] ?: personId)
        is JoiningLater -> JoiningLater(people[personId] ?: personId)
        else -> this
    }

    /** The action as JSON, for keeping changes not yet sent across a restart of the app. */
    fun encode(): JSONObject = when (this) {
        is Pause -> JSONObject().put("a", "pause").put("at", at)
        is Resume -> JSONObject().put("a", "resume").put("at", at)
        is Retime -> JSONObject().put("a", "retime").put("total", totalMs).put("interior", interiorMs)
        is Inputs -> JSONObject().put("a", "inputs").put("inputs", encodeInputs(inputs))
            .apply { base?.let { put("base", encodeInputs(it)) } }
        Finish -> JSONObject().put("a", "finish")
        Cancel -> JSONObject().put("a", "cancel")
        is Join -> JSONObject().put("a", "join").put("person", personId).put("at", startedAtServer)
            .put("away", JSONArray().apply { away.forEach { put(JSONArray().put(it.fromMs).put(it.toMs)) } })
        is Leave -> JSONObject().put("a", "leave").put("person", personId)
        is JoiningLater -> JSONObject().put("a", "later").put("person", personId)
    }

    companion object {
        fun decode(o: JSONObject): SessionAction? = when (o.optString("a")) {
            "pause" -> Pause(o.getLong("at"))
            "resume" -> Resume(o.getLong("at"))
            "retime" -> Retime(o.getLong("total"), o.getLong("interior"))
            "inputs" -> Inputs(decodeInputs(o.getJSONObject("inputs")), o.optJSONObject("base")?.let(::decodeInputs))
            "finish" -> Finish
            "cancel" -> Cancel
            "join" -> o.getJSONArray("away").let { a ->
                Join(o.getString("person"), o.getLong("at"),
                    (0 until a.length()).map { Gap(a.getJSONArray(it).getLong(0), a.getJSONArray(it).getLong(1)) })
            }
            "leave" -> Leave(o.getString("person"))
            "later" -> JoiningLater(o.getString("person"))
            else -> null
        }

        private fun encodeInputs(i: SessionInputs) = JSONObject()
            .put("breakdown", i.breakdown).put("crew", JSONArray(i.crewIds))
            .put("availability", i.availability).put("unknown", i.unknownIds)
            .put("address", i.address)

        private fun decodeInputs(i: JSONObject): SessionInputs {
            val crew = i.getJSONArray("crew")
            return SessionInputs(i.getString("breakdown"), (0 until crew.length()).map { crew.getString(it) },
                i.getString("availability"), i.getString("unknown"), i.optString("address"))
        }
    }
}

/** Joining a timer that was started without this phone, and leaving it again. */
object SessionMerge {

    /**
     * The change from [base] to [mine], made to [latest] (which other phones may have changed
     * since [base]): people added or taken off the crew, the times of the people whose times
     * changed, who has "times unknown" on, and the counts and address if they changed here.
     * Everything else stays as in [latest].
     */
    fun inputs(base: SessionInputs, mine: SessionInputs, latest: SessionInputs): SessionInputs {
        val crew = sets(base.crewIds, mine.crewIds, latest.crewIds)
        val left = (base.crewIds - mine.crewIds.toSet()) + (base.crewIds - latest.crewIds.toSet())
        val b = AvailabilityCodec.decode(base.availability)
        val m = AvailabilityCodec.decode(mine.availability)
        val l = AvailabilityCodec.decode(latest.availability)
        val times = (l.keys + m.keys + b.keys).mapNotNull { id ->
            val t = if (m[id] != b[id]) m[id] else l[id]
            if (t == null || id in left && id !in crew) null else id to t
        }.toMap()
        return SessionInputs(
            breakdown = if (mine.breakdown != base.breakdown) mine.breakdown else latest.breakdown,
            crewIds = crew,
            availability = AvailabilityCodec.encode(times),
            unknownIds = sets(base.unknownIds.ids(), mine.unknownIds.ids(), latest.unknownIds.ids()).joinToString(","),
            address = if (mine.address != base.address) mine.address else latest.address
        )
    }

    /** [latest] with what was added to and taken from [base] in [mine], in [latest]'s order. */
    private fun sets(base: List<String>, mine: List<String>, latest: List<String>): List<String> {
        val removed = base.toSet() - mine.toSet()
        val added = mine.filter { it !in base }
        return (latest.filter { it !in removed } + added).distinct()
    }

    private fun String.ids() = split(',').filter { it.isNotEmpty() }

    /**
     * [personId] joins [s]'s crew, having started their own timer at [startedAtServer] and
     * stepped away for [away] (offsets from their own start). Their start and time away are
     * moved onto [s]'s clock; anything before [s] started is dropped. Someone already on the
     * crew is left as they are, unless they're down as not here yet (joining later): they
     * arrive at [startedAtServer]. Everything else about [s] is left as it is.
     */
    fun join(s: SharedSession, personId: String, startedAtServer: Long, away: List<Gap>): SharedSession? {
        val earlier = AvailabilityCodec.decode(s.inputs.availability)
        if (personId in s.inputs.crewIds && earlier[personId]?.notHere != true) return null
        // Where their start falls on the shared clock. When the shared timer was paused isn't
        // kept, only for how long, so this counts from its start as if it hadn't paused
        // before they began: at worst their start shows a little late.
        val shift = startedAtServer - s.startedAtServer
        val start = shift.coerceAtLeast(0L)
        val gaps = away.mapNotNull {
            val from = (it.fromMs + shift).coerceAtLeast(0L)
            val to = it.toMs + shift
            if (to > from) Gap(from, to) else null
        }
        if (personId in s.inputs.crewIds) {
            val arrived = earlier + (personId to Availability(startMs = start, away = gaps))
            return s.copy(inputs = s.inputs.copy(availability = AvailabilityCodec.encode(arrived)))
        }
        val times = earlier +
                (personId to Availability(startMs = start, away = gaps))
        return s.copy(
            inputs = s.inputs.copy(
                crewIds = s.inputs.crewIds + personId,
                availability = AvailabilityCodec.encode(times)
            )
        )
    }

    /**
     * [personId], on the crew, down as joining later: left out of the estimate until they
     * join. Null if they're not on the crew, or already not here.
     */
    fun joiningLater(s: SharedSession, personId: String): SharedSession? {
        if (personId !in s.inputs.crewIds) return null
        val times = AvailabilityCodec.decode(s.inputs.availability)
        if (times[personId]?.notHere == true) return null
        val later = times + (personId to Availability(startMs = NOT_HERE_MS, joining = true))
        return s.copy(inputs = s.inputs.copy(availability = AvailabilityCodec.encode(later)))
    }

    /** The timer with [personId] taken off the crew, or null if they weren't on it. */
    fun leave(s: SharedSession, personId: String): SharedSession? {
        if (personId !in s.inputs.crewIds) return null
        val times = AvailabilityCodec.decode(s.inputs.availability) - personId
        return s.copy(
            inputs = s.inputs.copy(
                crewIds = s.inputs.crewIds - personId,
                availability = AvailabilityCodec.encode(times),
                unknownIds = s.inputs.unknownIds.split(',').filter { it.isNotEmpty() && it != personId }.joinToString(",")
            )
        )
    }

    /**
     * This phone's own timer split back out of a shared one it joined automatically: its
     * clock carried on from [local] as if it had kept running since [joinedAtServer], and
     * the shared timer's current pause state.
     */
    fun separate(local: SharedSession, joinedAtServer: Long, shared: SharedSession): SharedSession {
        val carried = local.copy(status = SessionStatus.RUNNING, pausedAtServer = 0L,
            pausedTotalMs = local.pausedTotalMs +
                    if (local.paused) (joinedAtServer - local.pausedAtServer).coerceAtLeast(0L) else 0L)
        return if (shared.paused) SessionClock.paused(carried, shared.pausedAtServer) else carried
    }
}
