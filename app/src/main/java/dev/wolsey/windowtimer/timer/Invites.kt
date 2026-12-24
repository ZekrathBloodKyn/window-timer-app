package dev.wolsey.windowtimer.timer

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import dev.wolsey.windowtimer.MainActivity
import dev.wolsey.windowtimer.data.db.AppDatabase
import dev.wolsey.windowtimer.data.sync.ApiException
import dev.wolsey.windowtimer.data.sync.Auth
import dev.wolsey.windowtimer.data.sync.EditClock
import dev.wolsey.windowtimer.data.sync.Invite
import dev.wolsey.windowtimer.data.sync.InviteClient
import dev.wolsey.windowtimer.data.sync.InviteStatus
import dev.wolsey.windowtimer.data.sync.PocketBase
import dev.wolsey.windowtimer.data.sync.Realtime
import dev.wolsey.windowtimer.data.sync.SessionClient
import dev.wolsey.windowtimer.data.sync.SignedOutException
import dev.wolsey.windowtimer.data.sync.Sync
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

/**
 * Who this phone wants invited to its run: [personIds] for job [jobName], and once the run
 * has started, its shared timer [sessionId]. Only people linked to another account are
 * actually invited.
 */
data class InvitePlan(
    val jobName: String = "",
    val personIds: List<String> = emptyList(),
    val sessionId: String = "",
    /** When it last changed, on this phone's clock. */
    val at: Long = 0L
) {
    /** The run has started. */
    val started: Boolean get() = sessionId.isNotEmpty()

    /** The plan as JSON, for keeping it. */
    fun encode(): String = JSONObject().put("job", jobName).put("people", JSONArray(personIds))
        .put("session", sessionId).put("at", at).toString()

    companion object {
        /** A plan from [encode]; an empty one if there's none. */
        fun decode(text: String?): InvitePlan = try {
            val o = JSONObject(text ?: return InvitePlan())
            val a = o.optJSONArray("people") ?: JSONArray()
            InvitePlan(o.optString("job"), (0 until a.length()).map { a.getString(it) }, o.optString("session"), o.optLong("at"))
        } catch (_: org.json.JSONException) {
            InvitePlan()
        }
    }
}

/**
 * What to send to bring the invites on the server in line with the plan: people to [create]
 * invites for, invites to [update] to the plan's job and run, and invites to [close]. The
 * [declined] ones are also closed, after the screen is told.
 */
data class InviteChanges(
    val create: List<String> = emptyList(),
    val update: List<Invite> = emptyList(),
    val close: List<Invite> = emptyList(),
    val declined: List<Invite> = emptyList()
)

/** What the invited phone does when the run it's invited to has started. */
enum class Arrival {
    /** Nothing running here, and arrived at the job: join it. */
    JOIN,
    /** Already following it, or timing the same job, which the server merges into one. */
    ALREADY,
    /** Not arrived at the job yet: ask, and join once they've marked their arrival. */
    NOT_ONSITE,
    /** Timing another job: ask, rather than stop this one. */
    BUSY
}

/** The decisions about invites, kept apart from the phone and the server so they can be tested. */
object InviteRules {

    /** An invite older than this is forgotten: a run planned and never started. */
    const val LIFETIME_MS = 12 * 3_600_000L

    /**
     * The changes that make [sent] (this account's invites on the server, not closed) match
     * [plan]. [linked] is each person's account; [me] is this account; [now] is server time.
     */
    fun changes(plan: InvitePlan, sent: List<Invite>, linked: Map<String, String>, me: String, now: Long): InviteChanges {
        val close = mutableListOf<Invite>()
        val update = mutableListOf<Invite>()
        val (fresh, stale) = sent.partition { now - it.createdAt < LIFETIME_MS }
        close += stale.filter { it.status.open }
        val declined = fresh.filter { it.status == InviteStatus.DECLINED }
        val wanted = plan.personIds.distinct()
            .filter { id -> linked[id].let { !it.isNullOrEmpty() && it != me } }
            .filter { id -> declined.none { it.personId == id } }
        val covered = mutableSetOf<String>()
        for (invite in fresh.filter { it.status.open }) {
            val keep = invite.personId in wanted && invite.personId !in covered &&
                    invite.to == linked[invite.personId] &&
                    // A run that started before isn't this one.
                    !(invite.status == InviteStatus.STARTED && !plan.started)
            if (!keep) {
                close += invite
                continue
            }
            covered += invite.personId
            val behind = invite.jobName != plan.jobName ||
                    (plan.started && (invite.status != InviteStatus.STARTED || invite.sessionId != plan.sessionId))
            if (behind) update += invite
        }
        return InviteChanges(wanted.filter { it !in covered }, update, close, declined)
    }

