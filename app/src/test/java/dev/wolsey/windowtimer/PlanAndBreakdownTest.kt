package dev.wolsey.windowtimer

import dev.wolsey.windowtimer.data.Breakdown
import dev.wolsey.windowtimer.data.Crew
import dev.wolsey.windowtimer.data.CrewMember
import dev.wolsey.windowtimer.data.Gap
import dev.wolsey.windowtimer.data.normalized
import dev.wolsey.windowtimer.data.workedMs
import dev.wolsey.windowtimer.data.db.Person
import dev.wolsey.windowtimer.data.TypeCount
import dev.wolsey.windowtimer.data.TypePace
import dev.wolsey.windowtimer.data.TypePaces
import dev.wolsey.windowtimer.data.db.Run
import dev.wolsey.windowtimer.data.db.Visit
import dev.wolsey.windowtimer.data.db.WindowType
import dev.wolsey.windowtimer.data.paceFor
import dev.wolsey.windowtimer.data.routing.RouteOptimizer
import dev.wolsey.windowtimer.data.routing.parseCoordinates
import dev.wolsey.windowtimer.data.summarize
import dev.wolsey.windowtimer.data.visitPeopleFromRuns
import dev.wolsey.windowtimer.timer.Availability
import dev.wolsey.windowtimer.timer.AvailabilityCodec
import dev.wolsey.windowtimer.timer.IntervalPlan
import dev.wolsey.windowtimer.timer.NOT_HERE_MS
import dev.wolsey.windowtimer.timer.buildMarks
import dev.wolsey.windowtimer.timer.formatClock
import dev.wolsey.windowtimer.timer.formatCountdown
import dev.wolsey.windowtimer.timer.interiorMillis
import dev.wolsey.windowtimer.timer.markMillis
import dev.wolsey.windowtimer.timer.nextStopwatchAlert
import dev.wolsey.windowtimer.timer.soundStage
import dev.wolsey.windowtimer.timer.totalMillis
import dev.wolsey.windowtimer.ui.history.HistoryEntry
import dev.wolsey.windowtimer.ui.history.TimeFramePreset
import dev.wolsey.windowtimer.ui.history.buildEntries
import dev.wolsey.windowtimer.ui.history.filterSummary
import dev.wolsey.windowtimer.ui.history.narrowed
import dev.wolsey.windowtimer.ui.history.matchesPerson
import dev.wolsey.windowtimer.ui.history.matchesTypes
import dev.wolsey.windowtimer.ui.history.runTypes
import dev.wolsey.windowtimer.ui.history.timeRangeFor
import junit.framework.TestCase.assertEquals
import junit.framework.TestCase.assertFalse
import junit.framework.TestCase.assertTrue
import org.junit.Assert
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.math.abs

class PlanAndBreakdownTest {

    private val standard = WindowType(
        name = "Standard", interiorPace = 24, exteriorPace = 22, isStandard = true, id = 1
    )
    private val french = WindowType(
        name = "French", interiorPace = 12, exteriorPace = 11, id = 2
    )
    private val types = listOf(standard, french)

    // ---- Estimate ----------------------------------------------------------

    @Test
    fun standardInteriorWindowsTakeOneHourPer24() {
        val counts = listOf(TypeCount(1, "Standard", interior = 24, exterior = 0))
        Assert.assertEquals(3_600_000L, totalMillis(counts, types))
    }

    @Test
    fun typesAreAddedAtTheirOwnPace() {
        val counts = listOf(
            TypeCount(1, "Standard", interior = 24, exterior = 0),  // 1 hour
            TypeCount(2, "French", interior = 0, exterior = 11)     // 1 hour
        )
        Assert.assertEquals(7_200_000L, totalMillis(counts, types))
    }

    @Test
    fun deletedTypeIsTimedAtTheStandardPace() {
        val counts = listOf(TypeCount(99, "Gone", interior = 22, exterior = 0))
        Assert.assertEquals(3_300_000L, totalMillis(counts, types))   // 22 / 24 hour
    }

    @Test
    fun noWindowsMeansNoTime() {
        Assert.assertEquals(0L, totalMillis(emptyList(), types))
    }

    // ---- Quarter marks and clocks -----------------------------------------

    @Test
    fun quarterMarksAreWholeSeconds() {
        Assert.assertEquals(900_000L, markMillis(3_600_000L, 0.25))
        Assert.assertEquals(250_000L, markMillis(1_001_000L, 0.25))   // 250.25 s rounds to 250 s
    }

    @Test
    fun formatClockShowsMinutesThenHours() {
        Assert.assertEquals("1:05", formatClock(65_000))
        Assert.assertEquals("1:01:01", formatClock(3_661_000))
        Assert.assertEquals("0:00", formatClock(-5_000))
    }

    @Test
    fun formatCountdownRoundsUp() {
        Assert.assertEquals("0:01", formatCountdown(1))
        Assert.assertEquals("0:00", formatCountdown(0))
        Assert.assertEquals("1:01", formatCountdown(61_000))
    }

    // ---- Breakdown ---------------------------------------------------------

