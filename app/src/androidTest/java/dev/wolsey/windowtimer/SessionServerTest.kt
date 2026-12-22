package dev.wolsey.windowtimer

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.wolsey.windowtimer.data.db.Ids
import dev.wolsey.windowtimer.data.sync.Auth
import dev.wolsey.windowtimer.data.sync.PocketBase
import dev.wolsey.windowtimer.data.sync.Realtime
import dev.wolsey.windowtimer.data.sync.SessionClient
import dev.wolsey.windowtimer.timer.IntervalPlan
import dev.wolsey.windowtimer.timer.SessionAction
import dev.wolsey.windowtimer.timer.SessionInputs
import dev.wolsey.windowtimer.timer.SessionStatus
import dev.wolsey.windowtimer.timer.SharedSession
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The crew's shared timer against a real PocketBase, with an admin's phone and a member's.
 * Run by server/tests/app-sync.sh with SyncServerTest; skipped any other way.
 */
@RunWith(AndroidJUnit4::class)
class SessionServerTest {

    private val args = InstrumentationRegistry.getArguments()
    private val server: String? = args.getString("server")

    private lateinit var admin: SessionClient
    private lateinit var member: SessionClient
    private lateinit var memberAuth: Auth

    private val tag = Ids.new().take(5)

    companion object {
        /** Signed in once for the class: the server allows ten sign-ins a minute. */
        private val signedIn = mutableMapOf<String, Auth>()
    }

    @Before
    fun setUp() {
        assumeTrue("No test server given; see server/tests/app-sync.sh", server != null)
        fun client(email: String): Pair<SessionClient, Auth> {
            val auth = signedIn.getOrPut(email) { PocketBase(server!!).signIn(email, args.getString("password")!!) }
            return SessionClient(PocketBase(server!!, auth.token)) to auth
        }
        admin = client(args.getString("adminEmail")!!).first
        client(args.getString("memberEmail")!!).let { member = it.first; memberAuth = it.second }
    }

    private fun timer(job: String, startedAt: Long = System.currentTimeMillis()) = SharedSession(
        id = Ids.new(), jobId = "", jobName = job, status = SessionStatus.RUNNING, startedAtServer = startedAt,
        totalMs = 3_600_000L, interiorMs = 1_200_000L, stopwatch = false, plan = IntervalPlan(count = 6),
        inputs = SessionInputs(crewIds = listOf("sam"), address = "12 Oak St")
    )

    private fun created(upload: SessionClient.Upload) = (upload as SessionClient.Upload.Created).session

    @Test
    fun aTimerUploadsWithItsOwnIdAndEverythingTheOtherPhonesNeed() {
        val local = timer("Smith $tag")
        val up = created(admin.create(local))
        assertEquals(local.id, up.id)
        assertEquals(1, up.version)
        val seen = member.get(local.id)!!
        assertEquals(local.startedAtServer, seen.startedAtServer)
        assertEquals(local.plan, seen.plan)
        assertEquals(local.marks, seen.marks)
        assertEquals(local.inputs, seen.inputs)
        assertTrue(member.active().any { it.id == local.id })
        admin.send(up, SessionAction.Cancel)
    }

    @Test
    fun aRetriedUploadDoesntMakeASecondTimer() {
        val local = timer("Retry $tag")
        created(admin.create(local))
        val again = created(admin.create(local))
        assertEquals(local.id, again.id)
        admin.send(again, SessionAction.Cancel)
    }

    @Test
    fun aSecondTimerForTheSameJobIsToldToJoinButAnotherJobIsnt() {
        val first = created(admin.create(timer("Jones $tag")))
        val second = member.create(timer("JONES $tag"))
        assertEquals(SessionClient.Upload.Taken(first.id), second)
        val other = created(member.create(timer("Brown $tag")))

        // Joining: the member's person goes on the crew with their own start.
        val joined = member.send(member.get(first.id)!!, SessionAction.Join("kim", first.startedAtServer + 60_000L, emptyList()))
        assertTrue(joined.applied)
        assertEquals(listOf("sam", "kim"), admin.get(first.id)!!.inputs.crewIds)

        admin.send(admin.get(first.id)!!, SessionAction.Cancel)
        member.send(other, SessionAction.Cancel)
    }

