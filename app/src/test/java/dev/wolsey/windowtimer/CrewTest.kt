package dev.wolsey.windowtimer

import dev.wolsey.windowtimer.TestData.hour
import dev.wolsey.windowtimer.TestData.me
import dev.wolsey.windowtimer.TestData.sam
import dev.wolsey.windowtimer.TestData.types
import dev.wolsey.windowtimer.data.Crew
import dev.wolsey.windowtimer.data.CrewMember
import dev.wolsey.windowtimer.data.Gap
import dev.wolsey.windowtimer.data.TypeCount
import dev.wolsey.windowtimer.data.TypePace
import dev.wolsey.windowtimer.data.TypePaces
import dev.wolsey.windowtimer.data.db.Person
import dev.wolsey.windowtimer.data.db.Run
import dev.wolsey.windowtimer.data.db.RunCrewRow
import dev.wolsey.windowtimer.data.db.WindowType
import dev.wolsey.windowtimer.data.normalized
import dev.wolsey.windowtimer.data.paceFor
import dev.wolsey.windowtimer.data.summarize
import dev.wolsey.windowtimer.data.workedMs
import dev.wolsey.windowtimer.timer.Availability
import dev.wolsey.windowtimer.timer.AvailabilityCodec
import dev.wolsey.windowtimer.timer.NOT_HERE_MS
import dev.wolsey.windowtimer.timer.interiorMillis
import dev.wolsey.windowtimer.timer.totalMillis
import junit.framework.TestCase.assertEquals
import junit.framework.TestCase.assertFalse
import junit.framework.TestCase.assertTrue
import org.junit.Test

/** Crews: estimates for several people, splitting the work, and time away. */
class CrewTest {

    @Test
    fun soloAtStandardPaceMatchesThePlainEstimate() {
        val counts = listOf(TypeCount("1", "Standard", interior = 24, exterior = 0))
        assertEquals(3_600_000L, totalMillis(counts, types, listOf(me)))
    }

    @Test
    fun twoPeopleShareTheWork() {
        // 24 windows at 24 + 18 = 42 per hour = 0.5714 h, which is 2057 s
        val counts = listOf(TypeCount("1", "Standard", interior = 24, exterior = 0))
        assertEquals(2_057_000L, totalMillis(counts, types, listOf(me, sam)))
    }

    @Test
    fun otherTypesScaleFromStandard() {
        // French is half the Standard pace, so the crew does 42 * 0.5 = 21 per hour
        val counts = listOf(TypeCount("2", "French", interior = 21, exterior = 0))
        assertEquals(3_600_000L, totalMillis(counts, types, listOf(me, sam)))
    }

    @Test
    fun aFasterPersonSpeedsUpTheJob() {
        val fast = me.copy(interiorPace = 48)
        val counts = listOf(TypeCount("1", "Standard", interior = 24, exterior = 0))
        assertEquals(1_800_000L, totalMillis(counts, types, listOf(fast)))
    }

    @Test
    fun emptyCrewFallsBackToTypePaces() {
        val counts = listOf(TypeCount("1", "Standard", interior = 24, exterior = 0))
        assertEquals(3_600_000L, totalMillis(counts, types, emptyList()))
    }

    @Test
    fun splitFollowsPaceAndKeepsTheTotals() {
        val planned = listOf(TypeCount("1", "Standard", interior = 24, exterior = 10))
        val split = Crew.split(planned, listOf(me, sam))
        // 24 at 24:18 is 13.7 and 10.3, so the leftover goes to the larger fraction
        assertEquals(listOf(14, 10), split.map { it[0].interior })
        assertEquals(10, split.sumOf { it[0].exterior })
    }

    @Test
    fun crewSurvivesEncodeAndDecode() {
        val members = listOf(
            CrewMember("1", "Me", 24, 22, listOf(TypeCount("1", "Standard", 14, 6))),
            CrewMember("2", "Sam", 18, 16, listOf(TypeCount("1", "Standard", 10, 4)))
        )
        assertEquals(members, Crew.decode(Crew.encode(members)))
    }