    /** The same job: the same name, ignoring case and spaces at the ends, as the server compares. */
    fun sameJob(a: String, b: String): Boolean = a.isNotBlank() && a.trim().equals(b.trim(), ignoreCase = true)

    /**
     * What to do with the shared timer [target] this phone was invited to, given whether a run is
     * timing here ([running]), the shared timer it follows ([following]), its job ([runningJob]),
     * and whether this phone's person has marked their arrival at [target]'s job ([onsite]).
     */
    fun arrival(running: Boolean, onsite: Boolean, following: SharedSession?, runningJob: String, target: SharedSession): Arrival = when {
        running && following?.id == target.id -> Arrival.ALREADY
        running && sameJob(runningJob, target.jobName) -> Arrival.ALREADY
        running -> Arrival.BUSY
        onsite -> Arrival.JOIN
        else -> Arrival.NOT_ONSITE
    }
}

/**
 * Invites to the crew's timer, both ways.
 *
 * - **Sending:** someone with an account picked on the crew before the run starts is
 *   invited; unpicking them withdraws it; starting the run tells their phone which shared
 *   timer to join; the run ending closes it. The plan is kept here and brought to the
 *   server whenever it changes, the screen is open, or a sync runs ([reconcile]).
 * - **Receiving:** the Timer screen and each sync look for invites to this phone's person
 *   ([refreshIncoming]). While there's one, the timer service waits for its run ([watch])
 *   and joins it when it starts. "Not me" declines it ([decline]).
 */
object Invites {

    /** An invite to this phone's person, for the screen: who it's from, and if it's been dealt with. */
    data class Incoming(val invite: Invite, val fromName: String?, val handled: Handled?)

    /** What this phone did with a started invite: joined it, asked (not onsite, or busy), or found it over. */
    enum class Handled { JOINED, ASKED, OVER }

    /** What the timer service does for [watch]. Called on the main thread. */
    interface Host {
        /** Still waiting for [invite]'s run to start. */
        fun waitingFor(invite: Incoming)
        /** [invite]'s run has started: join [session]. */
        fun join(session: SharedSession, invite: Incoming)
        /** [invite]'s run started, but this phone's person hasn't arrived, or times another job ([busy]). */
        fun ask(invite: Incoming, busy: Boolean)
        /** Nothing left to wait for. */
        fun done()
    }

    private const val PREFS = "invites"
    private const val TAG = "Invites"
    private const val CHANNEL_ID = "crew_invites"
    private const val POLL_MS = 15_000L
    private const val SETTLE_MS = 1_000L
    const val ACTION_NOT_ME = "dev.wolsey.windowtimer.INVITE_NOT_ME"
    const val EXTRA_INVITE = "invite"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private val lock = Any()
    private var settling: Job? = null

    /** Wakes [watch] early, after a "Not me". */
    private val watchKicks = Channel<Unit>(Channel.CONFLATED)

    private val _incoming = MutableStateFlow<List<Incoming>>(emptyList())
    /** Invites to this phone's person, as last seen. */
    val incoming: StateFlow<List<Incoming>> = _incoming.asStateFlow()

    private val _joinedFrom = MutableStateFlow<String?>(null)
    /** The invite whose run this phone joined, while that run lasts; null otherwise. */
    val joinedFrom: StateFlow<String?> = _joinedFrom.asStateFlow()

    // ---------------------------------------------------------------- sending

    /** The plan for this phone's invites. */
    fun plan(context: Context): InvitePlan = InvitePlan.decode(prefs(context).getString("plan", null))

