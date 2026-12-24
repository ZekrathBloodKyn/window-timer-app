package dev.wolsey.windowtimer.timer

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.edit
import dev.wolsey.windowtimer.data.Gap
import dev.wolsey.windowtimer.data.db.AppDatabase
import dev.wolsey.windowtimer.data.sync.ApiException
import dev.wolsey.windowtimer.data.sync.Auth
import dev.wolsey.windowtimer.data.sync.EditClock
import dev.wolsey.windowtimer.data.sync.PocketBase
import dev.wolsey.windowtimer.data.sync.Realtime
import dev.wolsey.windowtimer.data.sync.SessionClient
import dev.wolsey.windowtimer.data.sync.SignedOutException
import dev.wolsey.windowtimer.data.sync.Sync
import dev.wolsey.windowtimer.data.sync.SyncAccount
import dev.wolsey.windowtimer.data.sync.SyncJson
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

/**
 * Connects the run on this phone to the crew's shared timer on the server, for the timer
 * service. The service keeps timing and sounding the alerts itself, online or not; this
 * uploads the timer, sends what's done on this phone, and passes on what other phones do.
 *
 * - **Following:** a realtime connection while the run lasts, and a check every 5 seconds
 *   whenever that connection is down (every minute while it's up, as a backstop).
 * - **Changes** made here are queued and sent in order, each on the latest copy (see
 *   [SessionClient.send]). They're kept until sent, so a phone offline for a while catches up.
 * - **Started offline:** the timer uploads when the server can be reached. If the job got a
 *   timer meanwhile, this phone joins it, keeping its own timing so "Keep separate" can split
 *   it back out (see docs/sync-decisions.md).
 *
 * Signed out, everything here does nothing and the run stays on this phone, as before syncing.
 */
object SessionLink {

    /** What the service does with what other phones did. Called on the main thread. */
    interface Listener {
        /** The shared timer as it is now. [joined]: this phone just joined it automatically. */
        fun onShared(session: SharedSession, joined: Boolean)

        /** Finished or cancelled on another phone. */
        fun onEnded(session: SharedSession)
    }

    /**
     * Whether this phone's run is shared: [OFF] on its own (not signed in, or no run), [WAITING]
     * signed in but the server can't be reached yet, [SHARED] following the crew's timer on the
     * server.
     */
    enum class Mode { OFF, WAITING, SHARED }

    /** For the Timer screen: whether the run is shared, and what this phone may do to it. */
    data class Sharing(
        val mode: Mode = Mode.OFF,
        val session: SharedSession? = null,
        val autoJoined: Boolean = false,
        val canCancel: Boolean = true
    )

    private val _sharing = MutableStateFlow(Sharing())
    val sharing: StateFlow<Sharing> = _sharing.asStateFlow()

    /** The shared timer each time another phone changes it, for the screen to show its inputs. */
    private val _remote = MutableStateFlow<SharedSession?>(null)
    val remote: StateFlow<SharedSession?> = _remote.asStateFlow()

    private const val PREFS = "shared_timer"
    private const val TAG = "SessionLink"
    private const val QUIET_POLL_MS = 60_000L
    private const val POLL_MS = 5_000L
    private const val RETRY_MS = 15_000L
    private const val OFFSET_EVERY_MS = 10 * 60_000L

    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val kicks = Channel<Unit>(Channel.CONFLATED)
    private val lock = Any()

    // All guarded by [lock], and saved with [save].
    /** The latest copy from the server; before it's uploaded, this phone's own. */
    private var session: SharedSession? = null
    /** Changes made here, oldest first, not yet sent. */
    private val pending = mutableListOf<SessionAction>()
    /** This phone's own timer, kept after joining one automatically, for "Keep separate". */
    private var ownTimer: SharedSession? = null
    private var joinedAt = 0L
    /** Set after "Keep separate": the run stays on this phone. */
    private var localOnly = false
    /** What a run begun on this phone started with, until the screen adds its inputs. */
    private var begunWith: SessionInputs? = null

    private var listener: Listener? = null
    private var loop: Job? = null
    @Volatile private var auth: Auth? = null
    @Volatile private var realtime: Realtime? = null

    // ---------------------------------------------------------------- from the service

    /** A run just started on this phone: share it as [local] (not yet uploaded). */
    fun begin(context: Context, local: SharedSession, listener: Listener) {
        synchronized(lock) {
            reset()
            session = local
            begunWith = local.inputs
            save(context)
        }
        attach(context, listener)
    }

