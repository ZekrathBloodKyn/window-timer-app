package dev.wolsey.windowtimer

import dev.wolsey.windowtimer.data.Breakdown
import dev.wolsey.windowtimer.data.Gap
import dev.wolsey.windowtimer.data.TypeCount
import dev.wolsey.windowtimer.data.sync.SyncRules
import dev.wolsey.windowtimer.timer.AvailabilityCodec
import dev.wolsey.windowtimer.timer.IntervalPlan
import dev.wolsey.windowtimer.timer.SessionAction
import dev.wolsey.windowtimer.timer.SessionClock
import dev.wolsey.windowtimer.timer.SessionInputs
import dev.wolsey.windowtimer.timer.SessionMerge
import dev.wolsey.windowtimer.timer.SessionStatus
import dev.wolsey.windowtimer.timer.SharedSession
import dev.wolsey.windowtimer.timer.rewritten
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The crew's shared timer: its clock, changes made on a newer copy, joining and leaving. */
class SharedTimerTest {

    private val start = 1_000_000L
    private val minute = 60_000L

    private fun session(
        status: SessionStatus = SessionStatus.RUNNING,
        crew: List<String> = listOf("sam"),
        times: String = ""
    ) = SharedSession(
        id = "s1", jobId = "", jobName = "Smith", status = status, startedAtServer = start,
        totalMs = 60 * minute, interiorMs = 20 * minute, stopwatch = false, plan = IntervalPlan(),
        inputs = SessionInputs(crewIds = crew, availability = times), version = 3
    )

    @Test
    fun elapsedTimeLeavesOutPauses() {
        val s = session()
        assertEquals(10 * minute, SessionClock.elapsedMs(s, start + 10 * minute))

        val paused = SessionClock.paused(s, start + 10 * minute)
        assertEquals("A paused timer stays where it stopped", 10 * minute, SessionClock.elapsedMs(paused, start + 50 * minute))

        val resumed = SessionClock.resumed(paused, start + 15 * minute)
        assertEquals(5 * minute, resumed.pausedTotalMs)
        assertEquals(15 * minute, SessionClock.elapsedMs(resumed, start + 20 * minute))
        assertEquals(0L, resumed.pausedAtServer)
    }

    @Test
    fun aPhoneJoiningLateCatchesUpFromTheRecordAlone() {
        // Paused from 5 to 7 minutes in; a phone opening 30 minutes after the start.
        val s = SessionClock.resumed(SessionClock.paused(session(), start + 5 * minute), start + 7 * minute)
        assertEquals(28 * minute, SessionClock.elapsedMs(s, start + 30 * minute))
        assertTrue("…and its alerts are the same as everyone's", s.marks == session().marks)
    }

    @Test
    fun anActionWorkedOutAgainOnANewerCopyIsDroppedWhenItNoLongerMakesSense() {
        val paused = SessionClock.paused(session(), start + minute)
        assertNull("Pausing a timer another phone paused", SessionAction.Pause(start + 2 * minute).applyTo(paused))
        assertNull("Resuming a running one", SessionAction.Resume(start).applyTo(session()))
        assertNull("Finishing one that's ended", SessionAction.Finish.applyTo(session(SessionStatus.FINISHED)))
        assertNull("Cancelling one that's ended", SessionAction.Cancel.applyTo(session(SessionStatus.CANCELLED)))
        assertNull("The same estimate", SessionAction.Retime(60 * minute, 20 * minute).applyTo(session()))

        // Still makes sense: done again on the newer copy, keeping that copy's other changes.
        val newer = session().copy(inputs = SessionInputs(crewIds = listOf("sam", "kim")), version = 4)
        val retimed = SessionAction.Retime(45 * minute, 15 * minute).applyTo(newer)!!
        assertEquals(45 * minute, retimed.totalMs)
        assertEquals(listOf("sam", "kim"), retimed.inputs.crewIds)
        assertEquals(SessionStatus.PAUSED, SessionAction.Pause(start).applyTo(newer)!!.status)
    }

    @Test
    fun joiningPutsThisPhonesStartAndTimeAwayOnTheSharedClock() {
        // This phone started 3 minutes after the shared timer, and stepped away 10 to 12
        // minutes into its own timer.
        val joined = SessionMerge.join(session(), "me", start + 3 * minute, listOf(Gap(10 * minute, 12 * minute)))!!
        assertEquals(listOf("sam", "me"), joined.inputs.crewIds)
        val me = AvailabilityCodec.decode(joined.inputs.availability).getValue("me")
        assertEquals(3 * minute, me.startMs)
        assertEquals(listOf(Gap(13 * minute, 15 * minute)), me.away)
        assertEquals("Nothing else about the shared timer changes", session().totalMs, joined.totalMs)
        assertEquals(start, joined.startedAtServer)
    }

    @Test
    fun joiningATimerStartedLaterDropsWhatCameBeforeIt() {
        val joined = SessionMerge.join(session(), "me", start - 5 * minute,
            listOf(Gap(minute, 2 * minute), Gap(4 * minute, 7 * minute)))!!
        val me = AvailabilityCodec.decode(joined.inputs.availability).getValue("me")
        assertEquals(0L, me.startMs)
        assertEquals(listOf(Gap(0, 2 * minute)), me.away)
    }

    @Test
    fun someoneAlreadyOnTheCrewIsLeftAsTheyAre() {
        val times = AvailabilityCodec.encode(mapOf("sam" to dev.wolsey.windowtimer.timer.Availability(startMs = 5 * minute)))
        assertNull(SessionMerge.join(session(times = times), "sam", start, emptyList()))
    }