    /**
     * The crew was picked on the screen, before the run: people newly picked are invited
     * (if they have an account), and anyone no longer on it isn't.
     */
    fun crewChanged(context: Context, before: List<String>, after: List<String>, jobName: String) {
        val plan = plan(context)
        if (plan.started) return
        val people = plan.personIds.filter { it in after } + (after - before.toSet()).filter { it !in plan.personIds }
        setPlan(context, plan.copy(jobName = jobName.trim(), personIds = people))
    }

    /** The job's name changed before the run: the invites follow it. */
    fun jobChanged(context: Context, jobName: String) {
        val plan = plan(context)
        if (plan.started || plan.jobName == jobName.trim()) return
        setPlan(context, plan.copy(jobName = jobName.trim()))
    }

    /**
     * The run started, sharing timer [sessionId]: everyone in [personIds] with an account is
     * told, so their phone joins it.
     */
    fun runStarted(context: Context, sessionId: String, jobName: String, personIds: List<String>) {
        setPlan(context, InvitePlan(jobName.trim(), personIds.distinct(), sessionId))
    }

    /** Someone was added to the run in progress: their phone joins it too. */
    fun addedToRun(context: Context, personId: String) {
        val plan = plan(context)
        if (!plan.started || personId in plan.personIds) return
        setPlan(context, plan.copy(personIds = plan.personIds + personId))
    }

    /** This phone's run is over: its invites are closed, and it no longer counts as joined. */
    fun runEnded(context: Context) {
        if (plan(context).started) setPlan(context, InvitePlan())
        if (_joinedFrom.value != null || prefs(context).contains("joined")) {
            prefs(context).edit { remove("joined") }
            _joinedFrom.value = null
        }
    }

    /**
     * People who said "Not me" to this phone's invites, once each, as (person id, job name):
     * for the screen to take them off the crew.
     */
    fun takeDeclines(context: Context): List<Pair<String, String>> = synchronized(lock) {
        val p = prefs(context)
        val list = decodePairs(p.getString("declines", null))
        if (list.isNotEmpty()) p.edit { remove("declines") }
        list
    }

    /** Joined someone else's run: invites planned here are for a run that won't start. */
    fun forgetPlan(context: Context) {
        val plan = plan(context)
        if (!plan.started && plan.personIds.isNotEmpty()) setPlan(context, InvitePlan())
    }

    private fun setPlan(context: Context, plan: InvitePlan) {
        prefs(context).edit {
            putString("plan", plan.copy(at = System.currentTimeMillis()).encode())
            if (plan.personIds.isNotEmpty()) putBoolean("has_sent", true)
        }
        settling?.cancel()
        val app = context.applicationContext
        settling = scope.launch {
            delay(SETTLE_MS)
            Sync.server(app)?.let { (api, auth) -> runCatchingNetwork { reconcile(app, api, auth) } }
        }
    }

