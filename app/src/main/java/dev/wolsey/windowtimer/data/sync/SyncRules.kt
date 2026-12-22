package dev.wolsey.windowtimer.data.sync

import dev.wolsey.windowtimer.data.db.LocalEdit
import dev.wolsey.windowtimer.data.db.SyncState
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** The decisions the sync engine makes, kept apart so they can be tested on their own. */
object SyncRules {

    /** The collections, parents before the records that point at them. */
    val COLLECTIONS = listOf("people", "window_types", "jobs", "job_notes", "visits", "runs", "crews")

    /** Records per batch request; the server allows 50. */
    const val BATCH_SIZE = 50

    /** Records per page when pulling. */
    const val PAGE_SIZE = 200

    /** How far before the cursor each pull starts, for writes that were finishing as the last one ran. */
    const val LOOKBACK_MS = 5_000L

    /**
     * Whether a pulled record leaves the local copy alone: only when this phone changed it
     * since (dirty) and its change is newer. It will be pushed; the server keeps whichever
     * edit is newer. On equal times the server's copy wins. A delete is an edit like any
     * other, so the newer of a delete and a change wins.
     */
    fun keepLocal(local: LocalEdit?, remoteEditedAt: Long): Boolean =
        local != null && local.dirty && local.editedAt > remoteEditedAt

    /**
     * The first page of a pull: everything updated since a little before the cursor.
     * Records seen again are applied again, which changes nothing.
     */
    fun firstPageFilter(cursor: SyncState?): String? {
        if (cursor == null || cursor.updated.isEmpty()) return null
        return "updated >= ${quote(shift(cursor.updated, -LOOKBACK_MS))}"
    }

    /** The pages after one ending at [updated] and [id], in the order the server sorts them. */
    fun nextPageFilter(start: String?, updated: String, id: String): String {
        val after = "(updated > ${quote(updated)} || (updated = ${quote(updated)} && id > ${quote(id)}))"
        return if (start == null) after else "$start && $after"
    }

    /** A record with this name (ignoring case) that isn't deleted. */
    fun sameNameFilter(name: String): String = "name:lower = ${quote(name.lowercase())} && deleted = false"

    /** A string for a PocketBase filter. */
    fun quote(text: String): String = "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

    private val UPDATED = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS'Z'")

    /** Moves one of the server's `updated` times ("2026-12-22 09:07:59.158Z") by [ms]. */
    fun shift(updated: String, ms: Long): String = try {
        val t = LocalDateTime.parse(updated, UPDATED).toInstant(ZoneOffset.UTC).plusMillis(ms)
        UPDATED.format(LocalDateTime.ofInstant(t, ZoneOffset.UTC))
    } catch (_: Exception) {
        updated
    }

    /** The offset from the quickest of several (sentAt, receivedAt, serverNow) round trips. */
    fun bestOffset(trips: List<Triple<Long, Long, Long>>): Long =
        trips.minBy { it.second - it.first }.let { clockOffset(it.first, it.second, it.third) }

    /** The phone's clock offset from one request: server time minus the local midpoint. */
    fun clockOffset(sentAt: Long, receivedAt: Long, serverNow: Long): Long =
        serverNow - (sentAt + receivedAt) / 2

    /**
     * Window type [from] becomes [to] inside a counts list ([{"id": typeId, ...}]). Text that
     * isn't such a list is returned unchanged.
     */
    fun renameTypeInCounts(text: String, from: String, to: String): String {
        if (text.isBlank() || !text.contains(from)) return text
        return try {
            val array = JSONArray(text)
            var changed = false
            for (i in 0 until array.length()) {
                val o = array.optJSONObject(i) ?: continue
                if (o.opt("id")?.toString() == from) {
                    o.put("id", to)
                    changed = true
                }
            }
            if (changed) array.toString() else text
        } catch (_: JSONException) {
            text
        }
    }

    /**
     * Window type [from] becomes [to] in a person's paces per type ({"typeId": {...}}). If
     * both are there, the paces already set for [to] are kept.
     */
    fun renameTypeInPaces(text: String, from: String, to: String): String {
        if (text.isBlank() || !text.contains(from)) return text
        return try {
            val o = JSONObject(text)
            if (!o.has(from)) return text
            val moved = o.get(from)
            o.remove(from)
            if (!o.has(to)) o.put(to, moved)
            o.toString()
        } catch (_: JSONException) {
            text
        }
    }
}