    @Test
    fun breakdownSurvivesEncodeAndDecode() {
        val counts = listOf(
            TypeCount(1, "Standard", 12, 10),
            TypeCount(2, "French", 3, 0)
        )
        Assert.assertEquals(counts, Breakdown.decode(Breakdown.encode(counts)))
    }

    @Test
    fun badOrEmptyBreakdownDecodesToNothing() {
        Assert.assertTrue(Breakdown.decode("").isEmpty())
        Assert.assertTrue(Breakdown.decode("not json").isEmpty())
    }

    @Test
    fun olderJobsWithoutBreakdownCountAsStandard() {
        val resolved = Breakdown.resolve("", interior = 3, exterior = 2, standard = standard)
        Assert.assertEquals(listOf(TypeCount(1, "Standard", 3, 2)), resolved)
    }

    @Test
    fun jobWithNoWindowsResolvesToNoRows() {
        Assert.assertTrue(Breakdown.resolve("", 0, 0, standard).isEmpty())
    }

    @Test
    fun totalsAddUpAcrossTypes() {
        val counts = listOf(TypeCount(1, "Standard", 12, 10), TypeCount(2, "French", 3, 4))
        Assert.assertEquals(15, Breakdown.totalInterior(counts))
        Assert.assertEquals(14, Breakdown.totalExterior(counts))
    }

    // ---- Crew estimate ------------------------------------------------------

    private val me = Person(name = "Me", interiorPace = 24, exteriorPace = 22, isOwner = true, id = 1)
    private val sam = Person(name = "Sam", interiorPace = 18, exteriorPace = 16, id = 2)

    @Test
    fun soloAtStandardPaceMatchesThePlainEstimate() {
        val counts = listOf(TypeCount(1, "Standard", interior = 24, exterior = 0))
        assertEquals(3_600_000L, totalMillis(counts, types, listOf(me)))
    }

    @Test
    fun twoPeopleShareTheWork() {
        // 24 windows at 24 + 18 = 42 per hour = 0.5714 h, which is 2057 s
        val counts = listOf(TypeCount(1, "Standard", interior = 24, exterior = 0))
        assertEquals(2_057_000L, totalMillis(counts, types, listOf(me, sam)))
    }

    @Test
    fun otherTypesScaleFromStandard() {
        // French is half the Standard pace, so the crew does 42 * 0.5 = 21 per hour
        val counts = listOf(TypeCount(2, "French", interior = 21, exterior = 0))
        assertEquals(3_600_000L, totalMillis(counts, types, listOf(me, sam)))
    }

    @Test
    fun aFasterPersonSpeedsUpTheJob() {
        val fast = me.copy(interiorPace = 48)
        val counts = listOf(TypeCount(1, "Standard", interior = 24, exterior = 0))
        assertEquals(1_800_000L, totalMillis(counts, types, listOf(fast)))
    }

    @Test
    fun emptyCrewFallsBackToTypePaces() {
        val counts = listOf(TypeCount(1, "Standard", interior = 24, exterior = 0))
        assertEquals(3_600_000L, totalMillis(counts, types, emptyList()))
    }

    @Test
    fun splitFollowsPaceAndKeepsTheTotals() {
        val planned = listOf(TypeCount(1, "Standard", interior = 24, exterior = 10))
        val split = Crew.split(planned, listOf(me, sam))
        // 24 at 24:18 is 13.7 and 10.3, so the leftover goes to the larger fraction
        assertEquals(listOf(14, 10), split.map { it[0].interior })
        assertEquals(10, split.sumOf { it[0].exterior })
    }

    @Test
    fun crewSurvivesEncodeAndDecode() {
        val members = listOf(
            CrewMember(1, "Me", 24, 22, listOf(TypeCount(1, "Standard", 14, 6))),
            CrewMember(2, "Sam", 18, 16, listOf(TypeCount(1, "Standard", 10, 4)))
        )
        assertEquals(members, Crew.decode(Crew.encode(members)))
    }

    @Test
    fun crewTotalsAddUpByType() {
        val members = listOf(
            CrewMember(1, "Me", 24, 22, listOf(TypeCount(1, "Standard", 14, 6))),
            CrewMember(
                2, "Sam", 18, 16,
                listOf(TypeCount(1, "Standard", 10, 4), TypeCount(2, "French", 3, 0))
            )
        )
        assertEquals(
            listOf(TypeCount(1, "Standard", 24, 10), TypeCount(2, "French", 3, 0)),
            Crew.totals(members)
        )
    }

    @Test
    fun personPaceUsesSavedPaceElseScalesFromStandard() {
        val standard = WindowType("Standard", 24, 22, true, 1)
        val french = WindowType("French", 12, 11, false, 2)
        val sam = Person("Sam", 18, 16, false, 2)

        // Nothing saved: 18 * 12/24 = 9
        assertEquals(9.0, sam.paceFor(french, true, standard), 0.001)

        // Interior saved at 10; exterior still scales: 16 * 11/22 = 8
        val custom = sam.copy(typePaces = TypePaces.encode(mapOf(2L to TypePace(10, null))))
        assertEquals(10.0, custom.paceFor(french, true, standard), 0.001)
        assertEquals(8.0, custom.paceFor(french, false, standard), 0.001)
        // Standard always uses their own Standard pace
        assertEquals(18.0, custom.paceFor(standard, true, standard), 0.001)
    }