    /**
     * The crew, times and so on entered on the Timer screen that started the run: added to
     * what it began with, keeping anyone who has joined since. Once, and only for a run begun
     * on this phone.
     */
    fun shareStartInputs(context: Context, inputs: SessionInputs) {
        val base = synchronized(lock) { begunWith.also { begunWith = null } } ?: return
        act(context, SessionAction.Inputs(inputs, base))
    }

    /** This phone joins [shared], a timer already running, as its own person. */
    fun join(context: Context, shared: SharedSession, listener: Listener) {
        synchronized(lock) {
            reset()
            session = shared
            save(context)
        }
        attach(context, listener)
        scope.launch {
            val me = AppDatabase.get(context).personDao().findOwner() ?: return@launch
            act(context, SessionAction.Join(me.id, EditClock.now(), emptyList()))
        }
    }

    /** The service picked a run back up after Android killed the app: carry on sharing it. */
    fun restore(context: Context, listener: Listener): SharedSession? {
        val restored = synchronized(lock) {
            load(context)
            if (localOnly) null else session?.let { view() }
        }
        if (restored != null) attach(context, listener)
        return restored
    }

    /** Something done to the run on this phone. */
    fun act(context: Context, action: SessionAction) {
        synchronized(lock) {
            val s = session ?: return
            if (localOnly) return
            // Not uploaded yet: it's part of what gets uploaded. Queued too, as an action is
            // a no-op on a copy that already has it, and needed on one that doesn't.
            if (!s.uploaded) session = action.applyTo(s) ?: s
            // Only the latest estimate matters. Changes to the inputs go as one, where the
            // first one was.
            if (action is SessionAction.Retime) pending.removeAll { it is SessionAction.Retime }
            val earlier = pending.indexOfFirst { it is SessionAction.Inputs }
            if (action is SessionAction.Inputs && earlier >= 0) {
                pending[earlier] = (pending[earlier] as SessionAction.Inputs).then(action)
            } else {
                pending += action
            }
            save(context)
            publish()
            // What a newly opened screen picks up must include this phone's own changes.
            if (action is SessionAction.Inputs && _remote.value != null) _remote.value = view()
        }
        kicks.trySend(Unit)
    }

    /** The run is saved as [runId]: finish the shared timer, with the run, and stop following it. */
    fun finish(context: Context, runId: String) = end(context, "finish", runId)

    /** Leaves the shared timer, which carries on for the others: "Not me" after joining. */
    fun leave(context: Context) = end(context, "leave", "")

    /** Discarded on this phone: cancel the shared timer if allowed, otherwise just leave it. */
    fun cancel(context: Context) = end(context, "cancel", "")

    /**
     * "Keep separate": this phone's own timer, split back out of the one it joined
     * automatically. It stays on this phone from now on. Null if there's nothing to split.
     */
    fun separate(context: Context): SharedSession? {
        val own = synchronized(lock) {
            val own = ownTimer ?: return null
            val shared = session ?: return null
            SessionMerge.separate(own, joinedAt, shared)
        }
        end(context, "leave", "")
        synchronized(lock) {
            session = own
            localOnly = true
            save(context)
        }
        _remote.value = own
        return own
    }

    /**
     * Sync merged people or window types into others: the timer follows them. The shared
     * copy is corrected too, as it may name this phone's copies.
     */
    fun followMerges(context: Context, people: Map<String, String>, types: Map<String, String>) {
        if (people.isEmpty() && types.isEmpty()) return
        val fix = synchronized(lock) {
            if (session == null) load(context)
            val s = session ?: return
            val before = view().inputs
            session = s.rewritten(people, types)
            ownTimer = ownTimer?.rewritten(people, types)
            val queued = pending.map { it.rewritten(people, types) }
            pending.clear()
            pending += queued
            save(context)
            publish()
            view().inputs.takeIf { s.uploaded && !localOnly && it != before }?.let { SessionAction.Inputs(it, before) }
        }
        if (fix != null) act(context, fix)
        synchronized(lock) { session?.let { _remote.value = view() } }
    }

    /** The id the run should be saved under: the shared timer's, so every phone's copy is one run. */
    fun runId(): String? = synchronized(lock) { session?.takeIf { !localOnly }?.id }

