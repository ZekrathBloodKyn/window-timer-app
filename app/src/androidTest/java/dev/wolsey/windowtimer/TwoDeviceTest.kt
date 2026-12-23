package dev.wolsey.windowtimer

import android.app.NotificationManager
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.wolsey.windowtimer.data.db.AppDatabase
import dev.wolsey.windowtimer.data.db.Job
import dev.wolsey.windowtimer.data.db.Person
import dev.wolsey.windowtimer.data.db.Run
import dev.wolsey.windowtimer.data.store.JobStore
import dev.wolsey.windowtimer.data.store.PersonStore
import dev.wolsey.windowtimer.data.sync.EditClock
import dev.wolsey.windowtimer.data.sync.SessionClient
import dev.wolsey.windowtimer.data.sync.Sync
import dev.wolsey.windowtimer.data.sync.SyncAccount
import dev.wolsey.windowtimer.timer.SessionAction
import dev.wolsey.windowtimer.timer.SessionClock
import dev.wolsey.windowtimer.timer.SessionLink
import dev.wolsey.windowtimer.timer.SessionStatus
import dev.wolsey.windowtimer.timer.SharedSession
import dev.wolsey.windowtimer.timer.TimerService
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The crew's shared timer between two real devices: an admin's (the emulator) and a
 * member's (a phone), each running the app's own timer service and sync, through one
 * throwaway server. Each device runs its own side at the same time; they keep in step by
 * waiting for what the other does to show up, as a crew's phones would.
 *
 * Run by server/tests/two-device.sh, which passes the role, the server and a tag that keeps
 * this run's names apart. Skipped any other way. It uses the app's own data, so the script
 * installs the app fresh and removes it afterwards.
 */
@RunWith(AndroidJUnit4::class)
class TwoDeviceTest {

    private val args = InstrumentationRegistry.getArguments()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val role: String? = args.getString("role")
    private val server: String? = args.getString("server")
    private val tag: String = args.getString("tag").orEmpty()

    private val checkJob get() = "Check $tag"
    private val discardJob get() = "Discard $tag"
    private val offlineJob get() = "Offline $tag"
    private val bothJob get() = "Both $tag"
    private val quietJob get() = "Quiet $tag"
    /** How long step 10 leaves the timer untouched; 0 skips it. Longer than a front end
     *  keeps a quiet connection open (Cloudflare: about 125 s), to check it recovers. */
    private val quietSeconds: Long = args.getString("quietSeconds")?.toLongOrNull() ?: 0L

    // ---------------------------------------------------------------- the admin's phone

