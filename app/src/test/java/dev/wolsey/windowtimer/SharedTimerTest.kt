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
    fun someoneDownAsJoiningLaterArrivesWhenTheyJoin() {
        // Kim was put on the crew from the start, but hadn't arrived when it started.
        val later = SessionMerge.joiningLater(session(crew = listOf("sam", "kim")), "kim")!!
        assertTrue(AvailabilityCodec.decode(later.inputs.availability).getValue("kim").notHere)
        assertNull("Already down as not here", SessionMerge.joiningLater(later, "kim"))
        assertNull("Not on the crew", SessionMerge.joiningLater(later, "pat"))

        val joined = SessionMerge.join(later, "kim", start + 20 * minute, emptyList())!!
        val kim = AvailabilityCodec.decode(joined.inputs.availability).getValue("kim")
        assertEquals("Counted from when they joined", 20 * minute, kim.startMs)
        assertTrue(!kim.notHere)
        assertEquals(listOf("sam", "kim"), joined.inputs.crewIds)
        assertNull("Joining again changes nothing", SessionMerge.join(joined, "kim", start + 30 * minute, emptyList()))
    }

    @Test
    fun joiningLaterIsKeptAcrossARestart() {
        val action = SessionAction.JoiningLater("kim")
        assertEquals(action, SessionAction.decode(action.encode()))
        assertEquals(SessionAction.JoiningLater("k2"), action.rewritten(mapOf("kim" to "k2"), emptyMap()))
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
            SessionAction.Inputs(SessionInputs("", listOf("a", "b"), "a:0::::1:", "b", "Oak"), SessionInputs(crewIds = listOf("a"))),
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

    // ---------------------------------------------------------------- two phones at once

    private val counts = Breakdown.encode(listOf(TypeCount("std", "Standard", 10, 5)))
    private val moreCounts = Breakdown.encode(listOf(TypeCount("std", "Standard", 12, 5)))

    @Test
    fun countsChangedWhileSomeoneJoinsKeepTheirJoin() {
        val before = SessionInputs(breakdown = counts, crewIds = listOf("sam"))
        // Kim joined on the server; this phone changed the counts from what it had before.
        val joined = SessionMerge.join(session().copy(inputs = before), "kim", start + minute, emptyList())!!
        val change = SessionAction.Inputs(before.copy(breakdown = moreCounts), before)
        val after = change.applyTo(joined)!!.inputs
        assertEquals(listOf("sam", "kim"), after.crewIds)
        assertEquals(moreCounts, after.breakdown)
        assertEquals(minute, AvailabilityCodec.decode(after.availability).getValue("kim").startMs)
    }

    @Test
    fun crewPickedWhileSomeoneJoinsKeepsBoth() {
        val before = SessionInputs(crewIds = listOf("sam", "lee"))
        val joined = session().copy(inputs = before.copy(crewIds = listOf("sam", "lee", "kim")))
        // This phone added Pat and took Lee off, not knowing Kim had joined.
        val change = SessionAction.Inputs(before.copy(crewIds = listOf("sam", "pat")), before)
        assertEquals(listOf("sam", "kim", "pat"), change.applyTo(joined)!!.inputs.crewIds)
    }

    @Test
    fun someoneAddedMidRunWhileAnotherJoinsKeepsBothArrivals() {
        val before = SessionInputs(breakdown = counts, crewIds = listOf("sam"))
        // Kim joined on the server at 1 minute; this phone added Pat (no app), arriving at 5.
        val joined = SessionMerge.join(session().copy(inputs = before), "kim", start + minute, emptyList())!!
        val added = before.copy(crewIds = listOf("sam", "pat"), availability = "pat:${5 * minute}::::0:")
        val after = SessionAction.Inputs(added, before).applyTo(joined)!!.inputs
        assertEquals(listOf("sam", "kim", "pat"), after.crewIds)
        val times = AvailabilityCodec.decode(after.availability)
        assertEquals(minute, times.getValue("kim").startMs)
        assertEquals(5 * minute, times.getValue("pat").startMs)
        assertEquals(counts, after.breakdown)
    }

    @Test
    fun someoneLeavingWhileTheCountsChangeStaysOff() {
        val before = SessionInputs(breakdown = counts, crewIds = listOf("sam", "kim"), availability = "kim:60000::::0:", unknownIds = "kim")
        val left = SessionMerge.leave(session().copy(inputs = before), "kim")!!
        val after = SessionAction.Inputs(before.copy(breakdown = moreCounts), before).applyTo(left)!!.inputs
        assertEquals(listOf("sam"), after.crewIds)
        assertEquals("", after.availability)
        assertEquals("", after.unknownIds)
        assertEquals(moreCounts, after.breakdown)
    }

    @Test
    fun onlyTheTimesChangedHereReplaceTheServers() {
        val before = SessionInputs(crewIds = listOf("sam", "kim"), availability = "sam:0::::0:;kim:60000::::0:")
        val elsewhere = session().copy(inputs = before.copy(availability = "sam:0::::0:;kim:120000::::0:"))
        val change = SessionAction.Inputs(before.copy(availability = "sam:300000::::0:;kim:60000::::0:"), before)
        val times = AvailabilityCodec.decode(change.applyTo(elsewhere)!!.inputs.availability)
        assertEquals("Changed here", 5 * minute, times.getValue("sam").startMs)
        assertEquals("Changed on the other phone", 2 * minute, times.getValue("kim").startMs)
    }

    @Test
    fun aChangeAlreadyOnTheServerIsNotSentAgain() {
        val before = SessionInputs(crewIds = listOf("sam"))
        val mine = before.copy(crewIds = listOf("sam", "kim"))
        assertNull(SessionAction.Inputs(mine, before).applyTo(session().copy(inputs = mine)))
    }

    @Test
    fun changesQueuedOneAfterAnotherGoAsOne() {
        val first = SessionInputs(breakdown = counts, crewIds = listOf("sam"))
        val second = first.copy(crewIds = listOf("sam", "pat"))
        val third = second.copy(breakdown = moreCounts)
        val both = SessionAction.Inputs(second, first).then(SessionAction.Inputs(third, second))
        val joined = session().copy(inputs = first.copy(crewIds = listOf("sam", "kim")))
        val after = both.applyTo(joined)!!.inputs
        assertEquals(listOf("sam", "kim", "pat"), after.crewIds)
        assertEquals(moreCounts, after.breakdown)
    }

    @Test
    fun aChangeQueuedByAnOlderVersionStillReplacesEverything() {
        val all = SessionInputs(crewIds = listOf("pat"))
        assertEquals(all, SessionAction.Inputs(all).applyTo(session(crew = listOf("sam", "kim")))!!.inputs)
    }
}