    /** Stops following the timer (the run on this phone is over). */
    fun detach(context: Context) {
        stopLoop()
        synchronized(lock) {
            reset()
            save(context)
        }
        listener = null
        _sharing.value = Sharing()
        _remote.value = null
    }

    // ---------------------------------------------------------------- for the Timer screen

    /** The timers running on the server now, to offer joining; empty when signed out or offline. */
    suspend fun activeSessions(context: Context): List<SharedSession> = withContext(Dispatchers.IO) {
        val (api, _) = Sync.server(context) ?: return@withContext emptyList()
        try {
            SessionClient(api).active()
        } catch (_: IOException) {
            emptyList()
        } catch (_: ApiException) {
            emptyList()
        }
    }

    /** The shared timer this phone is following, if any. */
    fun current(context: Context): SharedSession? = synchronized(lock) {
        if (session == null) load(context)
        session?.takeIf { !localOnly }?.let { view() }
    }

    // ---------------------------------------------------------------- ending

    /**
     * Ends following the timer, and tells the server ([kind]: finish, cancel or leave),
     * now or, offline, at the next data sync ([sendPendingEnd]).
     */
    private fun end(context: Context, kind: String, runId: String) {
        stopLoop()
        val app = context.applicationContext
        synchronized(lock) {
            val s = session
            // Even before the upload is confirmed: one may be on its way, and would leave the
            // job's timer running with nobody on it.
            if (s != null && !localOnly) {
                app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit(commit = true) {
                    putString("end", JSONObject().put("session", s.encode()).put("kind", kind).put("run", runId).toString())
                }
            }
            reset()
            save(app)
        }
        listener = null
        _sharing.value = Sharing()
        _remote.value = null
        scope.launch {
            val (api, _) = Sync.server(app) ?: return@launch
            sendPendingEnd(app, SessionClient(api))
        }
    }