    @Test
    fun adminSide() = side("admin") {
        val me = signIn("Admin $tag")

        step("1. Start a timer the crew can join") {
            val id = startShared(checkJob, me)
            // The member's phone may still be starting up.
            awaitCrew(2, "the member joining", LONG_MS)
            id
        }.let { id ->
            step("2. The member's pause reaches this phone") {
                await("this phone to pause") { TimerService.paused }
                assertEquals(SessionStatus.PAUSED, current().status)
            }
            step("3. Resume here") {
                service(TimerService.ACTION_RESUME)
                await("the server to have the resume") { serverCopy(id)?.status == SessionStatus.RUNNING }
            }
            step("4. Change the estimate here") {
                service(TimerService.ACTION_RETIME) {
                    putExtra(TimerService.EXTRA_TOTAL_MS, RETIMED_MS)
                    putExtra(TimerService.EXTRA_INTERIOR_MS, RETIMED_MS / 3)
                }
                await("the server to have the new estimate") { serverCopy(id)?.totalMs == RETIMED_MS }
            }
            step("5. The member finishes: this phone stops and gets the one run") {
                await("the timer to stop here", LONG_MS) { !TimerService.running }
                val run = awaitRun(id)
                assertEquals(MEMBER_ACTUAL_MS, run.actualMs)
                assertEquals(RETIMED_MS, run.plannedMs)
                assertEquals(1, runsFor(checkJob).size)
            }
        }

        step("6. A member's discard only leaves; the starter's cancels") {
            val id = startShared(discardJob, me)
            awaitCrew(2, "the member joining")
            seenYou()
            awaitCrew(1, "the member leaving")
            assertTrue("The timer kept going after the member left", TimerService.running)
            assertEquals(SessionStatus.RUNNING, serverCopy(id)?.status)
            service(TimerService.ACTION_CANCEL)
            await("the server to have the cancel") { serverCopy(id)?.status == SessionStatus.CANCELLED }
            assertTrue(runsFor(discardJob).isEmpty())
        }

        step("7. The member starts the same job offline, joins, then keeps separate") {
            val id = startShared(offlineJob, me)
            awaitCrew(2, "the member joining automatically", LONG_MS)
            seenYou()
            awaitCrew(1, "the member keeping separate", LONG_MS)
            finish(ADMIN_ACTUAL_MS)
            assertEquals(id, awaitRun(id).id)
            awaitRuns(offlineJob, 2)
        }

        step("8. Someone new and a new job reach the member by sync") {
            assertTrue(PersonStore.save(context, Person("Pat $tag", 20, 18)))
            JobStore.save(context, Job("Job $tag", 12, 8, System.currentTimeMillis()))
            syncUntil("Pat and the new job to be sent") { AppDatabase.get(context).syncDao().dirtyCount() == 0 }
        }

        step("9. The locked member pauses and resumes; then both finish at once") {
            val id = startShared(bothJob, me)
            awaitCrew(2, "the member joining", LONG_MS)
            seenYou()
            await("the member's pause", LONG_MS) { TimerService.paused }
            seenYou(PAUSE_SEEN_MS)
            await("the member's resume") { !TimerService.paused && current().pausedTotalMs > 0 }
            // The moment to finish, on the shared clock, sent to the member as the address.
            val at = EditClock.now() + 8_000
            val now = current().inputs
            SessionLink.act(context, SessionAction.Inputs(now.copy(address = "$FINISH_AT$at"), now))
            await("the member to have the moment") { serverCopy(id)?.inputs?.address == "$FINISH_AT$at" }
            finishAt(at, ADMIN_BOTH_MS)
            assertOneRunLikeTheServers(id)
        }

        if (quietSeconds > 0) step("10. After $quietSeconds s untouched, a pause still reaches the member") {
            val id = startShared(quietJob, me)
            awaitCrew(2, "the member joining", LONG_MS)
            seenYou()
            delay(quietSeconds * 1000)
            service(TimerService.ACTION_PAUSE)
            await("the server to have the pause") { serverCopy(id)?.status == SessionStatus.PAUSED }
            // The member resumes once the pause reaches it.
            await("the member to see the pause and resume", LONG_MS) { !TimerService.paused }
            service(TimerService.ACTION_CANCEL)
            await("the server to have the cancel") { serverCopy(id)?.status == SessionStatus.CANCELLED }
        }
    }

    // ---------------------------------------------------------------- the member's phone

