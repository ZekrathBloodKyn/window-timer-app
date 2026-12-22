package dev.wolsey.windowtimer.data.sync

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONObject

/**
 * PocketBase's realtime connection: a long-lived request the server writes events to
 * (server-sent events). [listen] blocks while it's open, so call it off the main thread.
 */
class Realtime(private val api: PocketBase) {

    @Volatile private var connection: HttpURLConnection? = null
    @Volatile private var closed = false

    /**
     * Connects, subscribes to [topics] (such as `sessions/<id>`), calls [onSubscribed] once
     * the server is sending, and then [onEvent] with each event's record, until the
     * connection drops (IOException) or [close] is called (returns).
     */
    fun listen(topics: List<String>, onSubscribed: () -> Unit, onEvent: (action: String, record: JSONObject) -> Unit) {
        val c = URL(api.baseUrl.trimEnd('/') + "/api/realtime").openConnection() as HttpURLConnection
        connection = c
        if (closed) return
        try {
            c.connectTimeout = 15_000
            // The server closes a quiet connection after five minutes; a read that waits
            // longer than that means the network went away without saying so.
            c.readTimeout = IDLE_MS
            c.instanceFollowRedirects = false
            c.setRequestProperty("Accept", "text/event-stream")
            if (c.responseCode != 200) throw IOException("Realtime refused: ${c.responseCode}")
            var event = ""
            val data = StringBuilder()
            c.inputStream.bufferedReader().useLines { lines ->
                for (line in lines) {
                    when {
                        line.startsWith("event:") -> event = line.substringAfter(':').trim()
                        line.startsWith("data:") -> data.append(line.substringAfter(':').trimStart())
                        line.isEmpty() && data.isNotEmpty() -> {
                            val body = JSONObject(data.toString())
                            data.setLength(0)
                            if (event == "PB_CONNECT") {
                                api.subscribe(body.getString("clientId"), topics)
                                onSubscribed()
                            } else {
                                body.optJSONObject("record")?.let { onEvent(body.optString("action"), it) }
                            }
                        }
                    }
                }
            }
            if (!closed) throw IOException("Realtime connection ended")
        } catch (e: IOException) {
            if (!closed) throw e
        } finally {
            c.disconnect()
        }
    }

    /** Ends [listen], from any thread. */
    fun close() {
        closed = true
        connection?.disconnect()
    }

    private companion object {
        const val IDLE_MS = 6 * 60_000
    }
}
