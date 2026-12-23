package dev.wolsey.windowtimer.data.sync

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/** The server answered with an error. [data] is PocketBase's error detail (may be empty). */
open class ApiException(val status: Int, message: String, val data: JSONObject) : Exception(message) {
    /** A unique-name clash on [field] (two records with the same name). */
    fun isNotUnique(field: String = "name"): Boolean =
        data.optJSONObject(field)?.optString("code") == "validation_not_unique"
}

/** One request in a batch was refused, so none of the batch was saved. */
class BatchException(val index: Int, status: Int, message: String, data: JSONObject) :
    ApiException(status, message, data)

/** The account is signed out on the server (bad or expired token): sign in again. */
class SignedOutException : Exception("Signed out")

/** Who is signed in, from the server's answer to signing in. */
data class Auth(val token: String, val userId: String, val email: String, val role: String) {
    val isAdmin: Boolean get() = role == "admin"

    /** The account as JSON, for keeping it (encrypted) on the phone. */
    fun toJson(): String = JSONObject()
        .put("token", token).put("userId", userId).put("email", email).put("role", role).toString()

    companion object {
        fun fromJson(text: String): Auth? = try {
            val o = JSONObject(text)
            Auth(o.getString("token"), o.getString("userId"), o.optString("email"), o.optString("role"))
        } catch (_: Exception) {
            null
        }

        /**
         * When [token] stops working, in epoch ms, from its own `exp` claim; null if it can't
         * be read. PocketBase tokens are JWTs: the middle part is base64url JSON.
         */
        fun expiresAt(token: String): Long? = try {
            val payload = token.split('.')[1]
            val json = String(Base64.getUrlDecoder().decode(payload.trimEnd('=')))
            JSONObject(json).getLong("exp") * 1000
        } catch (_: Exception) {
            null
        }

        internal fun fromResponse(o: JSONObject): Auth {
            val record = o.getJSONObject("record")
            return Auth(o.getString("token"), record.getString("id"), record.optString("email"), record.optString("role"))
        }
    }
}

/**
 * Calls one PocketBase server at [baseUrl] (such as https://timer.example.com). Blocking:
 * call it off the main thread. Network failures throw [IOException]; error answers throw
 * [ApiException]. [token] is sent with every request when set.
 */
class PocketBase(val baseUrl: String, var token: String? = null) {

    /** Signs in with email and password, and keeps the token for the requests that follow. */
    fun signIn(email: String, password: String): Auth =
        Auth.fromResponse(
            call("POST", "/api/collections/users/auth-with-password",
                JSONObject().put("identity", email).put("password", password)) as JSONObject
        ).also { token = it.token }

    /**
     * A fresh token for the account signed in. Also confirms the token still works: the
     * server treats a bad token as nobody, and nobody's lists are just empty.
     */
    fun refresh(): Auth = try {
        Auth.fromResponse(call("POST", "/api/collections/users/auth-refresh", null) as JSONObject)
            .also { token = it.token }
    } catch (e: ApiException) {
        if (e.status == 401 || e.status == 403 || e.status == 404) throw SignedOutException() else throw e
    }

    /**
     * Confirms [auth] still works and brings its role up to date. A bad token isn't refused
     * by the server: it reads as a guest, who sees no records. So this reads the account's own
     * user record, which a guest can't. A token is refreshed only when it has less than
     * [REFRESH_BEFORE_MS] left, as refreshes count against the server's sign-in limit (ten a
     * minute) and a sync can run every few seconds while someone is editing.
     */
    fun check(auth: Auth, nowMs: Long = System.currentTimeMillis()): Auth {
        token = auth.token
        val expires = Auth.expiresAt(auth.token)
        if (expires == null || expires - nowMs < REFRESH_BEFORE_MS) return refresh()
        val record = try {
            call("GET", "/api/collections/users/records/${auth.userId}", null) as JSONObject
        } catch (e: ApiException) {
            if (e.status == 403 || e.status == 404) throw SignedOutException() else throw e
        }
        return auth.copy(email = record.optString("email", auth.email), role = record.optString("role", auth.role))
    }

    /** The server's clock, in ms. */
    fun serverTime(): Long = (call("GET", "/api/time", null) as JSONObject).getLong("now")

    /** One page of a collection, sorted by `updated` then id. */
    fun page(collection: String, filter: String?, perPage: Int): List<JSONObject> {
        val query = buildString {
            append("?sort=updated,id&perPage=").append(perPage).append("&skipTotal=1")
            if (filter != null) append("&filter=").append(URLEncoder.encode(filter, "UTF-8"))
        }
        val items = (call("GET", "/api/collections/$collection/records$query", null) as JSONObject)
            .getJSONArray("items")
        return (0 until items.length()).map { items.getJSONObject(it) }
    }

    /** The first record matching [filter], or null. */
    fun find(collection: String, filter: String): JSONObject? {
        val query = "?perPage=1&skipTotal=1&filter=" + URLEncoder.encode(filter, "UTF-8")
        val items = (call("GET", "/api/collections/$collection/records$query", null) as JSONObject)
            .getJSONArray("items")
        return if (items.length() == 0) null else items.getJSONObject(0)
    }