    @Test
    fun memberSide() = side("member") {
        val me = signIn("Member $tag")

        step("1. Join the admin's timer") {
            val offer = awaitOffer(checkJob)
            join(offer, me)
            val cur = current()
            val drift = abs(TimerService.elapsedMs() - SessionClock.elapsedMs(cur, EditClock.now()))
            assertTrue("This phone's clock is ${drift} ms off the shared timer", drift < 2_000)
            offer.id
        }.let { id ->
            step("2. Pause here") {
                service(TimerService.ACTION_PAUSE)
            }
            step("3. The admin's resume reaches this phone") {
                // The admin resumes as soon as the pause reaches it, which can be before this
                // phone looks: the time paused on the shared timer shows both happened.
                await("this phone to pause and resume") {
                    !TimerService.paused && current().status == SessionStatus.RUNNING && current().pausedTotalMs > 0
                }
                assertEquals(SessionStatus.RUNNING, serverCopy(id)?.status)
            }
            step("4. The admin's new estimate reaches this phone") {
                await("the new estimate here") { TimerService.totalMs == RETIMED_MS }
            }
            step("5. Finish here: one run for both phones") {
                finish(MEMBER_ACTUAL_MS)
                assertEquals(SessionStatus.FINISHED, serverCopy(id)?.status)
                val run = awaitRun(id)
                assertEquals(RETIMED_MS, run.plannedMs)
                assertEquals(1, runsFor(checkJob).size)
            }
        }

        step("6. Discard here: this phone only leaves") {
            val offer = awaitOffer(discardJob)
            join(offer, me)
            awaitSeen()
            service(TimerService.ACTION_CANCEL)
            await("the timer to stop here") { !TimerService.running }
            await("the admin to cancel it", LONG_MS) { serverCopy(offer.id)?.status == SessionStatus.CANCELLED }
            assertTrue(runsFor(discardJob).isEmpty())
        }

        step("7. Start the same job offline, join automatically, keep separate") {
            val offer = awaitOffer(offlineJob)
            // Offline: an address with nothing behind it, as when the server can't be reached.
            SyncAccount.saveAddresses(context, listOf(UNREACHABLE))
            start(offlineJob)
            await("the timer to wait for the server") { SessionLink.sharing.value.mode == SessionLink.Mode.WAITING }
            service(TimerService.ACTION_PAUSE)
            delay(2_000)
            service(TimerService.ACTION_RESUME)
            SyncAccount.saveAddresses(context, listOf(server!!))
            await("this phone to join the admin's timer", LONG_MS) {
                SessionLink.sharing.value.let { it.autoJoined && it.session?.id == offer.id }
            }
            assertTrue("Not on the crew", me.id in current().inputs.crewIds)
            awaitSeen()
            service(TimerService.ACTION_SEPARATE)
            await("this phone's timer to be its own") { SessionLink.sharing.value.mode == SessionLink.Mode.OFF }
            assertTrue("Keeping separate stopped the timer", TimerService.running)
            finish(MEMBER_OFFLINE_MS)
            val runs = awaitRuns(offlineJob, 2)
            assertNotNull("The admin's run", runs.find { it.id == offer.id })
            assertEquals(MEMBER_OFFLINE_MS, runs.single { it.id != offer.id }.actualMs)
        }

        step("8. Someone new and a new job arrive by sync") {
            syncUntil("Pat and the new job to arrive", LONG_MS) {
                PersonStore.all(context).any { it.name == "Pat $tag" } &&
                        JobStore.jobs(context).first().any { it.name == "Job $tag" }
            }
        }

        step("9. Pause and resume from the notification, locked; then both finish at once") {
            val offer = awaitOffer(bothJob)
            join(offer, me)
            awaitSeen()
            shell("input keyevent KEYCODE_SLEEP")
            try {
                notificationAction("Pause").send()
                await("the server to have the pause") { serverCopy(offer.id)?.status == SessionStatus.PAUSED }
                await("the notification to offer Resume") { notificationActionOrNull("Resume") != null }
                await("the admin to see the pause") { TimerService.totalMs == PAUSE_SEEN_MS }
                notificationAction("Resume").send()
                await("the server to have the resume") { serverCopy(offer.id)?.status == SessionStatus.RUNNING }
            } finally {
                shell("input keyevent KEYCODE_WAKEUP")
                shell("wm dismiss-keyguard")
            }
            var at = 0L
            await("the admin's moment to finish") {
                at = current().inputs.address.removePrefix(FINISH_AT).toLongOrNull() ?: 0L
                at > 0
            }
            finishAt(at, MEMBER_BOTH_MS)
            assertOneRunLikeTheServers(offer.id)
        }

        if (quietSeconds > 0) step("10. Untouched for $quietSeconds s, then the admin's pause arrives") {
            val offer = awaitOffer(quietJob)
            join(offer, me)
            awaitSeen()
            await("the admin's pause", quietSeconds * 1000 + LONG_MS) { TimerService.paused }
            val lateMs = EditClock.now() - current().pausedAtServer
            log("The pause arrived ${lateMs} ms after it was made")
            assertTrue("The pause took $lateMs ms to arrive", lateMs < 15_000)
            service(TimerService.ACTION_RESUME)
            await("the admin to cancel it", LONG_MS) { !TimerService.running }
        }
    }

    // ---------------------------------------------------------------- steps

    /** Runs [body] as [who]'s side, with the app open, as the crew would have it. */
    private fun side(who: String, body: suspend () -> Unit) {
        assumeTrue("Run by server/tests/two-device.sh", role == who && server != null && tag.isNotEmpty())
        val screen = ActivityScenario.launch(MainActivity::class.java)
        try {
            runBlocking { body() }
            log("All steps passed")
        } finally {
            if (TimerService.running) service(TimerService.ACTION_CANCEL)
            screen.close()
        }
    }

    private suspend fun <T> step(name: String, body: suspend () -> T): T {
        log("$name …")
        val started = System.currentTimeMillis()
        val result = try {
            body()
        } catch (e: Throwable) {
            log("$name FAILED: ${e.message}")
            throw AssertionError("$role, $name: ${e.message}", e)
        }
        log("$name ok (${(System.currentTimeMillis() - started) / 1000.0} s)")
        return result
    }