    /** Brings the invites on the server in line with the plan, and notes any declines. */
    suspend fun reconcile(context: Context, api: PocketBase, auth: Auth) = withContext(Dispatchers.IO) { mutex.withLock {
        var plan = plan(context)
        // The run ended while the app was closed.
        if (plan.started && !TimerService.running && ActiveRun.loadService(context) == null) {
            plan = InvitePlan()
            prefs(context).edit { putString("plan", plan.encode()) }
        }
        // A crew picked long ago and never started: its invites are forgotten, not sent again.
        if (!plan.started && plan.personIds.isNotEmpty() && System.currentTimeMillis() - plan.at > InviteRules.LIFETIME_MS) {
            plan = InvitePlan()
            prefs(context).edit { putString("plan", plan.encode()) }
        }
        // Nothing planned, and nothing sent that could still be open: no need to ask.
        if (plan.personIds.isEmpty() && !prefs(context).getBoolean("has_sent", false)) return@withLock
        // The shared timer's id changes if this phone joined the job's timer instead.
        val live = SessionLink.runId()
        if (plan.started && live != null && live != plan.sessionId) plan = plan.copy(sessionId = live)
        val client = InviteClient(api)
        val now = EditClock.now()
        val sent = client.sent(auth.userId, now - 2 * InviteRules.LIFETIME_MS)
        if (sent.isEmpty() && plan.personIds.isEmpty()) {
            prefs(context).edit { putBoolean("has_sent", false) }
            return@withLock
        }
        val linked = AppDatabase.get(context).personDao().everyone()
            .associate { it.id to it.userId.orEmpty() }
        val changes = InviteRules.changes(plan, sent, linked, auth.userId, now)
        val status = if (plan.started) InviteStatus.STARTED else InviteStatus.WAITING
        // Each on its own: one refused (say, a link the server doesn't have yet) doesn't stop the rest.
        fun each(what: String, block: () -> Unit) = try {
            block()
        } catch (e: ApiException) {
            Log.w(TAG, "The server refused $what", e)
        }
        for (id in changes.create) {
            each("an invite") { client.create(linked.getValue(id), id, plan.jobName, status, plan.sessionId) }
        }
        for (invite in changes.update) {
            each("updating an invite") { client.update(invite.id, status, plan.jobName, plan.sessionId.takeIf { plan.started }) }
        }
        for (invite in changes.close + changes.declined) each("closing an invite") { client.update(invite.id, InviteStatus.CLOSED) }
        if (changes.declined.isNotEmpty()) {
            val gone = changes.declined.map { it.personId }.toSet()
            synchronized(lock) {
                val p = prefs(context)
                val list = decodePairs(p.getString("declines", null)) + changes.declined.map { it.personId to it.jobName }
                p.edit {
                    putString("declines", encodePairs(list))
                    // Read again: the screen may have changed it meanwhile.
                    val current = InvitePlan.decode(p.getString("plan", null))
                    putString("plan", current.copy(personIds = current.personIds - gone).encode())
                }
            }
        }
        }
    }

    // ---------------------------------------------------------------- receiving

    /**
     * Reads the invites to this phone's person from the server, for the screen and [watch].
     * Leaves out any declined here, and any too old to matter.
     */
    suspend fun refreshIncoming(context: Context, api: PocketBase, auth: Auth): List<Incoming> = withContext(Dispatchers.IO) {
        val invites = InviteClient(api).toMe(auth.userId, EditClock.now() - InviteRules.LIFETIME_MS)
        val declined = idSet(context, "declined")
        val handled = handledMap(context)
        val names = AppDatabase.get(context).personDao().everyone()
            .filter { !it.userId.isNullOrEmpty() }.associate { it.userId!! to it.name }
        val list = invites.filter { it.id !in declined }
            .map { Incoming(it, names[it.from], handled[it.id]) }
        _incoming.value = list
        list
    }

    /** Invites still to act on: not joined, asked about or over. */
    fun unhandled(list: List<Incoming> = _incoming.value): List<Incoming> = list.filter { it.handled == null }