    @Test
    fun crewTotalsAddUpByType() {
        val members = listOf(
            CrewMember("1", "Me", 24, 22, listOf(TypeCount("1", "Standard", 14, 6))),
            CrewMember(
                "2", "Sam", 18, 16,
                listOf(TypeCount("1", "Standard", 10, 4), TypeCount("2", "French", 3, 0))
            )
        )
        assertEquals(
            listOf(TypeCount("1", "Standard", 24, 10), TypeCount("2", "French", 3, 0)),
            Crew.totals(members)
        )
    }

    @Test
    fun personPaceUsesSavedPaceElseScalesFromStandard() {
        val standard = WindowType("Standard", 24, 22, true, "1")
        val french = WindowType("French", 12, 11, false, "2")
        val sam = Person("Sam", 18, 16, false, "2")

        // Nothing saved: 18 * 12/24 = 9
        assertEquals(9.0, sam.paceFor(french, true, standard), 0.001)

        // Interior saved at 10; exterior still scales: 16 * 11/22 = 8
        val custom = sam.copy(typePaces = TypePaces.encode(mapOf("2" to TypePace(10, null))))
        assertEquals(10.0, custom.paceFor(french, true, standard), 0.001)
        assertEquals(8.0, custom.paceFor(french, false, standard), 0.001)
        // Standard always uses their own Standard pace
        assertEquals(18.0, custom.paceFor(standard, true, standard), 0.001)
    }

    @Test
    fun estimateUsesAPersonsSavedTypePace() {
        val standard = WindowType("Standard", 24, 22, true, "1")
        val french = WindowType("French", 12, 11, false, "2")
        val sam = Person("Sam", 18, 16, false, "2").copy(typePaces = TypePaces.encode(mapOf("2" to TypePace(10, null))))
        // 12 interior French at 10/hr is 1.2 hours
        assertEquals(
            4_320_000L,
            totalMillis(listOf(TypeCount("2", "French", 12, 0)), listOf(standard, french), listOf(sam))
        )
    }

    private val pairA = Person("A", 24, 22, true, "1")

    private val pairB = Person("B", 24, 22, false, "2")

    private val standardOnly = listOf(WindowType("Standard", 24, 22, true, "1"))

    @Test
    fun aLateStartLengthensTheEstimate() {
        val counts = listOf(TypeCount("1", "Standard", 48, 0))      // 1 hour for the pair together
        val crew = listOf(pairA, pairB)
        assertEquals(hour, totalMillis(counts, standardOnly, crew))

        // B starts after 30 min: half speed for 30 min (15 min of work), then 45 min more
        val late = mapOf("2" to Availability(startMs = 30 * 60_000L))
        assertEquals(4_500_000L, totalMillis(counts, standardOnly, crew, late))
    }

    @Test
    fun leavingEarlyLengthensTheEstimate() {
        val counts = listOf(TypeCount("1", "Standard", 48, 0))
        val early = mapOf("2" to Availability(endMs = 30 * 60_000L))
        // 30 min together (30 min of work), then A alone does the other 30 min of work in 60
        assertEquals(5_400_000L, totalMillis(counts, standardOnly, listOf(pairA, pairB), early))
    }

    @Test
    fun interiorTimeFollowsWhoIsThere() {
        val counts = listOf(TypeCount("1", "Standard", 24, 22))     // 0.5 h interior + 0.5 h exterior
        val early = mapOf("2" to Availability(endMs = 15 * 60_000L))
        val crew = listOf(pairA, pairB)
        assertEquals(6_300_000L, totalMillis(counts, standardOnly, crew, early))
        assertEquals(2_700_000L, interiorMillis(counts, standardOnly, crew, early))
    }

