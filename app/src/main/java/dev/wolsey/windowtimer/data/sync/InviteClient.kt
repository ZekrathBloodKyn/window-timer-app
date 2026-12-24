package dev.wolsey.windowtimer.data.sync

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import org.json.JSONObject

/** Where an invite to the crew's timer stands (the server's `status`). */
enum class InviteStatus(val wire: String) {
    /** On the crew, the run not started yet. */
    WAITING("waiting"),
    /** The run has started; [Invite.sessionId] is its shared timer. */
    STARTED("started"),
    /** The person invited said "Not me". */
    DECLINED("declined"),
    /** Withdrawn, or the run is over. */
    CLOSED("closed");

    /** Waiting or started: the person invited still has something to do. */
    val open: Boolean get() = this == WAITING || this == STARTED

    companion object {
        /** The status the server wrote; closed if it's one this version doesn't know. */
        fun of(wire: String): InviteStatus = entries.firstOrNull { it.wire == wire } ?: CLOSED
    }
}

/**
 * An invite to the crew's timer: [personId], linked to account [to], was put on the crew on
 * [from]'s phone. [createdAt] is in server time.
 */
data class Invite(
    val id: String,
    val from: String,
    val to: String,
    val personId: String,
    val jobName: String,
    val sessionId: String,
    val status: InviteStatus,
    val createdAt: Long
) {
    companion object {
        /** An invite as the server sends it. */
        fun fromJson(o: JSONObject) = Invite(
            id = o.getString("id"),
            from = o.optString("from"),
            to = o.optString("to"),
            personId = o.optString("person"),
            jobName = o.optString("jobName"),
            sessionId = o.optString("sessionId"),
            status = InviteStatus.of(o.optString("status")),
            createdAt = parseDate(o.optString("created"))
        )

        /** PocketBase's dates ("2026-12-23 18:04:05.123Z") as ms; 0 if unreadable. */
        fun parseDate(text: String): Long = try {
            format().parse(text.replace('T', ' '))?.time ?: 0L
        } catch (_: java.text.ParseException) {
            0L
        }

        /** [ms] as PocketBase writes dates, for filters. */
        fun formatDate(ms: Long): String = format().format(Date(ms))

        private fun format() = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS'Z'", Locale.US)
            .apply { timeZone = TimeZone.getTimeZone("UTC") }
    }
}

/**
 * Invites to the crew's timer on the server (the `invites` collection). Blocking: call it off
 * the main thread. Network failures throw IOException.
 */
class InviteClient(val api: PocketBase) {

    /** Invites [me] sent that aren't closed, made since [since] (server time). */
    fun sent(me: String, since: Long): List<Invite> = list(
        "from = \"$me\" && status != \"closed\" && created >= \"${Invite.formatDate(since)}\""
    )

    /** Invites to [me] still waiting or started, made since [since] (server time). */
    fun toMe(me: String, since: Long): List<Invite> = list(
        "to = \"$me\" && (status = \"waiting\" || status = \"started\") && created >= \"${Invite.formatDate(since)}\""
    )

    /** One invite, or null if the server doesn't have it (or this account can't see it). */
    fun get(id: String): Invite? = api.get(COLLECTION, id)?.let { Invite.fromJson(it) }

    /** Invites [personId] (linked to [to]) to the run on this phone. */
    fun create(to: String, personId: String, jobName: String, status: InviteStatus, sessionId: String): Invite =
        Invite.fromJson(
            api.create(
                COLLECTION,
                JSONObject().put("to", to).put("person", personId).put("jobName", jobName)
                    .put("status", status.wire).put("sessionId", sessionId)
            )
        )

    /** Changes the invite [id]: its status, and for the sender its job and shared timer. */
    fun update(id: String, status: InviteStatus, jobName: String? = null, sessionId: String? = null): Invite {
        val body = JSONObject().put("status", status.wire)
        jobName?.let { body.put("jobName", it) }
        sessionId?.let { body.put("sessionId", it) }
        return Invite.fromJson(api.update(COLLECTION, id, body))
    }

    private fun list(filter: String): List<Invite> = api.page(COLLECTION, filter, 100).map { Invite.fromJson(it) }

    companion object {
        const val COLLECTION = "invites"
    }
}