    /**
     * While the timer service waits: follows the invites to this phone's person, and when one's
     * run starts, joins it (or asks, when timing another job). Ends when there's nothing left
     * to wait for.
     */
    suspend fun watch(context: Context, host: Host) {
        val app = context.applicationContext
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        val kicks = watchKicks
        var server: Pair<PocketBase, Auth>? = null
        var listening: Job? = null
        var realtime: Realtime? = null
        var misses = 0
        try {
            while (currentCoroutineContext().isActive) {
                if (server == null) {
                    server = Sync.server(app)
                    if (server == null) {
                        // Signed out, or no server for a long while: stop waiting.
                        if (++misses > 20) break
                        delay(POLL_MS)
                        continue
                    }
                    misses = 0
                    val (api, _) = server
                    listening?.cancel()
                    realtime?.close()
                    val rt = Realtime(api)
                    realtime = rt
                    listening = scope.launch {
                        try {
                            rt.listen(listOf("${InviteClient.COLLECTION}/*"), onSubscribed = {}, onEvent = { _, _ -> kicks.trySend(Unit) })
                        } catch (_: IOException) {
                        } catch (_: ApiException) {
                        } catch (_: org.json.JSONException) {
                        }
                    }
                }
                val (api, auth) = server
                try {
                    sendDeclines(app, api, auth)
                    val open = unhandled(refreshIncoming(app, api, auth))
                    if (open.isEmpty()) break
                    val started = open.filter { it.invite.status == InviteStatus.STARTED }
                    for (inv in started) {
                        val target = findSession(SessionClient(api), inv.invite)
                        if (target == null) continue   // not uploaded yet: the starter is offline
                        if (target.status.ended) {
                            markHandled(app, inv.invite.id, Handled.OVER)
                            continue
                        }
                        val following = SessionLink.current(app)
                        val runningJob = ActiveRun.loadService(app)?.jobName.orEmpty()
                        val here = onsite(app, target.jobName)
                        when (val arrival = InviteRules.arrival(TimerService.running, here, following, runningJob, target)) {
                            Arrival.JOIN -> {
                                markHandled(app, inv.invite.id, Handled.JOINED)
                                setJoinedFrom(app, inv.invite.id)
                                main.post { host.join(target, inv) }
                            }
                            Arrival.ALREADY -> {
                                markHandled(app, inv.invite.id, Handled.JOINED)
                                if (following?.id == target.id) setJoinedFrom(app, inv.invite.id)
                            }
                            Arrival.NOT_ONSITE, Arrival.BUSY -> {
                                markHandled(app, inv.invite.id, Handled.ASKED)
                                // Left out of the estimate until they join.
                                AppDatabase.get(app).personDao().findOwner()?.id?.let { me ->
                                    try {
                                        SessionClient(api).send(target, SessionAction.JoiningLater(me))
                                    } catch (e: SessionClient.Refused) {
                                        Log.i(TAG, "Couldn't mark as joining later: ${e.message}")
                                    }
                                }
                                main.post { host.ask(inv, arrival == Arrival.BUSY) }
                            }
                        }
                    }
                    refreshHandled(app)
                    val waiting = unhandled().firstOrNull { it.invite.status == InviteStatus.WAITING }
                    if (waiting != null) main.post { host.waitingFor(waiting) }
                    else if (unhandled().isEmpty()) break
                } catch (_: IOException) {
                    server = null
                } catch (_: SignedOutException) {
                    server = null
                } catch (e: ApiException) {
                    Log.w(TAG, "The server refused reading invites", e)
                } catch (e: org.json.JSONException) {
                    Log.w(TAG, "Unexpected answer from the server", e)
                }
                withTimeoutOrNull(POLL_MS) { kicks.receive() }
            }
        } finally {
            listening?.cancel()
            realtime?.close()
            main.post { host.done() }
        }
    }

    /**
     * "Not me": declines invite [id]. If its run has started and this phone joined it, this
     * phone leaves it; if it hadn't joined, this phone's person is taken off its crew.
     */
    fun decline(context: Context, id: String) {
        val app = context.applicationContext
        synchronized(lock) {
            val p = prefs(app)
            p.edit {
                putString("declined", (idSet(app, "declined") + id).joinToString(","))
                putString("to_send", (idSet(app, "to_send") + id).joinToString(","))
            }
        }
        _incoming.value = _incoming.value.filter { it.invite.id != id }
        if (_joinedFrom.value == id && TimerService.running) {
            app.startService(Intent(app, TimerService::class.java).setAction(TimerService.ACTION_LEAVE))
        }
        app.getSystemService(NotificationManager::class.java).cancel(noticeId(id))
        watchKicks.trySend(Unit)
        scope.launch {
            Sync.server(app)?.let { (api, auth) -> runCatchingNetwork { sendDeclines(app, api, auth) } }
        }
    }

    /** Sends the "Not me"s that haven't reached the server yet. */
    suspend fun sendDeclines(context: Context, api: PocketBase, auth: Auth): Unit = withContext(Dispatchers.IO) {
        val ids = idSet(context, "to_send")
        if (ids.isEmpty()) return@withContext
        val client = InviteClient(api)
        for (id in ids) {
            try {
                val invite = client.get(id)
                if (invite != null && invite.status.open) {
                    client.update(id, InviteStatus.DECLINED)
                    if (invite.status == InviteStatus.STARTED) leaveIfOnCrew(context, SessionClient(api), invite)
                }
            } catch (e: ApiException) {
                Log.i(TAG, "Couldn't decline invite $id: ${e.message}")
            }
            synchronized(lock) {
                prefs(context).edit { putString("to_send", (idSet(context, "to_send") - id).joinToString(",")) }
            }
        }
    }

