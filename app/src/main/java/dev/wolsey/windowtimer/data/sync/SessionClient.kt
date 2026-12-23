package dev.wolsey.windowtimer.data.sync

import dev.wolsey.windowtimer.timer.SessionAction
import dev.wolsey.windowtimer.timer.SharedSession
import org.json.JSONObject

/**
 * The shared timer on the server (the `sessions` collection). Blocking: call it off the main
 * thread. Network failures throw IOException.
 */
class SessionClient(val api: PocketBase) {

    /** What uploading a timer came to. */
    sealed interface Upload {
        data class Created(val session: SharedSession) : Upload
        /** The job already has a running timer: this one's id, to join it. */
        data class Taken(val sessionId: String) : Upload
    }

    /** The result of a change: the latest copy, and whether the change was made. */
    data class Sent(val session: SharedSession, val applied: Boolean)

    /** The change was refused for good (403: only the starter or an admin can cancel). */
    class Refused(message: String) : Exception(message)

    /**
     * Uploads a timer started on this phone, with the id it made. A retry after an upload
     * whose answer was lost finds the timer already there and takes it as created.
     */
    fun create(session: SharedSession): Upload = try {
        Upload.Created(SharedSession.fromJson(api.create(COLLECTION, session.toCreate())))
    } catch (e: ApiException) {
        val taken = e.data.optString("sessionId")
        when {
            // The job's timer is this one: an earlier upload got through.
            e.status == 409 && taken == session.id -> get(session.id)?.let { Upload.Created(it) } ?: throw e
            e.status == 409 && taken.isNotEmpty() -> Upload.Taken(taken)
            e.status == 400 -> get(session.id)?.let { Upload.Created(it) } ?: throw e
            else -> throw e
        }
    }

    /** The timer with this id, or null if the server doesn't have it. */
    fun get(id: String): SharedSession? = api.get(COLLECTION, id)?.let { SharedSession.fromJson(it) }

    /**
     * Every timer running or paused now, oldest first, leaving out any started over a day
     * before [serverNow]: a phone that died mid-run left it behind.
     */
    fun active(serverNow: Long = EditClock.now()): List<SharedSession> =
        api.page(COLLECTION, "active != \"\"", 50).map { SharedSession.fromJson(it) }
            .filter { serverNow - it.startedAtServer < STALE_MS }
            .sortedBy { it.startedAtServer }

    /**
     * Makes [action] on the latest copy, starting from [current]. When another phone changed
     * the timer first (409), reloads it and works the action out again; an action that no
     * longer makes sense is dropped ([Sent.applied] false).
     */
    fun send(current: SharedSession, action: SessionAction): Sent {
        var latest = current
        repeat(ATTEMPTS) {
            val next = action.applyTo(latest) ?: return Sent(latest, false)
            try {
                return Sent(SharedSession.fromJson(api.update(COLLECTION, latest.id, next.toUpdate(latest.version))), true)
            } catch (e: ApiException) {
                when (e.status) {
                    409 -> latest = get(latest.id) ?: return Sent(latest, false)
                    403 -> throw Refused(e.message.orEmpty())
                    else -> throw e
                }
            }
        }
        return Sent(latest, false)
    }

    /**
     * Finishes the timer and saves its run ([run], as SyncJson writes it) in one request, so
     * the other phones never see a finished timer without its run. If another phone finished
     * it first, this phone's run still goes up with the next data sync.
     */
    fun finish(current: SharedSession, run: JSONObject?): Sent {
        if (run == null) return send(current, SessionAction.Finish)
        var latest = current
        repeat(ATTEMPTS) {
            val next = SessionAction.Finish.applyTo(latest) ?: return Sent(latest, false)
            try {
                api.batch(listOf(
                    api.upsertRequest("runs", run),
                    api.updateRequest(COLLECTION, latest.id, next.toUpdate(latest.version))
                ))
                return Sent(next.copy(version = latest.version + 1), true)
            } catch (e: BatchException) {
                // The timer changed first: reload and try again. The run refused (a newer
                // copy of it is there already): finish the timer on its own.
                if (e.index == 1 && e.status == 409) latest = get(latest.id) ?: return Sent(latest, false)
                else return send(latest, SessionAction.Finish)
            }
        }
        return Sent(latest, false)
    }

    companion object {
        const val COLLECTION = "sessions"
        /** As the server's own rule (pb_hooks/lib/sessions.js). */
        const val STALE_MS = 24 * 60 * 60 * 1000L
        private const val ATTEMPTS = 5
    }
}