    private fun log(message: String) {
        Log.i(TAG, "[$role] $message")
        InstrumentationRegistry.getInstrumentation().sendStatus(0, android.os.Bundle().apply {
            putString("stream", "[$role] $message\n")
        })
    }

    /** Signs in with this side's account and names this phone's own person [name]. */
    private suspend fun signIn(name: String): Person {
        assertNull(Sync.signIn(context, listOf(server!!), args.getString("${role}Email")!!, args.getString("password")!!))
        PersonStore.ensureOwner(context)
        val owner = AppDatabase.get(context).personDao().findOwner()!!.copy(name = name)
        assertTrue(PersonStore.save(context, owner))
        syncUntil("the first sync") { true }
        return AppDatabase.get(context).personDao().findOwner()!!
    }

    /**
     * Tells the member this phone has seen them on the crew, with a new estimate, so they
     * don't leave before then: they'd be on it too briefly to be sure of seeing.
     */
    private suspend fun seenYou(signal: Long = SEEN_MS) {
        service(TimerService.ACTION_RETIME) {
            putExtra(TimerService.EXTRA_TOTAL_MS, signal)
            putExtra(TimerService.EXTRA_INTERIOR_MS, signal / 3)
        }
        val id = current().id
        await("the server to have the new estimate") { serverCopy(id)?.totalMs == signal }
    }

    /** Finishes with [actualMs] when the shared clock reaches [at], as the other phone does too. */
    private suspend fun finishAt(at: Long, actualMs: Long) {
        val wait = at - EditClock.now()
        assertTrue("Only ${wait} ms left to the moment to finish", wait > 0)
        delay(wait)
        finish(actualMs)
    }

    /**
     * Both phones finished timer [id] at once: it's finished, there's one run for it, and
     * once synced this phone's copy is the server's, whichever phone's that was.
     */
    private suspend fun assertOneRunLikeTheServers(id: String) {
        await("the server to have the finish") { serverCopy(id)?.status == SessionStatus.FINISHED }
        var serverActual = 0L
        syncUntil("this phone's run to match the server's", LONG_MS) {
            serverActual = Sync.server(context)?.let { (api, _) -> api.get("runs", id) }?.optLong("actualMs") ?: 0L
            serverActual > 0 && AppDatabase.get(context).runDao().getById(id)?.toRun()?.actualMs == serverActual
        }
        assertTrue("A run from neither phone", serverActual == ADMIN_BOTH_MS || serverActual == MEMBER_BOTH_MS)
        assertEquals(1, runsFor(bothJob).size)
    }

    private fun notificationActionOrNull(label: String) =
        context.getSystemService(NotificationManager::class.java).activeNotifications
            .flatMap { it.notification.actions?.toList().orEmpty() }
            .firstOrNull { it.title == label }?.actionIntent

    private fun notificationAction(label: String) =
        notificationActionOrNull(label) ?: throw AssertionError("The notification has no $label")