    /**
     * Whether this phone's person has marked their arrival at [jobName]: an open visit to it
     * with them on it. Members with the app mark their own arrival.
     */
    suspend fun onsite(context: Context, jobName: String): Boolean = withContext(Dispatchers.IO) {
        if (jobName.isBlank()) return@withContext false
        val me = AppDatabase.get(context).personDao().findOwner()?.id ?: return@withContext false
        val visit = dev.wolsey.windowtimer.data.store.VisitStore.openVisit(context, jobName).first()
        visit != null && me in visit.personIds
    }

    /** This phone joined [id]'s run from the screen (Join, after being asked). */
    fun markJoined(context: Context, id: String) {
        markHandled(context, id, Handled.JOINED)
        setJoinedFrom(context, id)
        refreshHandled(context)
    }

    /** The running timer for a started invite, to join from the screen; null if there's none. */
    suspend fun sessionFor(context: Context, invite: Invite): SharedSession? = withContext(Dispatchers.IO) {
        val (api, _) = Sync.server(context) ?: return@withContext null
        try {
            findSession(SessionClient(api), invite)?.takeIf { !it.status.ended }
        } catch (_: IOException) {
            null
        } catch (_: ApiException) {
            null
        }
    }

    /** Takes this phone's person off a started run's crew, unless this phone is following it. */
    private suspend fun leaveIfOnCrew(context: Context, client: SessionClient, invite: Invite) {
        val session = findSession(client, invite) ?: return
        if (session.status.ended || SessionLink.current(context)?.id == session.id) return
        val me = AppDatabase.get(context).personDao().findOwner()?.id ?: return
        if (me in session.inputs.crewIds) client.send(session, SessionAction.Leave(me))
    }

    /** The shared timer a started invite is for: by its id, or else the job's running timer. */
    private fun findSession(client: SessionClient, invite: Invite): SharedSession? {
        invite.sessionId.takeIf { it.isNotEmpty() }?.let { id -> client.get(id)?.let { return it } }
        if (invite.jobName.isBlank()) return null
        return client.active().firstOrNull { InviteRules.sameJob(it.jobName, invite.jobName) }
    }

    /**
     * After each sync: brings this phone's invites up to date, sends any "Not me", and for a
     * new invite here, starts waiting for its run, or (when Android won't let the app start
     * that from the background) shows a notification to tap.
     */
    suspend fun afterSync(context: Context, api: PocketBase, auth: Auth) {
        runCatchingNetwork { reconcile(context, api, auth) }
        runCatchingNetwork { sendDeclines(context, api, auth) }
        runCatchingNetwork {
            val open = unhandled(refreshIncoming(context, api, auth))
            if (open.isEmpty() || TimerService.waiting) return@runCatchingNetwork
            if (!startWaiting(context)) open.forEach { notice(context, it) }
        }
    }

    /** While the Timer screen is open: the same as [afterSync], without the notifications. */
    suspend fun poll(context: Context) {
        val (api, auth) = Sync.server(context) ?: return
        runCatchingNetwork { reconcile(context, api, auth) }
        runCatchingNetwork {
            sendDeclines(context, api, auth)
            refreshIncoming(context, api, auth)
        }
    }

    /** Asks the timer service to wait for invited runs. False if Android won't allow it now. */
    fun startWaiting(context: Context): Boolean = try {
        ContextCompat.startForegroundService(context, Intent(context, TimerService::class.java).setAction(TimerService.ACTION_WAIT))
        true
    } catch (e: IllegalStateException) {
        // ForegroundServiceStartNotAllowedException: in the background, on Android 12 and later.
        Log.i(TAG, "Can't wait for the crew's run from the background", e)
        false
    }

    // ---------------------------------------------------------------- notifications

    /** What an invite says: "Sam added you to Smith Home" and how it stands. */
    fun title(invite: Incoming): String {
        val who = invite.fromName ?: "Someone"
        val job = invite.invite.jobName.ifBlank { "a run" }
        return if (invite.invite.status == InviteStatus.STARTED) "$who started $job with you on the crew"
        else "$who added you to $job"
    }