    @Test
    fun estimateUsesAPersonsSavedTypePace() {
        val standard = WindowType("Standard", 24, 22, true, 1)
        val french = WindowType("French", 12, 11, false, 2)
        val sam = Person("Sam", 18, 16, false, 2).copy(typePaces = TypePaces.encode(mapOf(2L to TypePace(10, null))))
        // 12 interior French at 10/hr is 1.2 hours
        assertEquals(
            4_320_000L,
            totalMillis(listOf(TypeCount(2, "French", 12, 0)), listOf(standard, french), listOf(sam))
        )
    }

    private fun crewRun(): Run {
        val members = listOf(
            CrewMember(1, "Me", 24, 22, listOf(TypeCount(1, "Standard", 14, 0))),
            CrewMember(2, "Sam", 18, 16, listOf(TypeCount(1, "Standard", 10, 0)))
        )
        return Run(
            jobName = "A", startedAt = 0L, plannedMs = 3_600_000L, actualMs = 3_600_000L,
            interior = 24, exterior = 0, crew = Crew.encode(members)
        )
    }

    private fun soloRun() = Run(
        jobName = "B", startedAt = 0L, plannedMs = 3_600_000L, actualMs = 3_600_000L,
        interior = 12, exterior = 0
    )

    @Test
    fun summaryForEveryoneUsesCrewAndPerPersonPace() {
        val s = summarize(listOf(crewRun(), soloRun()), null, ownerId = 1)!!
        assertEquals(2, s.count)
        assertEquals(18.0, s.overallPace!!, 0.001)     // 36 windows in 2 h
        assertEquals(12.0, s.perPersonPace!!, 0.001)   // 3 person-hours
    }

    @Test
    fun summaryForOnePersonOnlyCountsTheirRunsAndWindows() {
        val sam = summarize(listOf(crewRun(), soloRun()), 2L, ownerId = 1)!!
        assertEquals(1, sam.count)
        assertEquals(10.0, sam.overallPace!!, 0.001)

        // The solo run has no crew record, so it counts as the owner's.
        val me = summarize(listOf(crewRun(), soloRun()), 1L, ownerId = 1)!!
        assertEquals(2, me.count)
        assertEquals(13.0, me.overallPace!!, 0.001)    // 26 windows in 2 h
    }

    @Test
    fun windowsPerDayOnlyCountsDaysWithRuns() {
        val monday = day(2026, 11, 9)
        val runs = listOf(
            crewRun().copy(startedAt = monday + 9 * 3_600_000L),   // 24 windows
            soloRun().copy(startedAt = monday + 14 * 3_600_000L),  // 12, same day
            soloRun().copy(startedAt = day(2026, 11, 12) + 3_600_000L)  // 12, Thursday
        )
        val s = summarize(runs, null, ownerId = 1, zone = ZoneOffset.UTC)!!
        assertEquals(2, s.workDays)                    // Tue and Wed had no runs
        assertEquals(24.0, s.windowsPerDay!!, 0.001)   // 48 windows over 2 days

        val sam = summarize(runs, 2L, ownerId = 1, zone = ZoneOffset.UTC)!!
        assertEquals(1, sam.workDays)
        assertEquals(10.0, sam.windowsPerDay!!, 0.001)
    }

    @Test
    fun typeFilterKeepsOnlyRunsThatDidThatType() {
        val standard = WindowType("Standard", 20, 25, isStandard = true, id = 1)
        val french = WindowType("French", 8, 10, id = 2)
        val types = listOf(standard, french)

        val mixed = Run(
            jobName = "A", startedAt = 0L, plannedMs = 0L, actualMs = 3_600_000L,
            interior = 13, exterior = 0, plannedInterior = 15,
            breakdown = Breakdown.encode(
                listOf(
                    TypeCount(1, "Standard", 10, 0),
                    TypeCount(2, "French", 3, 0),
                    TypeCount(3, "Skylight", 0, 0)   // planned but none done
                )
            )
        )
        val legacy = soloRun()   // no breakdown: all Standard
        val gone = Run(
            jobName = "C", startedAt = 0L, plannedMs = 0L, actualMs = 3_600_000L,
            interior = 4, exterior = 0,
            breakdown = Breakdown.encode(listOf(TypeCount(9, "Arched", 4, 0)))
        )

        assertEquals(
            listOf(1L to "Standard", 2L to "French", 9L to "Arched"),
            runTypes(listOf(mixed, legacy, gone), types)
        )

        fun shown(vararg typeIds: Long) = listOf(mixed, legacy, gone)
            .filter { HistoryEntry.RunEntry(it, null).matchesTypes(typeIds.toSet(), standard) }
            .map { it.jobName }
        assertEquals(listOf("A", "B", "C"), shown())
        assertEquals(listOf("A", "B"), shown(1L))
        assertEquals(listOf("A"), shown(2L))
        assertEquals(emptyList<String>(), shown(3L))
        assertEquals(listOf("A", "C"), shown(2L, 9L))   // any of the chosen types
        assertEquals(listOf("A", "B", "C"), shown(1L, 9L))

        val visitOnly = HistoryEntry.VisitEntry(Visit(jobName = "V", arrivedAt = 0L))
        assertEquals(true, visitOnly.matchesTypes(emptySet(), standard))
        assertEquals(false, visitOnly.matchesTypes(setOf(1L), standard))
    }