    /** One record by id, or null if there's none. */
    fun get(collection: String, id: String): JSONObject? = try {
        call("GET", "/api/collections/$collection/records/$id", null) as JSONObject
    } catch (e: ApiException) {
        if (e.status == 404) null else throw e
    }

    /** Tells the server which records a realtime connection ([Realtime]) wants to hear about. */
    fun subscribe(clientId: String, topics: List<String>) {
        call("POST", "/api/realtime", JSONObject().put("clientId", clientId).put("subscriptions", JSONArray(topics)))
    }

    /**
     * The phone's clock offset from the server, from [samples] round trips: the one that took
     * least time is the most exact.
     */
    fun measureOffset(samples: Int = 3): Long {
        val trips = (1..samples).map {
            val sentAt = System.currentTimeMillis()
            val now = serverTime()
            Triple(sentAt, System.currentTimeMillis(), now)
        }
        return SyncRules.bestOffset(trips)
    }

    /** Creates a record and returns it as saved. */
    fun create(collection: String, body: JSONObject): JSONObject =
        call("POST", "/api/collections/$collection/records", body) as JSONObject

    /** Changes some of a record's fields and returns it as saved. */
    fun update(collection: String, id: String, body: JSONObject): JSONObject =
        call("PATCH", "/api/collections/$collection/records/$id", body) as JSONObject

    /**
     * Creates or updates each record (by its id) in one transaction: all are saved or none.
     * A refusal throws [BatchException] naming the record.
     */
    fun upsert(collection: String, records: List<JSONObject>) {
        batch(records.map { upsertRequest(collection, it) })
    }

    /**
     * Sends [requests] (from [upsertRequest] and [updateRequest]) in one transaction: all are
     * saved or none. A refusal throws [BatchException] naming the request.
     */
    fun batch(requests: List<JSONObject>) {
        try {
            call("POST", "/api/batch", JSONObject().put("requests", JSONArray(requests)))
        } catch (e: ApiException) {
            // {"data": {"requests": {"<index>": {"response": {"status", "message", "data"}}}}}
            val failed = e.data.optJSONObject("requests") ?: throw e
            val key = failed.keys().asSequence().firstOrNull() ?: throw e
            val response = failed.optJSONObject(key)?.optJSONObject("response") ?: throw e
            throw BatchException(
                key.toIntOrNull() ?: throw e,
                response.optInt("status", e.status),
                response.optString("message", e.message.orEmpty()),
                response.optJSONObject("data") ?: JSONObject()
            )
        }
    }

    /** One record created or replaced, as a request inside a batch ([batch]). */
    fun upsertRequest(collection: String, record: JSONObject): JSONObject =
        JSONObject().put("method", "PUT").put("url", "/api/collections/$collection/records").put("body", record)

    /** Changes to the record [id], as a request inside a batch. */
    fun updateRequest(collection: String, id: String, body: JSONObject): JSONObject =
        JSONObject().put("method", "PATCH").put("url", "/api/collections/$collection/records/$id").put("body", body)

    /**
     * Sends one request. The server limits how often each address may call it; when the
     * limit is hit (429), this waits and tries again, three times, before giving up.
     */
    private fun call(method: String, path: String, body: JSONObject?): Any {
        var wait = 1_000L
        repeat(RETRIES) {
            try {
                return send(method, path, body)
            } catch (e: ApiException) {
                if (e.status != 429) throw e
            }
            Thread.sleep(wait)
            wait *= 2
        }
        return send(method, path, body)
    }

    private fun send(method: String, path: String, body: JSONObject?): Any {
        val connection = URL(baseUrl.trimEnd('/') + path).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = method
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("Accept", "application/json")
            token?.let { connection.setRequestProperty("Authorization", it) }
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.outputStream.use { it.write(body.toString().toByteArray()) }
            }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            val parsed = if (text.isBlank()) JSONObject() else try {
                JSONTokener(text).nextValue()
            } catch (_: Exception) {
                JSONObject().put("message", text.take(200))
            }
            if (status !in 200..299) {
                val o = parsed as? JSONObject ?: JSONObject()
                if (status == 401) throw SignedOutException()
                if (rateLimitedInBatch(o)) throw ApiException(429, "Too Many Requests.", JSONObject())
                throw ApiException(status, o.optString("message", "HTTP $status"), o.optJSONObject("data") ?: JSONObject())
            }
            return parsed
        } finally {
            connection.disconnect()
        }
    }

    /**
     * Every record inside a batch counts against the server's limits on its own. A batch
     * refused that way comes back as 400 naming the record that hit the limit (429); it's
     * treated as a plain 429, to wait and send again.
     */
    private fun rateLimitedInBatch(o: JSONObject): Boolean {
        val requests = o.optJSONObject("data")?.optJSONObject("requests") ?: return false
        return requests.keys().asSequence().any {
            requests.optJSONObject(it)?.optJSONObject("response")?.optInt("status") == 429
        }
    }

    companion object {
        /** Refresh a token once it has less than this left; tokens last a week. */
        const val REFRESH_BEFORE_MS = 3L * 24 * 60 * 60 * 1000
        private const val RETRIES = 3
    }
}