    @Test
    fun leavingTakesThemOffTheCrewWithTheirTimes() {
        val joined = SessionMerge.join(session(), "me", start + minute, emptyList())!!
        val left = SessionMerge.leave(joined.copy(inputs = joined.inputs.copy(unknownIds = "me,sam")), "me")!!
        assertEquals(listOf("sam"), left.inputs.crewIds)
        assertTrue(AvailabilityCodec.decode(left.inputs.availability).isEmpty())
        assertEquals("sam", left.inputs.unknownIds)
        assertNull("Someone not on it", SessionMerge.leave(session(), "me"))
    }

    @Test
    fun keepingSeparateCarriesThisPhonesOwnTimerOnFromWhenItJoined() {
        val own = session().copy(id = "mine", startedAtServer = start + 3 * minute, version = 0)
        val joinedAt = start + 20 * minute
        val split = SessionMerge.separate(own, joinedAt, session())
        assertEquals("mine", split.id)
        assertEquals(27 * minute, SessionClock.elapsedMs(split, start + 30 * minute))

        // Its own timer was paused when it joined; the pause up to then isn't counted.
        val ownPaused = SessionClock.paused(own, start + 13 * minute)
        assertEquals(10 * minute, SessionClock.elapsedMs(SessionMerge.separate(ownPaused, joinedAt, session()), joinedAt))

        // The shared timer is paused now: so is the split-out one, from the same moment.
        val sharedPaused = SessionClock.paused(session(), start + 25 * minute)
        val splitPaused = SessionMerge.separate(own, joinedAt, sharedPaused)
        assertEquals(SessionStatus.PAUSED, splitPaused.status)
        assertEquals(22 * minute, SessionClock.elapsedMs(splitPaused, start + 40 * minute))
    }

    @Test
    fun theRecordReadsBackAsWritten() {
        val s = session().copy(
            status = SessionStatus.PAUSED, pausedAtServer = start + minute, pausedTotalMs = 5_000L,
            stopwatchEveryMs = 900_000L, startedBy = "user1",
            plan = IntervalPlan(count = 6, separate = true, interiorCount = 3, exteriorCount = 5, interiorFirst = false),
            inputs = SessionInputs(
                breakdown = Breakdown.encode(listOf(TypeCount("std", "Standard", 4, 2))),
                crewIds = listOf("sam", "kim"), availability = "kim:60000::::0:", unknownIds = "sam", address = "12 Oak St"
            )
        )
        val back = SharedSession.fromJson(JSONObject(s.encode()))
        assertEquals(s.copy(inputs = s.inputs.copy(breakdown = "")), back.copy(inputs = back.inputs.copy(breakdown = "")))
        assertEquals(Breakdown.decode(s.inputs.breakdown), Breakdown.decode(back.inputs.breakdown))
        // A change sends the version it's based on, and nothing the server owns.
        val update = s.toUpdate(3)
        assertEquals(3, update.getInt("version"))
        assertTrue(!update.has("startedBy") && !update.has("startedAtServer") && !update.has("id"))
    }

    @Test
    fun queuedActionsSurviveTheAppBeingKilled() {
        val actions = listOf(
            SessionAction.Pause(5L), SessionAction.Resume(9L), SessionAction.Retime(100L, 40L),
            SessionAction.Inputs(SessionInputs("", listOf("a", "b"), "a:0::::1:", "b", "Oak")),
            SessionAction.Finish, SessionAction.Cancel,
            SessionAction.Join("me", 7L, listOf(Gap(1L, 2L))), SessionAction.Leave("me")
        )
        assertEquals(actions, actions.map { SessionAction.decode(JSONObject(it.encode().toString())) })
    }

    @Test
    fun theClockOffsetComesFromTheQuickestRoundTrip() {
        val slow = Triple(0L, 2_000L, 10_000L)       // midpoint 1000: offset 9000, but unreliable
        val quick = Triple(5_000L, 5_040L, 13_500L)  // midpoint 5020: offset 8480
        assertEquals(8_480L, SyncRules.bestOffset(listOf(slow, quick)))
    }

    @Test
    fun aRunningTimerFollowsPeopleAndTypesMergedBySync() {
        val inputs = SessionInputs(
            breakdown = Breakdown.encode(listOf(TypeCount("mybay", "Bay", 2, 0), TypeCount("std", "Standard", 4, 1))),
            crewIds = listOf("mykim", "sam", "kim"),
            availability = "mykim:60000::::0:;sam:0::::0:",
            unknownIds = "mykim,sam"
        )
        val people = mapOf("mykim" to "kim")
        val types = mapOf("mybay" to "bay")
        val after = inputs.rewritten(people, types)
        assertEquals("One Kim, where the merged copy was", listOf("kim", "sam"), after.crewIds)
        assertEquals(setOf("kim", "sam"), AvailabilityCodec.decode(after.availability).keys)
        assertEquals(60_000L, AvailabilityCodec.decode(after.availability).getValue("kim").startMs)
        assertEquals("kim,sam", after.unknownIds)
        assertEquals(listOf("bay", "std"), Breakdown.decode(after.breakdown).map { it.typeId })

        val queued = listOf(SessionAction.Inputs(inputs), SessionAction.Join("mykim", 1L, emptyList()), SessionAction.Pause(3L))
        assertEquals(
            listOf(SessionAction.Inputs(after), SessionAction.Join("kim", 1L, emptyList()), SessionAction.Pause(3L)),
            queued.map { it.rewritten(people, types) }
        )
    }
}