    private fun shell(command: String) {
        // Read to the end, which is when the command has finished.
        val out = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command)
        android.os.ParcelFileDescriptor.AutoCloseInputStream(out).use { it.readBytes() }
    }

    /** Waits for the admin's [seenYou]. */
    private suspend fun awaitSeen() = await("the admin to see this phone on the crew", LONG_MS) { TimerService.totalMs == SEEN_MS }

    /** Starts a timer for [job], puts this phone's person on its crew, and waits for it to be on the server. */
    private suspend fun startShared(job: String, me: Person): String {
        start(job)
        await("the timer to reach the server") {
            SessionLink.sharing.value.let { it.mode == SessionLink.Mode.SHARED && it.session?.uploaded == true }
        }
        // As the Timer screen does with the crew picked on it.
        SessionLink.shareStartInputs(context, current().inputs.copy(crewIds = listOf(me.id)))
        val id = current().id
        await("the crew to reach the server") { serverCopy(id)?.inputs?.crewIds == listOf(me.id) }
        return id
    }

    private fun start(job: String) = service(TimerService.ACTION_START, foreground = true) {
        putExtra(TimerService.EXTRA_TOTAL_MS, ESTIMATE_MS)
        putExtra(TimerService.EXTRA_INTERIOR_MS, ESTIMATE_MS / 3)
        putExtra(TimerService.EXTRA_JOB_NAME, job)
        putExtra(TimerService.EXTRA_INTERIOR, 10)
        putExtra(TimerService.EXTRA_EXTERIOR, 14)
    }

    /** A timer for [job] offered to join, once its starter has put themselves on its crew. */
    private suspend fun awaitOffer(job: String): SharedSession {
        var offer: SharedSession? = null
        await("a timer for $job to join", LONG_MS) {
            offer = SessionLink.activeSessions(context).find { it.jobName == job && it.inputs.crewIds.isNotEmpty() }
            offer != null
        }
        return offer!!
    }

    /** Joins [offer] as the Timer screen's Join button does. */
    private suspend fun join(offer: SharedSession, me: Person) {
        service(TimerService.ACTION_JOIN, foreground = true) { putExtra(TimerService.EXTRA_SESSION, offer.encode()) }
        await("this phone to be on the crew") {
            TimerService.running && SessionLink.sharing.value.mode == SessionLink.Mode.SHARED &&
                    me.id in (serverCopy(offer.id)?.inputs?.crewIds ?: emptyList())
        }
    }

    private suspend fun finish(actualMs: Long) {
        service(TimerService.ACTION_FINISH) {
            putExtra(TimerService.EXTRA_ACTUAL_MS, actualMs)
            putExtra(TimerService.EXTRA_DONE_INTERIOR, 10)
            putExtra(TimerService.EXTRA_DONE_EXTERIOR, 14)
        }
        await("the run to be saved") { !TimerService.running }
    }

    private suspend fun awaitCrew(size: Int, what: String, timeoutMs: Long = WAIT_MS) =
        await(what, timeoutMs) { current().inputs.crewIds.size == size }

    /** The run saved as [id] on this phone, syncing until it's here. */
    private suspend fun awaitRun(id: String): Run {
        var run: Run? = null
        syncUntil("run $id on this phone") {
            run = AppDatabase.get(context).runDao().getById(id)?.toRun()
            run != null
        }
        return run!!
    }

    private suspend fun awaitRuns(job: String, count: Int): List<Run> {
        syncUntil("$count runs for $job on this phone", LONG_MS) { runsFor(job).size == count }
        return runsFor(job)
    }

    private suspend fun runsFor(job: String): List<Run> =
        AppDatabase.get(context).runDao().observeAll().first().map { it.toRun() }.filter { it.jobName == job }

    private fun current(): SharedSession =
        SessionLink.current(context) ?: throw AssertionError("This phone isn't following a shared timer")

    /** The shared timer as the server has it now. */
    private suspend fun serverCopy(id: String): SharedSession? =
        Sync.server(context)?.let { (api, _) -> SessionClient(api).get(id) }

    private fun service(action: String, foreground: Boolean = false, extras: Intent.() -> Unit = {}) {
        val intent = Intent(context, TimerService::class.java).setAction(action).apply(extras)
        if (foreground) ContextCompat.startForegroundService(context, intent) else context.startService(intent)
    }

    private suspend fun syncUntil(what: String, timeoutMs: Long = WAIT_MS, done: suspend () -> Boolean) =
        await(what, timeoutMs, everyMs = 1_000) {
            assertEquals(Sync.Outcome.DONE, Sync.runOnce(context))
            done()
        }

    private suspend fun await(what: String, timeoutMs: Long = WAIT_MS, everyMs: Long = 250, done: suspend () -> Boolean) {
        val until = System.currentTimeMillis() + timeoutMs
        while (!done()) {
            if (System.currentTimeMillis() > until) throw AssertionError("Gave up after ${timeoutMs / 1000} s waiting for $what")
            delay(everyMs)
        }
    }

    private companion object {
        const val TAG = "TwoDeviceTest"
        const val ESTIMATE_MS = 3_600_000L
        const val SEEN_MS = 4_500_000L
        const val PAUSE_SEEN_MS = 4_800_000L
        const val ADMIN_BOTH_MS = 1_500_000L
        const val MEMBER_BOTH_MS = 1_200_000L
        const val FINISH_AT = "finish at "
        const val RETIMED_MS = 5_400_000L
        const val MEMBER_ACTUAL_MS = 1_800_000L
        const val ADMIN_ACTUAL_MS = 900_000L
        const val MEMBER_OFFLINE_MS = 600_000L
        const val WAIT_MS = 45_000L
        const val LONG_MS = 120_000L
        const val UNREACHABLE = "http://127.0.0.1:1"
    }
}