    @Test
    fun aChangeOnAnOldCopyIsWorkedOutAgainOrDropped() {
        val start = created(admin.create(timer("Versions $tag")))
        // The member pauses; the admin, not having seen that, pauses too: nothing to do.
        val paused = member.send(start, SessionAction.Pause(System.currentTimeMillis()))
        assertTrue(paused.applied)
        val again = admin.send(start, SessionAction.Pause(System.currentTimeMillis()))
        assertFalse(again.applied)
        assertEquals(SessionStatus.PAUSED, again.session.status)
        assertEquals(paused.session.version, again.session.version)

        // A new estimate on the old copy still goes in, on top of the pause.
        val retimed = admin.send(start, SessionAction.Retime(1_800_000L, 600_000L))
        assertTrue(retimed.applied)
        val now = member.get(start.id)!!
        assertEquals(SessionStatus.PAUSED, now.status)
        assertEquals(1_800_000L, now.totalMs)
        admin.send(now, SessionAction.Cancel)
    }

    @Test
    fun onlyTheStarterOrAnAdminCanCancel() {
        val started = created(admin.create(timer("Cancel $tag")))
        try {
            member.send(started, SessionAction.Cancel)
            throw AssertionError("A member cancelled the admin's timer")
        } catch (_: SessionClient.Refused) {
        }
        val mine = created(member.create(timer("Mine $tag")))
        assertTrue(member.send(mine, SessionAction.Cancel).applied)
        assertTrue("An admin can cancel anyone's", admin.send(started, SessionAction.Cancel).applied)
    }

    @Test
    fun finishingSavesTheRunAndTheFinishTogether() {
        val s = created(admin.create(timer("Finish $tag")))
        val run = JSONObject()
            .put("id", s.id).put("editedAt", System.currentTimeMillis()).put("deleted", false)
            .put("jobId", "").put("jobName", s.jobName).put("startedAt", s.startedAtServer)
            .put("plannedMs", s.totalMs).put("actualMs", 3_000_000L).put("interior", 4).put("exterior", 2)
            .put("plannedInterior", 4).put("plannedExterior", 2).put("visitId", "")
            .put("breakdown", JSONArray()).put("plannedBreakdown", JSONArray()).put("crew", JSONArray())
        val done = member.finish(s, run)
        assertTrue(done.applied)
        assertEquals(SessionStatus.FINISHED, admin.get(s.id)!!.status)
        assertNotNull("The run is saved under the timer's id", admin.api.get("runs", s.id))
        assertFalse("A second finish has nothing to do", admin.finish(s, run).applied)
        assertFalse(admin.active().any { it.id == s.id })
    }

    @Test
    fun theOtherPhoneHearsAChangeAsItHappens() {
        val s = created(admin.create(timer("Live $tag")))
        val subscribed = CountDownLatch(1)
        val heard = CountDownLatch(1)
        var paused: SharedSession? = null
        val rt = Realtime(member.api)
        val listener = thread {
            try {
                rt.listen(listOf("sessions/${s.id}"), onSubscribed = { subscribed.countDown() }) { _, record ->
                    val update = SharedSession.fromJson(record)
                    if (update.status == SessionStatus.PAUSED) {
                        paused = update
                        heard.countDown()
                    }
                }
            } catch (_: Exception) {
            }
        }
        try {
            assertTrue("Subscribed", subscribed.await(10, TimeUnit.SECONDS))
            admin.send(s, SessionAction.Pause(System.currentTimeMillis()))
            assertTrue("Heard the pause", heard.await(10, TimeUnit.SECONDS))
            assertEquals(2, paused!!.version)
        } finally {
            rt.close()
            listener.join(5_000)
            admin.send(admin.get(s.id)!!, SessionAction.Cancel)
        }
    }
}