    @Test
    fun personFilterMatchesRunCrewsAndVisitPeople() {
        val ownerId = 1L
        // No crew saved: the run counts as the owner's.
        val solo = HistoryEntry.RunEntry(
            Run(jobName = "Solo", startedAt = 0L, plannedMs = 0L, actualMs = 60_000L,
                interior = 5, exterior = 5),
            null
        )
        val crewed = HistoryEntry.RunEntry(
            Run(jobName = "Crew", startedAt = 0L, plannedMs = 0L, actualMs = 60_000L,
                interior = 5, exterior = 5,
                crew = Crew.encode(listOf(CrewMember(2L, "Sam", 24, 22, listOf(TypeCount(1L, "Standard", 5, 5)))))),
            null
        )
        // Saved before visits recorded people: counts as the owner's.
        val oldVisit = HistoryEntry.VisitEntry(Visit(jobName = "Old", arrivedAt = 0L))
        val pairVisit = HistoryEntry.VisitEntry(
            Visit(jobName = "Pair", arrivedAt = 0L, people = Visit.encodePeople(listOf(2L, 3L)))
        )

        fun shown(personId: Long?) = listOf(solo, crewed, oldVisit, pairVisit)
            .filter { it.matchesPerson(personId, ownerId) }
            .map { it.jobName }
        assertEquals(listOf("Solo", "Crew", "Old", "Pair"), shown(null))
        assertEquals(listOf("Solo", "Old"), shown(ownerId))
        assertEquals(listOf("Crew", "Pair"), shown(2L))
        assertEquals(listOf("Pair"), shown(3L))
        assertEquals(emptyList<String>(), shown(4L))
        assertEquals(listOf(2L, 3L), Visit(jobName = "", arrivedAt = 0L, people = "2,3,x").personIds)
    }

    @Test
    fun visitPeopleComeFromEveryoneWhoWorkedItsRuns() {
        val ownerId = 1L
        fun member(id: Long) = CrewMember(id, "P$id", 24, 22, listOf(TypeCount(1L, "Standard", 1, 1)))
        fun run(startedAt: Long, vararg ids: Long) = Run(
            jobName = "Job", startedAt = startedAt, plannedMs = 0L, actualMs = 60_000L,
            interior = 1, exterior = 1,
            crew = if (ids.isEmpty()) "" else Crew.encode(ids.map { member(it) })
        )

        // One run: exactly its crew.
        assertEquals(listOf(2L, 3L), visitPeopleFromRuns(listOf(run(0L, 2L, 3L)), ownerId))
        // Several runs: everyone who worked any of them, once, in the order the runs started.
        assertEquals(
            listOf(1L, 2L, 3L),
            visitPeopleFromRuns(listOf(run(200L, 3L, 2L), run(100L, 1L, 2L)), ownerId)
        )
        // A run with no crew saved counts as the owner's.
        assertEquals(listOf(ownerId), visitPeopleFromRuns(listOf(run(0L)), ownerId))
        assertEquals(emptyList<Long>(), visitPeopleFromRuns(emptyList(), ownerId))
    }

    @Test
    fun visitsWithSeveralRunsBecomeOneEntry() {
        fun run(id: Long, visitId: Long?, startedAt: Long) = Run(
            jobName = "Job", startedAt = startedAt, plannedMs = 0L, actualMs = 60_000L,
            interior = 1, exterior = 1, visitId = visitId, id = id
        )
        val multi = Visit(jobName = "Job", arrivedAt = 100L, id = 1L)
        val single = Visit(jobName = "Job", arrivedAt = 500L, id = 2L)
        val empty = Visit(jobName = "Job", arrivedAt = 900L, id = 3L)
        val runs = listOf(
            run(10L, 1L, 300L), run(11L, 1L, 200L),  // two runs on visit 1
            run(12L, 2L, 600L),                      // the only run on visit 2
            run(13L, null, 700L),                    // no visit
            run(14L, 99L, 800L)                      // its visit is gone
        )

        val entries = buildEntries(runs, listOf(multi, single, empty))
        assertEquals(listOf(900L, 800L, 700L, 600L, 100L), entries.map { it.sortTime })
        val grouped = entries.filterIsInstance<HistoryEntry.MultiRunVisitEntry>().single()
        assertEquals(1L, grouped.visit.id)
        assertEquals(listOf(11L, 10L), grouped.runs.map { it.id })  // oldest first
        val runEntries = entries.filterIsInstance<HistoryEntry.RunEntry>()
        assertEquals(listOf(14L, 13L, 12L), runEntries.map { it.run.id })
        assertEquals(single, runEntries.single { it.run.id == 12L }.visit)
        assertEquals(listOf(3L), entries.filterIsInstance<HistoryEntry.VisitEntry>().map { it.visit.id })
    }