    @Test
    fun availabilityAndCrewMembersSurviveEncoding() {
        val map = mapOf(
            "2" to Availability(startMs = 1_800_000L),
            "3" to Availability(endMs = 600_000L)
        )
        assertEquals(map, AvailabilityCodec.decode(AvailabilityCodec.encode(map)))
        assertEquals(emptyMap<String, Availability>(), AvailabilityCodec.decode(""))

        val members = listOf(
            CrewMember("1", "Me", 24, 22, listOf(TypeCount("1", "Standard", 14, 0))),
            CrewMember("2", "Sam", 18, 16, listOf(TypeCount("1", "Standard", 5, 0)), 600_000L, 2_400_000L)
        )
        assertEquals(members, Crew.decode(Crew.encode(members)))
        assertEquals(1_800_000L, members[1].presentMs(hour))
        assertEquals(hour, members[0].presentMs(hour))
    }

    @Test
    fun splitFollowsTimePresent() {
        val planned = listOf(TypeCount("1", "Standard", 30, 0))
        val split = Crew.split(planned, listOf(pairA, pairB), mapOf("1" to 2 * hour, "2" to hour))
        assertEquals(listOf(20, 10), split.map { it[0].interior })
    }

    @Test
    fun personalPaceUsesTheTimeTheyWereThere() {
        val members = listOf(
            CrewMember("1", "Me", 24, 22, listOf(TypeCount("1", "Standard", 20, 0))),
            CrewMember("2", "Sam", 18, 16, listOf(TypeCount("1", "Standard", 5, 0)), 0L, hour / 2)
        )
        val run = Run(
            jobName = "A", startedAt = 0L, plannedMs = hour, actualMs = hour,
            interior = 25, exterior = 0, crew = members
        )
        // Sam did 5 windows in the 30 minutes they were there: 10 an hour
        assertEquals(10.0, summarize(listOf(run), "2", "1")!!.overallPace!!, 0.001)
        // The crew pace stays windows over the run: 25 in an hour
        assertEquals(25.0, summarize(listOf(run), null, "1")!!.overallPace!!, 0.001)
    }

    @Test
    fun pickedClockTimesBecomeOffsetsFromTheStart() {
        val now = 1_000_000_000L
        val picked = Availability(startAt = now + 30 * 60_000L, endAt = now + 2 * hour)
        val resolved = picked.resolve(now)
        assertEquals(30 * 60_000L, resolved.startMs)
        assertEquals(2 * hour, resolved.endMs)

        // An arrival time that has already passed means from the start; a leave time that
        // has already passed is ignored rather than ending the run before it begins.
        val past = Availability(startAt = now - 5_000L, endAt = now - 5_000L).resolve(now)
        assertEquals(0L, past.startMs)
        assertEquals(null, past.endMs)

        // Offsets already worked out are left alone.
        assertEquals(
            Availability(startMs = 5L, endMs = 9L),
            Availability(startMs = 5L, endMs = 9L).resolve(now)
        )
    }

    @Test
    fun clockTimesSurviveEncodingAndOldSettingsStillLoad() {
        val map = mapOf("2" to Availability(startAt = 1_700_000_000_000L, endAt = 1_700_003_600_000L))
        assertEquals(map, AvailabilityCodec.decode(AvailabilityCodec.encode(map)))

        // The earlier three-part format still reads.
        assertEquals(
            mapOf("2" to Availability(startMs = 1_800_000L, endMs = null)),
            AvailabilityCodec.decode("2:1800000:")
        )
    }

    @Test
    fun steppingAwayAndComingBackLengthensTheEstimate() {
        val counts = listOf(TypeCount("1", "Standard", 48, 0))      // 1 hour for the pair together
        val crew = listOf(pairA, pairB)
        // B is out from 10 to 40 min: A does 15 min of work alone in that half hour, so it
        // takes 15 min longer than with both there throughout.
        val once = mapOf("2" to Availability(away = listOf(Gap(10 * 60_000L, 40 * 60_000L))))
        assertEquals(hour + 15 * 60_000L, totalMillis(counts, standardOnly, crew, once))

        // Two 10-minute absences cost the same as one 20-minute one.
        val twice = mapOf("2" to Availability(away = listOf(
            Gap(5 * 60_000L, 15 * 60_000L), Gap(25 * 60_000L, 35 * 60_000L)
        )))
        val single = mapOf("2" to Availability(away = listOf(Gap(5 * 60_000L, 25 * 60_000L))))
        assertEquals(
            totalMillis(counts, standardOnly, crew, single),
            totalMillis(counts, standardOnly, crew, twice)
        )
    }

