package dev.wolsey.windowtimer.data.sync

import android.content.Context
import androidx.core.content.edit
import androidx.room.InvalidationTracker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.wolsey.windowtimer.data.db.AppDatabase
import dev.wolsey.windowtimer.data.db.IdRewrite
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Starting syncs, and signing in and out. A sync runs in WorkManager when the network is
 * there: a few seconds after a change on this phone, when the app opens, and every 15
 * minutes as a backstop. Only one runs at a time.
 */
object Sync {

    private const val WORK = "sync"
    private const val PERIODIC = "sync-periodic"
    private const val SETTLE_MS = 3_000L

    private val mutex = Mutex()

    /** How a sync ended. */
    enum class Outcome { DONE, NOT_SIGNED_IN, SIGNED_OUT, OFFLINE, FAILED }

    // ---------------------------------------------------------------- starting syncs

    /** Syncs as soon as the network allows. */
    fun requestNow(context: Context) {
        val request = OneTimeWorkRequestBuilder<SyncWorker>().setConstraints(online()).build()
        // After one that's already waiting or running, so a change made during a sync isn't missed.
        WorkManager.getInstance(context).enqueueUniqueWork(WORK, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
    }

    private fun schedulePeriodic(context: Context) {
        val request = PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES).setConstraints(online()).build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    private fun online() = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    /** When the app opens: sync now if signed in. */
    fun onAppOpen(context: Context, scope: CoroutineScope) {
        scope.launch {
            if (SyncAccount.currentAuth(context) != null && !SyncAccount.status.value.needsSignIn) {
                schedulePeriodic(context)
                requestNow(context)
            }
        }
    }

    private var settling: Job? = null

    /**
     * Watches the shared tables. After a change settles, syncs if anything is waiting to be
     * sent. Rows saved by a pull aren't waiting, so a pull doesn't start another sync.
     */
    fun watchChanges(context: Context, scope: CoroutineScope) {
        val app = context.applicationContext
        val db = AppDatabase.get(app)
        val tables = arrayOf("people", "window_types", "jobs", "job_notes", "visits", "runs", "crews")
        db.invalidationTracker.addObserver(object : InvalidationTracker.Observer(tables) {
            override fun onInvalidated(tables: Set<String>) {
                settling?.cancel()
                settling = scope.launch {
                    delay(SETTLE_MS)
                    if (SyncAccount.currentAuth(app) == null || SyncAccount.status.value.needsSignIn) return@launch
                    if (db.syncDao().dirtyCount() > 0) requestNow(app)
                }
            }
        })
    }

    // ---------------------------------------------------------------- one sync

    /**
     * Runs one sync now, waiting for any sync already running to finish first, and says how it
     * went. WorkManager calls this; so do tests.
     */
    suspend fun runOnce(context: Context): Outcome = mutex.withLock {
        withContext(Dispatchers.IO) { syncLocked(context.applicationContext) }
    }

    private suspend fun syncLocked(context: Context): Outcome {
        val auth = SyncAccount.currentAuth(context) ?: return Outcome.NOT_SIGNED_IN
        if (SyncAccount.status.value.needsSignIn) return Outcome.SIGNED_OUT
        SyncAccount.syncStarted()
        val api = reach(context, auth.token) ?: run {
            SyncAccount.syncFinished(context, "Can't reach the server.")
            return Outcome.OFFLINE
        }
        return try {
            val fresh = api.check(auth)
            SyncAccount.saveAuth(context, fresh)
            val engine = SyncEngine(AppDatabase.get(context), api, fresh.userId) { people, types ->
                rewriteSettings(context, people, types)
            }
            engine.run()
            // A shared timer this phone finished or cancelled while it couldn't reach the server.
            dev.wolsey.windowtimer.timer.SessionLink.sendPendingEnd(context, SessionClient(api))
            // Invites to and from this phone's crew, and "Not me"s not yet sent.
            dev.wolsey.windowtimer.timer.Invites.afterSync(context, api, fresh)
            SyncAccount.syncFinished(context, null, engine.refused)
            Outcome.DONE
        } catch (_: SignedOutException) {
            SyncAccount.setNeedsSignIn(context, true)
            Outcome.SIGNED_OUT
        } catch (_: IOException) {
            SyncAccount.syncFinished(context, "Lost the connection to the server.")
            Outcome.OFFLINE
        } catch (e: ApiException) {
            SyncAccount.syncFinished(context, "The server refused: ${e.message}")
            Outcome.FAILED
        } catch (e: org.json.JSONException) {
            SyncAccount.syncFinished(context, "Unexpected answer from the server: ${e.message}")
            Outcome.FAILED
        }
    }

    /**
     * The server and the account signed in, for the shared timer; null when signed out, or
     * when no address answers. Confirms the token works (see [PocketBase.check]).
     */
    suspend fun server(context: Context): Pair<PocketBase, Auth>? = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val auth = SyncAccount.currentAuth(app) ?: return@withContext null
        if (SyncAccount.status.value.needsSignIn) return@withContext null
        val api = reach(app, auth.token) ?: return@withContext null
        try {
            val fresh = api.check(auth)
            if (fresh != auth) SyncAccount.saveAuth(app, fresh)
            api to fresh
        } catch (_: SignedOutException) {
            SyncAccount.setNeedsSignIn(app, true)
            null
        } catch (_: IOException) {
            null
        } catch (_: ApiException) {
            null
        }
    }