    @Test
    fun filtersKeepOnlyTheMatchingRunsOfAVisit() {
        val ownerId = 1L
        fun run(id: Long, vararg crew: Long) = Run(
            jobName = "Job", startedAt = id, plannedMs = 0L, actualMs = 60_000L,
            interior = 5, exterior = 5, visitId = 1L, id = id,
            crew = if (crew.isEmpty()) "" else Crew.encode(crew.map {
                CrewMember(it, "P$it", 24, 22, listOf(TypeCount(1L, "Standard", 5, 5)))
            })
        )
        val entry = HistoryEntry.MultiRunVisitEntry(
            Visit(jobName = "Job", arrivedAt = 0L, id = 1L),
            listOf(run(1L), run(2L, 2L), run(3L, 1L, 2L))
        )

        fun shownIds(personId: Long?) = (entry.narrowed(emptySet(), null, personId, ownerId)
                as HistoryEntry.MultiRunVisitEntry?)?.runs?.map { it.id }
        assertEquals(listOf(1L, 2L, 3L), shownIds(null))
        assertEquals(listOf(1L, 3L), shownIds(ownerId))  // a run with no crew is the owner's
        assertEquals(listOf(2L, 3L), shownIds(2L))
        assertEquals(null, shownIds(5L))                 // nobody matches: hidden
        // Narrowing never loses the full list the card counts from.
        assertEquals(3, (entry.narrowed(emptySet(), null, 2L, ownerId)
                as HistoryEntry.MultiRunVisitEntry).allRuns.size)
    }

    @Test
    fun foldedFiltersSayWhatTheyAreSetTo() {
        assertEquals("Last 30 days", filterSummary("Last 30 days", null, emptyList(), emptyList()))
        assertEquals(
            "This week · Sam · Smith House · Standard",
            filterSummary("This week", "Sam", listOf("Smith House"), listOf("Standard"))
        )
        assertEquals(
            "All time · 3 jobs · 2 types",
            filterSummary("All time", null, listOf("A", "B", "C"), listOf("X", "Y"))
        )
        assertEquals("Today · Unnamed job", filterSummary("Today", null, listOf(""), emptyList()))
    }

    @Suppress("SameParameterValue")
    private fun day(y: Int, m: Int, d: Int) =
        LocalDate.of(y, m, d).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

    @Test
    fun timeRangesCoverTheRightDays() {
        val now = day(2026, 11, 10) + 12 * 3_600_000L   // Tuesday noon
        fun range(p: TimeFramePreset, first: DayOfWeek = DayOfWeek.SUNDAY) =
            timeRangeFor(p, now, now, now, ZoneOffset.UTC, first)!!

        assertEquals(null, timeRangeFor(TimeFramePreset.ALL, now, now, now, ZoneOffset.UTC))
        assertEquals(day(2026, 11, 10), range(TimeFramePreset.TODAY).startMillis)
        assertEquals(day(2026, 11, 11), range(TimeFramePreset.TODAY).endMillis)
        assertEquals(day(2026, 11, 8), range(TimeFramePreset.WEEK).startMillis)
        assertEquals(day(2026, 11, 9), range(TimeFramePreset.WEEK, DayOfWeek.MONDAY).startMillis)
        assertEquals(day(2026, 11, 1), range(TimeFramePreset.MONTH).startMillis)
        assertEquals(day(2026, 12, 1), range(TimeFramePreset.MONTH).endMillis)
        assertEquals(day(2026, 10, 12), range(TimeFramePreset.LAST_30).startMillis)
        assertEquals(day(2026, 1, 1), range(TimeFramePreset.YEAR).startMillis)
    }

    @Test
    fun customRangeIncludesBothEndDaysInEitherOrder() {
        val a = day(2026, 11, 3)
        val b = day(2026, 11, 5)
        val r = timeRangeFor(TimeFramePreset.CUSTOM, b, a, a, ZoneOffset.UTC)!!
        assertEquals(a, r.startMillis)
        assertEquals(day(2026, 11, 6), r.endMillis)
        assertEquals(true, (b + 5 * 3_600_000L) in r)
        assertEquals(false, day(2026, 11, 6) in r)
    }

    /** A shop at 0 and stops on a line at the given positions (stop 1 is positions[0], ...). */
    private fun lineMatrix(vararg positions: Double): Array<DoubleArray> {
        val at = doubleArrayOf(0.0) + positions
        return Array(at.size) { i -> DoubleArray(at.size) { j -> abs(at[i] - at[j]) } }
    }

    @Test
    fun optimizerVisitsStopsInTheShortestOrder() {
        val d = lineMatrix(3.0, 1.0, 2.0)          // stop 1 at 3, stop 2 at 1, stop 3 at 2
        assertEquals(listOf(2, 3, 1), RouteOptimizer.order(d, returnToStart = false))
        assertEquals(listOf(2, 3, 1), RouteOptimizer.order(d, returnToStart = true))
        assertEquals(3.0, RouteOptimizer.cost(d, listOf(2, 3, 1), false), 0.001)
        assertEquals(6.0, RouteOptimizer.cost(d, listOf(2, 3, 1), true), 0.001)
    }