    /** Sends a finish, cancel or leave that couldn't be sent when it happened. */
    suspend fun sendPendingEnd(context: Context, client: SessionClient) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val end = prefs.getString("end", null)?.let { JSONObject(it) } ?: return
        try {
            val saved = SharedSession.decode(end.getString("session"))
            val latest = saved?.let { client.get(it.id) }
            if (latest == null) {
                // Never uploaded: nothing to tell the server.
                prefs.edit(commit = true) { remove("end") }
                return
            }
            val owner = AppDatabase.get(context).personDao().findOwner()
            when (end.getString("kind")) {
                "finish" -> {
                    val db = AppDatabase.get(context)
                    val run = db.runDao().getById(end.getString("run"))
                    // Sent with the timer unless the data sync already has.
                    val record = run?.takeIf { it.run.dirty }?.let { SyncJson.run(it) }
                    if (client.finish(latest, record).applied && run != null && record != null) {
                        db.syncDao().sentRun(run.run.id, run.run.editedAt)
                    }
                }
                "cancel" -> try {
                    client.send(latest, SessionAction.Cancel)
                } catch (_: SessionClient.Refused) {
                    // Only the starter or an admin can cancel: this phone just leaves it.
                    owner?.let { client.send(latest, SessionAction.Leave(it.id)) }
                }
                "leave" -> owner?.let { client.send(latest, SessionAction.Leave(it.id)) }
            }
            prefs.edit(commit = true) { remove("end") }
        } catch (e: IOException) {
            Log.i(TAG, "Couldn't reach the server to end the timer; the next sync tries again", e)
        } catch (e: ApiException) {
            Log.w(TAG, "The server refused ending the timer", e)
            prefs.edit(commit = true) { remove("end") }
        } catch (e: SessionClient.Refused) {
            prefs.edit(commit = true) { remove("end") }
        }
    }

    // ---------------------------------------------------------------- following

    private fun attach(context: Context, listener: Listener) {
        this.listener = listener
        publish()
        stopLoop()
        val app = context.applicationContext
        loop = scope.launch { follow(app) }
    }

    private fun stopLoop() {
        loop?.cancel()
        loop = null
        realtime?.close()
        realtime = null
    }

    private suspend fun follow(app: Context) {
        var server: Pair<PocketBase, Auth>? = null
        var offsetAt = 0L
        var listening: Job? = null
        var listeningTo = ""
        val connected = java.util.concurrent.atomic.AtomicBoolean(false)
        try {
            while (currentCoroutineContext().isActive) {
                if (server == null) {
                    server = Sync.server(app)
                    if (server == null) {
                        if (SyncAccount.currentAuth(app) == null) return   // signed out: stays on this phone
                        setMode(Mode.WAITING)
                        delay(RETRY_MS)
                        continue
                    }
                    auth = server.second
                    offsetAt = 0L
                }
                val (api, _) = server
                try {
                    if (System.currentTimeMillis() - offsetAt > OFFSET_EVERY_MS) {
                        SyncAccount.setClockOffset(app, api.measureOffset())
                        offsetAt = System.currentTimeMillis()
                    }
                    if (step(app, SessionClient(api))) return
                    setMode(Mode.SHARED)
                    val id = synchronized(lock) { session?.id }.orEmpty()
                    if (id.isNotEmpty() && (listening?.isActive != true || listeningTo != id)) {
                        listening?.cancel()
                        realtime?.close()
                        listeningTo = id
                        listening = scope.launch { listen(api, id, connected) }
                    }
                } catch (_: IOException) {
                    server = null
                    setMode(Mode.WAITING)
                } catch (_: SignedOutException) {
                    SyncAccount.setNeedsSignIn(app, true)
                    server = null
                    setMode(Mode.WAITING)
                } catch (e: ApiException) {
                    Log.w(TAG, "The server refused a change to the shared timer", e)
                } catch (e: org.json.JSONException) {
                    Log.w(TAG, "Unexpected answer from the server", e)
                }
                withTimeoutOrNull(if (server != null && connected.get()) QUIET_POLL_MS else POLL_MS) { kicks.receive() }
            }
        } finally {
            listening?.cancel()
            realtime?.close()
        }
    }

    /** The realtime connection for timer [id], reconnecting when it drops. */
    private suspend fun listen(api: PocketBase, id: String, connected: java.util.concurrent.atomic.AtomicBoolean) {
        while (currentCoroutineContext().isActive) {
            val rt = Realtime(api)
            realtime = rt
            try {
                rt.listen(
                    listOf("${SessionClient.COLLECTION}/$id"),
                    onSubscribed = { connected.set(true); kicks.trySend(Unit) },
                    onEvent = { _, record ->
                        accept(SharedSession.fromJson(record))
                        kicks.trySend(Unit)   // a round of the loop checks for new crew members
                    }
                )
                return   // closed on purpose
            } catch (_: IOException) {
            } catch (_: ApiException) {
            } catch (_: org.json.JSONException) {
            } finally {
                connected.set(false)
            }
            delay(POLL_MS)
        }
    }

    /**
     * One round: upload a timer that isn't on the server yet, send what's queued, and read
     * the latest copy. Returns true when the timer has ended.
     */
    private suspend fun step(app: Context, client: SessionClient): Boolean {
        val start = synchronized(lock) { session } ?: return true
        if (!start.uploaded) upload(app, client, start)
        while (true) {
            val (current, action) = synchronized(lock) {
                val s = session ?: return true
                val a = pending.firstOrNull() ?: break
                s to a
            }
            val sent = try {
                client.send(current, action)
            } catch (e: SessionClient.Refused) {
                Log.i(TAG, "Refused: ${e.message}")
                SessionClient.Sent(current, false)
            }
            synchronized(lock) {
                if (session?.id != current.id) return false
                pending.remove(action)
                session = sent.session
                save(app)
                publish()
            }
            if (sent.session.status.ended) return accept(sent.session)
        }
        val id = synchronized(lock) { session?.id } ?: return true
        val latest = client.get(id) ?: return false
        if (accept(latest)) return true
        fetchUnknownPeople(app)
        return false
    }

    /** People on the crew that a sync already tried to bring, so it isn't asked again each round. */
    private var askedFor = emptySet<String>()

    /**
     * Someone on the shared crew this phone doesn't have yet (they were added on another
     * phone moments ago): sync now rather than at the next change, so they show up.
     */
    private suspend fun fetchUnknownPeople(app: Context) {
        val crew = synchronized(lock) { session?.let { view().inputs.crewIds } }.orEmpty().toSet()
        val unknown = crew - AppDatabase.get(app).personDao().everyone().map { it.id }.toSet()
        if (unknown.isNotEmpty() && !askedFor.containsAll(unknown)) {
            askedFor = askedFor + unknown
            Sync.requestNow(app)
        }
    }

    /**
     * Uploads this phone's timer. If the job already has one, joins it instead: this phone's
     * person goes on its crew with their own start and time away.
     */
    private suspend fun upload(app: Context, client: SessionClient, local: SharedSession) {
        when (val result = client.create(local)) {
            is SessionClient.Upload.Created -> synchronized(lock) {
                if (session?.id != local.id) return
                session = result.session
                save(app)
                publish()
            }
            is SessionClient.Upload.Taken -> {
                val shared = client.get(result.sessionId) ?: return
                val mine = synchronized(lock) { session ?: return }
                val me = AppDatabase.get(app).personDao().findOwner()
                val now = EditClock.now()
                val joined = if (me == null) shared
                else client.send(shared, SessionAction.Join(me.id, mine.startedAtServer, awayOf(mine, now))).session
                synchronized(lock) {
                    if (session?.id != local.id) return
                    ownTimer = mine
                    joinedAt = now
                    session = joined
                    pending.clear()   // they're in this phone's own timer and its time away
                    save(app)
                    publish()
                }
                notify { it.onShared(joined, true) }
                _remote.value = joined
            }
        }
    }

    /** The times this phone's own timer was paused, from its start, as time away. */
    private fun awayOf(mine: SharedSession, now: Long): List<Gap> {
        val gaps = mutableListOf<Gap>()
        var pausedAt: Long? = null
        synchronized(lock) { pending.toList() }.forEach {
            when (it) {
                is SessionAction.Pause -> if (pausedAt == null) pausedAt = it.at
                is SessionAction.Resume -> pausedAt?.let { from ->
                    gaps += Gap(from - mine.startedAtServer, it.at - mine.startedAtServer)
                    pausedAt = null
                }
                else -> Unit
            }
        }
        (pausedAt ?: mine.pausedAtServer.takeIf { mine.paused })?.let {
            gaps += Gap(it - mine.startedAtServer, now - mine.startedAtServer)
        }
        return gaps.filter { it.toMs > it.fromMs }
    }

    /** A newer copy from the server. Returns true when the timer has ended. */
    private fun accept(remote: SharedSession): Boolean {
        val view = synchronized(lock) {
            val s = session ?: return true
            if (remote.id != s.id) return false
            if (remote.version < s.version || (remote.version == s.version && s.uploaded)) return remote.status.ended
            session = remote
            publish()
            view()
        }
        if (remote.status.ended) {
            stopLoop()
            notify { it.onEnded(remote) }
            return true
        }
        notify { it.onShared(view, false) }
        _remote.value = view
        return false
    }

    // ---------------------------------------------------------------- state

    /** The timer as this phone sees it: the latest copy with what's still queued here. */
    private fun view(): SharedSession {
        var v = session ?: error("no session")
        if (v.uploaded) pending.forEach { a -> v = a.applyTo(v) ?: v }
        return v
    }

    private fun publish() {
        val s = session ?: return
        val me = auth
        _sharing.value = _sharing.value.copy(
            session = view(),
            autoJoined = ownTimer != null,
            canCancel = !s.uploaded || me == null || me.isAdmin || s.startedBy == me.userId
        )
    }

    private fun setMode(mode: Mode) {
        _sharing.value = _sharing.value.copy(mode = mode)
        synchronized(lock) { publish() }
    }

    private fun notify(call: (Listener) -> Unit) {
        main.post { listener?.let(call) }
    }

    private fun reset() {
        askedFor = emptySet()
        session = null
        pending.clear()
        ownTimer = null
        joinedAt = 0L
        localOnly = false
        begunWith = null
    }

    private fun save(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit {
            putString("session", session?.encode())
            putString("pending", JSONArray().apply { pending.forEach { put(it.encode()) } }.toString())
            putString("own", ownTimer?.encode())
            putLong("joined_at", joinedAt)
            putBoolean("local_only", localOnly)
        }
    }

    private fun load(context: Context) {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        reset()
        session = SharedSession.decode(p.getString("session", null))
        try {
            val a = JSONArray(p.getString("pending", "[]"))
            (0 until a.length()).mapNotNullTo(pending) { SessionAction.decode(a.getJSONObject(it)) }
        } catch (_: org.json.JSONException) {
        }
        ownTimer = SharedSession.decode(p.getString("own", null))
        joinedAt = p.getLong("joined_at", 0L)
        localOnly = p.getBoolean("local_only", false)
    }
}