    /** A notification for an invite found while the app was in the background, once per invite. */
    private fun notice(context: Context, invite: Incoming) {
        val id = invite.invite.id
        if (id in idSet(context, "notified")) return
        synchronized(lock) {
            prefs(context).edit { putString("notified", (idSet(context, "notified") + id).joinToString(",")) }
        }
        val nm = context.getSystemService(NotificationManager::class.java)
        createChannel(context)
        val n = Notification.Builder(context, CHANNEL_ID)
            .setContentTitle(title(invite))
            .setContentText(
                if (invite.invite.status == InviteStatus.STARTED) "Tap to join it."
                else "Not started yet. Tap, and this phone joins when it starts."
            )
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentIntent(openApp(context))
            .setAutoCancel(true)
            .addAction(Notification.Action.Builder(null, "Not me", notMeIntent(context, id)).build())
            .build()
        nm.notify(noticeId(id), n)
    }

    /** The channel for invites: they're worth a sound, unlike the timer's own notification. */
    fun createChannel(context: Context) {
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Crew invites", NotificationManager.IMPORTANCE_DEFAULT)
        )
    }

    /** The channel id for [createChannel]. */
    const val CHANNEL = CHANNEL_ID

    /** Opens the app on the Timer screen. */
    fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(
        context, 0,
        Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_IMMUTABLE
    )

    /** "Not me" for invite [id], from a notification. */
    fun notMeIntent(context: Context, id: String): PendingIntent = PendingIntent.getBroadcast(
        context, noticeId(id),
        Intent(context, NotMeReceiver::class.java).setAction(ACTION_NOT_ME).putExtra(EXTRA_INVITE, id),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    /** The notification id for invite [id]'s notice. */
    fun noticeId(id: String): Int = 1000 + (id.hashCode() and 0xffff)

    // ---------------------------------------------------------------- state

    private fun setJoinedFrom(context: Context, id: String) {
        prefs(context).edit { putString("joined", id) }
        _joinedFrom.value = id
    }

    /** Reads what was kept, after Android restarted the app. */
    fun load(context: Context) {
        _joinedFrom.value = prefs(context).getString("joined", null)
    }

    private fun markHandled(context: Context, id: String, how: Handled) = synchronized(lock) {
        val map = handledMap(context) + (id to how)
        prefs(context).edit {
            putString("handled", JSONObject().apply { map.forEach { (k, v) -> put(k, v.name) } }.toString())
        }
    }

    private fun refreshHandled(context: Context) {
        val handled = handledMap(context)
        _incoming.value = _incoming.value.map { it.copy(handled = handled[it.invite.id]) }
    }

    private fun handledMap(context: Context): Map<String, Handled> = try {
        val o = JSONObject(prefs(context).getString("handled", null) ?: "{}")
        o.keys().asSequence().associateWith { Handled.valueOf(o.getString(it)) }
    } catch (_: Exception) {
        emptyMap()
    }

    private fun idSet(context: Context, key: String): Set<String> =
        prefs(context).getString(key, "").orEmpty().split(',').filter { it.isNotBlank() }.toSet()

    private fun encodePairs(list: List<Pair<String, String>>): String =
        JSONArray().apply { list.forEach { put(JSONArray().put(it.first).put(it.second)) } }.toString()

    private fun decodePairs(text: String?): List<Pair<String, String>> = try {
        val a = JSONArray(text ?: "[]")
        (0 until a.length()).map { a.getJSONArray(it).let { p -> p.getString(0) to p.getString(1) } }
    } catch (_: org.json.JSONException) {
        emptyList()
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private suspend fun runCatchingNetwork(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: IOException) {
            Log.i(TAG, "Couldn't reach the server for invites", e)
        } catch (_: SignedOutException) {
        } catch (e: ApiException) {
            Log.w(TAG, "The server refused a change to invites", e)
        } catch (e: org.json.JSONException) {
            Log.w(TAG, "Unexpected answer from the server", e)
        }
    }
}

/** "Not me" tapped on an invite's notification. */
class NotMeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(Invites.EXTRA_INVITE) ?: return
        Invites.decline(context, id)
    }
}