    @Test
    fun optimizerHandlesNoStopsAndOneStop() {
        assertEquals(emptyList<Int>(), RouteOptimizer.order(arrayOf(doubleArrayOf(0.0)), true))
        assertEquals(listOf(1), RouteOptimizer.order(lineMatrix(4.0), true))
    }

    @Test
    fun optimizerStillFindsAGoodRouteWithManyStops() {
        // 14 stops is past the exact solver, so this exercises the approximate one.
        val positions = (1..14).map { it.toDouble() }.shuffled(java.util.Random(7)).toDoubleArray()
        val d = lineMatrix(*positions)
        val order = RouteOptimizer.order(d, returnToStart = true)
        assertEquals(14, order.toSet().size)
        assertEquals(28.0, RouteOptimizer.cost(d, order, true), 0.001)
    }

    @Test
    fun coordinatesAreReadFromTheFormatMapsCopies() {
        val point = parseCoordinates("40.1149, -111.6549")!!
        assertEquals(40.1149, point.lat, 0.00001)
        assertEquals(-111.6549, point.lng, 0.00001)

        val spaced = parseCoordinates("(40.1149 -111.6549)")!!
        assertEquals(-111.6549, spaced.lng, 0.00001)
    }

    @Test
    fun badCoordinatesAreRejected() {
        assertEquals(null, parseCoordinates("95, 10"))       // latitude out of range
        assertEquals(null, parseCoordinates("40, 200"))      // longitude out of range
        assertEquals(null, parseCoordinates("Spanish Fork"))
    }

    @Test
    fun onSitePaceUsesVisitTimeAndCountsEachVisitOnce() {
        val twoHours = 2 * 3_600_000L
        val visit = Visit("A", arrivedAt = 0L, departedAt = twoHours, id = 5)
        val run = crewRun().copy(visitId = 5)

        // 24 windows over 2 hours on site
        val one = summarize(listOf(run), null, 1, mapOf(5L to visit))!!
        assertEquals(12.0, one.visitPace!!, 0.001)

        // Two runs in the same visit: 48 windows, and the 2 hours count once
        val two = summarize(listOf(run, run.copy(id = 2)), null, 1, mapOf(5L to visit))!!
        assertEquals(24.0, two.visitPace!!, 0.001)

        // One person's share: Sam did 10 of the 24
        val sam = summarize(listOf(run), 2L, 1, mapOf(5L to visit))!!
        assertEquals(5.0, sam.visitPace!!, 0.001)
    }

    @Test
    fun onSitePaceIsMissingWithoutAFinishedVisit() {
        val open = Visit("A", arrivedAt = 0L, departedAt = null, id = 5)
        val run = crewRun().copy(visitId = 5)
        assertEquals(null, summarize(listOf(run), null, 1, mapOf(5L to open))!!.visitPace)
        assertEquals(null, summarize(listOf(run), null, 1)!!.visitPace)
    }

    private val hour = 3_600_000L

    @Test
    fun defaultIntervalsAreTheQuarters() {
        val marks = buildMarks(hour, 0L, IntervalPlan())
        assertEquals(listOf(900_000L, 1_800_000L, 2_700_000L, hour), marks.map { it.timeMs })
        assertEquals(listOf("25%", "50%", "75%", "100%"), marks.map { it.label })
        assertEquals(listOf(0, 1, 2, 3), marks.map { it.sound })
    }

    @Test
    fun soundStagesSpreadAcrossEarlyMiddleAndLate() {
        assertEquals(listOf(0, 0, 0, 1, 1, 1, 2, 2, 2, 3), (1..10).map { soundStage(it, 10) })
        assertEquals(listOf(3), (1..1).map { soundStage(it, 1) })
        assertEquals(listOf(0, 3), (1..2).map { soundStage(it, 2) })
    }

    @Test
    fun anyNumberOfIntervalsIsEvenlySpaced() {
        val marks = buildMarks(hour, 0L, IntervalPlan(count = 6))
        assertEquals(6, marks.size)
        assertEquals(hour, marks.last().timeMs)
        assertEquals(600_000L, marks[0].timeMs)
        assertEquals(1_200_000L, marks[1].timeMs)
    }

    @Test
    fun separateGroupsRunOneAfterTheOther() {
        val plan = IntervalPlan(separate = true, interiorCount = 2, exteriorCount = 4)
        val marks = buildMarks(3 * hour, hour, plan)   // 1 h interior, 2 h exterior

        assertEquals(
            listOf("Interior 50%", "Interior 100%", "Exterior 25%", "Exterior 50%", "Exterior 75%", "Exterior 100%"),
            marks.map { it.label }
        )
        assertEquals(
            listOf(1_800_000L, hour, hour + 1_800_000L, 2 * hour, 2 * hour + 1_800_000L, 3 * hour),
            marks.map { it.timeMs }
        )
        assertEquals(4, marks[1].sound)          // end of the first part: "part complete"
        assertEquals(3, marks.last().sound)      // end of the job: final
    }

