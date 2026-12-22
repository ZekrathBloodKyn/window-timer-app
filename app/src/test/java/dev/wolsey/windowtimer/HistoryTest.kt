package dev.wolsey.windowtimer

import dev.wolsey.windowtimer.TestData.day
import dev.wolsey.windowtimer.TestData.soloRun
import dev.wolsey.windowtimer.TestData.types
import dev.wolsey.windowtimer.data.Breakdown
import dev.wolsey.windowtimer.data.Crew
import dev.wolsey.windowtimer.data.CrewMember
import dev.wolsey.windowtimer.data.TypeCount
import dev.wolsey.windowtimer.data.db.Run
import dev.wolsey.windowtimer.data.db.Visit
import dev.wolsey.windowtimer.data.db.VisitPerson
import dev.wolsey.windowtimer.data.db.WindowType
import dev.wolsey.windowtimer.data.visitPeopleFromRuns
import dev.wolsey.windowtimer.ui.history.HistoryEntry
import dev.wolsey.windowtimer.ui.history.TimeFramePreset
import dev.wolsey.windowtimer.ui.history.buildEntries
import dev.wolsey.windowtimer.ui.history.filterSummary
import dev.wolsey.windowtimer.ui.history.matchesPerson
import dev.wolsey.windowtimer.ui.history.matchesTypes
import dev.wolsey.windowtimer.ui.history.narrowed
import dev.wolsey.windowtimer.ui.history.runTypes
import dev.wolsey.windowtimer.ui.history.timeRangeFor
import dev.wolsey.windowtimer.ui.history.visitText
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.time.DayOfWeek
import java.time.ZoneOffset
import junit.framework.TestCase.assertEquals
import org.junit.Test

/** History entries, grouping visits, and the filters. */
class HistoryTest {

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
                crew = listOf(CrewMember(2L, "Sam", 24, 22, listOf(TypeCount(1L, "Standard", 5, 5))))),
            null
        )
        // Saved before visits recorded people: counts as the owner's.
        val oldVisit = HistoryEntry.VisitEntry(Visit(jobName = "Old", arrivedAt = 0L))
        val pairVisit = HistoryEntry.VisitEntry(
            Visit(jobName = "Pair", arrivedAt = 0L, people = Visit.peopleOf(listOf(2L, 3L)))
        )

        fun shown(personId: Long?) = listOf(solo, crewed, oldVisit, pairVisit)
            .filter { it.matchesPerson(personId, ownerId) }
            .map { it.jobName }
        assertEquals(listOf("Solo", "Crew", "Old", "Pair"), shown(null))
        assertEquals(listOf("Solo", "Old"), shown(ownerId))
        assertEquals(listOf("Crew", "Pair"), shown(2L))
        assertEquals(listOf("Pair"), shown(3L))
        assertEquals(emptyList<String>(), shown(4L))
        // Someone since deleted is kept without a link: not counted as anyone, nor as the owner.
        val gone = Visit(jobName = "", arrivedAt = 0L, people = listOf(VisitPerson(2L, "Sam"), VisitPerson(null, "Old")))
        assertEquals(listOf(2L), gone.personIdsOr(ownerId))
        assertEquals(emptyList<Long>(), gone.copy(people = listOf(VisitPerson(null, "Old"))).personIdsOr(ownerId))
        assertEquals(listOf(ownerId), gone.copy(people = emptyList()).personIdsOr(ownerId))
    }

    @Test
    fun visitPeopleComeFromEveryoneWhoWorkedItsRuns() {
        val ownerId = 1L
        fun member(id: Long) = CrewMember(id, "P$id", 24, 22, listOf(TypeCount(1L, "Standard", 1, 1)))
        fun run(startedAt: Long, vararg ids: Long) = Run(
            jobName = "Job", startedAt = startedAt, plannedMs = 0L, actualMs = 60_000L,
            interior = 1, exterior = 1,
            crew = ids.map { member(it) }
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
            crew = crew.map { CrewMember(it, "P$it", 24, 22, listOf(TypeCount(1L, "Standard", 5, 5))) }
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

    @Test
    fun aSweepingVisitSaysSoInHistory() {
        val format = SimpleDateFormat("h:mm a", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        val visit = Visit(jobName = "A", arrivedAt = 9 * 3_600_000L, departedAt = 10 * 3_600_000L, sweeping = true)
        assertEquals("Sweeping · On site 9:00 AM – 10:00 AM (1:00:00)", visitText(visit, format))
        assertEquals("Sweeping · Arrived 9:00 AM · still on site", visitText(visit.copy(departedAt = null), format))
        assertEquals("On site 9:00 AM – 10:00 AM (1:00:00)", visitText(visit.copy(sweeping = false), format))
    }
}