    /**
     * The first server that answers, trying the one that last worked first. Also measures
     * the phone's clock against it, so edits are stamped in server time.
     */
    private fun reach(context: Context, token: String): PocketBase? {
        for (address in SyncAccount.addressesToTry(context)) {
            if (SyncAccount.problemWith(address) != null) continue
            val api = PocketBase(address, token)
            try {
                val sentAt = System.currentTimeMillis()
                val now = api.serverTime()
                val receivedAt = System.currentTimeMillis()
                SyncAccount.setClockOffset(context, SyncRules.clockOffset(sentAt, receivedAt, now))
                SyncAccount.rememberWorking(context, address)
                return api
            } catch (_: IOException) {
                continue
            } catch (_: ApiException) {
                continue   // something answered, but not this server's API
            } catch (_: org.json.JSONException) {
                continue
            }
        }
        return null
    }

    /** Settings that hold ids follow records merged into others (see SyncEngine.merge). */
    private fun rewriteSettings(context: Context, people: Map<String, String>, types: Map<String, String>) {
        dev.wolsey.windowtimer.timer.SessionLink.followMerges(context, people, types)
        context.getSharedPreferences("crew", Context.MODE_PRIVATE).let { prefs ->
            prefs.getString("last", null)?.let { last ->
                prefs.edit(commit = true) { putString("last", IdRewrite.idList(last, people).split(',').distinct().joinToString(",")) }
            }
        }
        context.getSharedPreferences("active_run", Context.MODE_PRIVATE).let { prefs ->
            val service = prefs.getString("service", null)
            val inputs = prefs.getString("inputs", null)
            prefs.edit(commit = true) {
                service?.let { putString("service", IdRewrite.serviceSnapshot(it, types)) }
                inputs?.let { putString("inputs", IdRewrite.runInputs(it, people, types)) }
            }
        }
    }

    // ---------------------------------------------------------------- signing in and out

    /**
     * Signs in, trying each address in turn, and starts syncing. Returns what went wrong, or
     * null when signed in.
     */
    suspend fun signIn(context: Context, addresses: List<String>, email: String, password: String): String? {
        val app = context.applicationContext
        val list = addresses.map { it.trim().trimEnd('/') }.filter { it.isNotEmpty() }.distinct()
        if (list.isEmpty()) return "Enter the server's address."
        list.firstNotNullOfOrNull { SyncAccount.problemWith(it) }?.let { return it }
        if (email.isBlank() || password.isEmpty()) return "Enter your email and password."
        SyncAccount.saveAddresses(app, list)
        var problem: String? = null
        for (address in list) {
            try {
                val auth = withContext(Dispatchers.IO) { PocketBase(address).signIn(email.trim(), password) }
                SyncAccount.saveAuth(app, auth)
                SyncAccount.rememberWorking(app, address)
                SyncAccount.setNeedsSignIn(app, false)
                // Pull everything again: this may be a different server or account than before.
                AppDatabase.get(app).syncDao().clearCursors()
                schedulePeriodic(app)
                requestNow(app)
                return null
            } catch (_: IOException) {
                problem = "Can't reach $address."
            } catch (_: SignedOutException) {
                return "Wrong email or password."
            } catch (e: ApiException) {
                return if (e.status == 400) "Wrong email or password." else "The server refused: ${e.message}"
            } catch (_: org.json.JSONException) {
                problem = "$address isn't the timer's server."
            }
        }
        return problem
    }

    /** Stops syncing and forgets the sign-in. This phone's data stays. */
    suspend fun signOut(context: Context) {
        val app = context.applicationContext
        WorkManager.getInstance(app).cancelUniqueWork(WORK)
        WorkManager.getInstance(app).cancelUniqueWork(PERIODIC)
        mutex.withLock {
            SyncAccount.saveAuth(app, null)
            SyncAccount.setNeedsSignIn(app, false)
            AppDatabase.get(app).syncDao().clearCursors()
        }
    }
}

/** Runs one sync for WorkManager. Tries again later when the server can't be reached. */
class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = when (Sync.runOnce(applicationContext)) {
        Sync.Outcome.OFFLINE -> if (runAttemptCount < 5) Result.retry() else Result.success()
        else -> Result.success()
    }
}