    @Test
    fun exteriorCanGoFirst() {
        val plan = IntervalPlan(separate = true, interiorCount = 1, exteriorCount = 1, interiorFirst = false)
        val marks = buildMarks(3 * hour, hour, plan)
        assertEquals(listOf("Exterior 100%", "Interior 100%"), marks.map { it.label })
        assertEquals(listOf(2 * hour, 3 * hour), marks.map { it.timeMs })
    }

    @Test
    fun separateWithOneKindUsesThatKindsCountAndNoPrefix() {
        val plan = IntervalPlan(count = 4, separate = true, interiorCount = 2, exteriorCount = 5)
        val exteriorOnly = buildMarks(hour, 0L, plan)
        assertEquals(5, exteriorOnly.size)
        assertEquals("20%", exteriorOnly.first().label)
        val interiorOnly = buildMarks(hour, hour, plan)
        assertEquals(2, interiorOnly.size)
    }

    @Test
    fun interiorMillisSplitsTheEstimateAndAddsBackUp() {
        val standard = WindowType("Standard", 24, 22, true, 1)
        val types = listOf(standard)

        val both = listOf(TypeCount(1, "Standard", 24, 22))
        assertEquals(hour, interiorMillis(both, types, emptyList()))
        assertEquals(2 * hour, totalMillis(both, types, emptyList()))

        assertEquals(0L, interiorMillis(listOf(TypeCount(1, "Standard", 0, 22)), types, emptyList()))
        val interiorOnly = listOf(TypeCount(1, "Standard", 12, 0))
        assertEquals(totalMillis(interiorOnly, types, emptyList()), interiorMillis(interiorOnly, types, emptyList()))
    }

    @Test
    fun onlyTheFirstPartGetsThePartCompleteSound() {
        val plan = IntervalPlan(separate = true, interiorCount = 3, exteriorCount = 3)
        val marks = buildMarks(2 * hour, hour, plan)
        assertEquals(listOf(0, 1, 4, 0, 1, 3), marks.map { it.sound })

        // One kind only: that's the end of the job, so no part complete sound.
        val single = buildMarks(hour, hour, plan)
        assertEquals(3, single.last().sound)
    }

    @Test
    fun stopwatchRunsStayOutOfEstimateAveragesButCountForPace() {
        val timed = soloRun()                                          // 1 h estimate, 1 h actual, 12 windows
        val stopwatch = soloRun().copy(plannedMs = 0L, actualMs = 2 * hour)

        val s = summarize(listOf(timed, stopwatch))!!
        assertEquals(2, s.count)
        assertEquals(1, s.fullRunCount)
        assertEquals(hour, s.avgPlannedMs)
        assertEquals(0L, s.avgDiffMs)
        assertEquals(8.0, s.overallPace!!, 0.001)    // 24 windows over 3 hours
    }

    @Test
    fun stopwatchAlertsLandOnEveryMultipleOfTheInterval() {
        val every = 15 * 60_000L
        assertEquals(every, nextStopwatchAlert(0L, every))
        assertEquals(every, nextStopwatchAlert(every - 1, every))
        // Right on an alert (or just after), the next one is a full interval away.
        assertEquals(2 * every, nextStopwatchAlert(every, every))
        assertEquals(2 * every, nextStopwatchAlert(every + 200, every))
        assertEquals(5 * every, nextStopwatchAlert(4 * every + 1, every))
    }

    private val pairA = Person("A", 24, 22, true, 1)
    private val pairB = Person("B", 24, 22, false, 2)
    private val standardOnly = listOf(WindowType("Standard", 24, 22, true, 1))

    @Test
    fun aLateStartLengthensTheEstimate() {
        val counts = listOf(TypeCount(1, "Standard", 48, 0))      // 1 hour for the pair together
        val crew = listOf(pairA, pairB)
        assertEquals(hour, totalMillis(counts, standardOnly, crew))

        // B starts after 30 min: half speed for 30 min (15 min of work), then 45 min more
        val late = mapOf(2L to Availability(startMs = 30 * 60_000L))
        assertEquals(4_500_000L, totalMillis(counts, standardOnly, crew, late))
    }

    @Test
    fun leavingEarlyLengthensTheEstimate() {
        val counts = listOf(TypeCount(1, "Standard", 48, 0))
        val early = mapOf(2L to Availability(endMs = 30 * 60_000L))
        // 30 min together (30 min of work), then A alone does the other 30 min of work in 60
        assertEquals(5_400_000L, totalMillis(counts, standardOnly, listOf(pairA, pairB), early))
    }

    @Test
    fun interiorTimeFollowsWhoIsThere() {
        val counts = listOf(TypeCount(1, "Standard", 24, 22))     // 0.5 h interior + 0.5 h exterior
        val early = mapOf(2L to Availability(endMs = 15 * 60_000L))
        val crew = listOf(pairA, pairB)
        assertEquals(6_300_000L, totalMillis(counts, standardOnly, crew, early))
        assertEquals(2_700_000L, interiorMillis(counts, standardOnly, crew, early))
    }