    @Test
    fun comingBackTurnsTheLeaveIntoAGap() {
        val out = Availability(endMs = 10 * 60_000L)
        assertTrue(out.isOut(20 * 60_000L))
        val back = out.cameBack(20 * 60_000L)
        assertEquals(null, back.endMs)
        assertEquals(listOf(Gap(10 * 60_000L, 20 * 60_000L)), back.away)

        // Out and back a second time keeps both gaps.
        val again = back.copy(endMs = 30 * 60_000L).cameBack(45 * 60_000L)
        assertEquals(2, again.away.size)
        assertEquals(hour - 25 * 60_000L, again.presentMs(hour))
        assertFalse(again.worksAt(35 * 60_000L))
        assertTrue(again.worksAt(50 * 60_000L))

        // A leave undone within seconds leaves no gap behind.
        assertEquals(emptyList<Gap>(), Availability(endMs = 1_000L).cameBack(5_000L).away)
    }

    @Test
    fun timeAwaySurvivesEncodingAndCountsAgainstPace() {
        val map = mapOf("2" to Availability(
            startMs = 60_000L, endMs = 3_000_000L,
            away = listOf(Gap(600_000L, 900_000L), Gap(1_200_000L, 1_500_000L))
        ))
        assertEquals(map, AvailabilityCodec.decode(AvailabilityCodec.encode(map)))
        // The six-part format from before gaps still reads.
        assertEquals(mapOf("3" to Availability(joining = true)), AvailabilityCodec.decode("3:0::::1"))

        val member = CrewMember(
            "2", "Sam", 18, 16, listOf(TypeCount("1", "Standard", 5, 0)),
            away = listOf(Gap(600_000L, 1_200_000L), Gap(1_800_000L, 2_400_000L))
        )
        assertEquals(listOf(member), Crew.decode(Crew.encode(listOf(member))))
        assertEquals(hour - 20 * 60_000L, member.presentMs(hour))
    }

    @Test
    fun overlappingGapsAreOnlyCountedOnce() {
        val gaps = listOf(Gap(20L, 40L), Gap(0L, 10L), Gap(30L, 50L), Gap(60L, 60L))
        assertEquals(listOf(Gap(0L, 10L), Gap(20L, 50L)), gaps.normalized())
        assertEquals(60L, workedMs(0L, 100L, gaps))
    }

    @Test
    fun joiningLaterIsLeftOutUntilAnArrivalIsRecorded() {
        val resolved = Availability(joining = true).resolve(1_000L)
        assertEquals(NOT_HERE_MS, resolved.startMs)
        assertTrue(resolved.notHere)
        assertFalse(Availability(startMs = 5L).notHere)

        val map = mapOf("3" to Availability(joining = true))
        assertEquals(map, AvailabilityCodec.decode(AvailabilityCodec.encode(map)))
    }

    @Test
    fun aCrewMemberSurvivesItsDatabaseRow() {
        val member = CrewMember(
            "2", "Sam", 18, 16, listOf(TypeCount("1", "Standard", 5, 0)),
            startMs = 60_000L, endMs = 3_000_000L, away = listOf(Gap(600_000L, 1_200_000L))
        )
        val row = RunCrewRow.of(runId = "7", position = 1, member = member, personId = "2").copy(id = 40)
        assertEquals(member, row.toMember())

        // Someone deleted since keeps everything but the link, and gets a stand-in id.
        val gone = row.copy(personId = null).toMember()
        assertEquals(member.copy(personId = "~40"), gone)
        assertEquals("", Crew.encodeAway(emptyList()))
        assertEquals(emptyList<Gap>(), Crew.decodeAway("not json"))
    }
}