    @Test
    fun availabilityAndCrewMembersSurviveEncoding() {
        val map = mapOf(
            2L to Availability(startMs = 1_800_000L),
            3L to Availability(endMs = 600_000L)
        )
        assertEquals(map, AvailabilityCodec.decode(AvailabilityCodec.encode(map)))
        assertEquals(emptyMap<Long, Availability>(), AvailabilityCodec.decode(""))

        val members = listOf(
            CrewMember(1, "Me", 24, 22, listOf(TypeCount(1, "Standard", 14, 0))),
            CrewMember(2, "Sam", 18, 16, listOf(TypeCount(1, "Standard", 5, 0)), 600_000L, 2_400_000L)
        )
        assertEquals(members, Crew.decode(Crew.encode(members)))
        assertEquals(1_800_000L, members[1].presentMs(hour))
        assertEquals(hour, members[0].presentMs(hour))
    }

    @Test
    fun splitFollowsTimePresent() {
        val planned = listOf(TypeCount(1, "Standard", 30, 0))
        val split = Crew.split(planned, listOf(pairA, pairB), mapOf(1L to 2 * hour, 2L to hour))
        assertEquals(listOf(20, 10), split.map { it[0].interior })
    }

    @Test
    fun personalPaceUsesTheTimeTheyWereThere() {
        val members = listOf(
            CrewMember(1, "Me", 24, 22, listOf(TypeCount(1, "Standard", 20, 0))),
            CrewMember(2, "Sam", 18, 16, listOf(TypeCount(1, "Standard", 5, 0)), 0L, hour / 2)
        )
        val run = Run(
            jobName = "A", startedAt = 0L, plannedMs = hour, actualMs = hour,
            interior = 25, exterior = 0, crew = Crew.encode(members)
        )
        // Sam did 5 windows in the 30 minutes they were there: 10 an hour
        assertEquals(10.0, summarize(listOf(run), 2L, 1)!!.overallPace!!, 0.001)
        // The crew pace stays windows over the run: 25 in an hour
        assertEquals(25.0, summarize(listOf(run), null, 1)!!.overallPace!!, 0.001)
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
        val map = mapOf(2L to Availability(startAt = 1_700_000_000_000L, endAt = 1_700_003_600_000L))
        assertEquals(map, AvailabilityCodec.decode(AvailabilityCodec.encode(map)))

        // The earlier three-part format still reads.
        assertEquals(
            mapOf(2L to Availability(startMs = 1_800_000L, endMs = null)),
            AvailabilityCodec.decode("2:1800000:")
        )
    }

    @Test
    fun steppingAwayAndComingBackLengthensTheEstimate() {
        val counts = listOf(TypeCount(1, "Standard", 48, 0))      // 1 hour for the pair together
        val crew = listOf(pairA, pairB)
        // B is out from 10 to 40 min: A does 15 min of work alone in that half hour, so it
        // takes 15 min longer than with both there throughout.
        val once = mapOf(2L to Availability(away = listOf(Gap(10 * 60_000L, 40 * 60_000L))))
        assertEquals(hour + 15 * 60_000L, totalMillis(counts, standardOnly, crew, once))

        // Two 10-minute absences cost the same as one 20-minute one.
        val twice = mapOf(2L to Availability(away = listOf(
            Gap(5 * 60_000L, 15 * 60_000L), Gap(25 * 60_000L, 35 * 60_000L)
        )))
        val single = mapOf(2L to Availability(away = listOf(Gap(5 * 60_000L, 25 * 60_000L))))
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
        val map = mapOf(2L to Availability(
            startMs = 60_000L, endMs = 3_000_000L,
            away = listOf(Gap(600_000L, 900_000L), Gap(1_200_000L, 1_500_000L))
        ))
        assertEquals(map, AvailabilityCodec.decode(AvailabilityCodec.encode(map)))
        // The six-part format from before gaps still reads.
        assertEquals(mapOf(3L to Availability(joining = true)), AvailabilityCodec.decode("3:0::::1"))

        val member = CrewMember(
            2, "Sam", 18, 16, listOf(TypeCount(1, "Standard", 5, 0)),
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

        val map = mapOf(3L to Availability(joining = true))
        assertEquals(map, AvailabilityCodec.decode(AvailabilityCodec.encode(map)))
    }

    @Test
    fun convertingConstructionCountsMovesThemToStandardWithTheSameNumbers() {
        val standard = WindowType("Standard", 20, 20, true, id = 1)

        // Added to Standard's own count.
        val mixed = listOf(
            TypeCount(2, "Construction", 30, 20),
            TypeCount(1, "Standard", 4, 0)
        )
        assertEquals(
            listOf(TypeCount(1, "Standard", 34, 20)),
            Breakdown.convertType(mixed, "Construction", standard)
        )

        // No Standard row yet: one is created.
        assertEquals(
            listOf(TypeCount(1, "Standard", 30, 20)),
            Breakdown.convertType(listOf(TypeCount(2, "Construction", 30, 20)), "Construction", standard)
        )

        // Nothing to convert leaves it alone.
        val other = listOf(TypeCount(3, "French", 5, 5))
        assertEquals(other, Breakdown.convertType(other, "Construction", standard))
    }
}