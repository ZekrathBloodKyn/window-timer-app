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
        val standard = WindowType("Standard", 20, 25, isStandard = true, id = "1")
        val french = WindowType("French", 8, 10, id = "2")
        val types = listOf(standard, french)

        val mixed = Run(
            jobName = "A", startedAt = 0L, plannedMs = 0L, actualMs = 3_600_000L,
            interior = 13, exterior = 0, plannedInterior = 15,
            breakdown = Breakdown.encode(
                listOf(
                    TypeCount("1", "Standard", 10, 0),
                    TypeCount("2", "French", 3, 0),
                    TypeCount("3", "Skylight", 0, 0)   // planned but none done
                )
            )
        )
        val legacy = soloRun()   // no breakdown: all Standard
        val gone = Run(
            jobName = "C", startedAt = 0L, plannedMs = 0L, actualMs = 3_600_000L,
            interior = 4, exterior = 0,
            breakdown = Breakdown.encode(listOf(TypeCount("9", "Arched", 4, 0)))
        )

        assertEquals(
            listOf("1" to "Standard", "2" to "French", "9" to "Arched"),
            runTypes(listOf(mixed, legacy, gone), types)
        )

        fun shown(vararg typeIds: String) = listOf(mixed, legacy, gone)
            .filter { HistoryEntry.RunEntry(it, null).matchesTypes(typeIds.toSet(), standard) }
            .map { it.jobName }
        assertEquals(listOf("A", "B", "C"), shown())
        assertEquals(listOf("A", "B"), shown("1"))
        assertEquals(listOf("A"), shown("2"))
        assertEquals(emptyList<String>(), shown("3"))
        assertEquals(listOf("A", "C"), shown("2", "9"))   // any of the chosen types
        assertEquals(listOf("A", "B", "C"), shown("1", "9"))

        val visitOnly = HistoryEntry.VisitEntry(Visit(jobName = "V", arrivedAt = 0L))
        assertEquals(true, visitOnly.matchesTypes(emptySet(), standard))
        assertEquals(false, visitOnly.matchesTypes(setOf("1"), standard))
    }

    @Test
    fun personFilterMatchesRunCrewsAndVisitPeople() {
        val ownerId = "1"
        // No crew saved: the run counts as the owner's.
        val solo = HistoryEntry.RunEntry(
            Run(jobName = "Solo", startedAt = 0L, plannedMs = 0L, actualMs = 60_000L,
                interior = 5, exterior = 5),
            null
        )
        val crewed = HistoryEntry.RunEntry(
            Run(jobName = "Crew", startedAt = 0L, plannedMs = 0L, actualMs = 60_000L,
                interior = 5, exterior = 5,
                crew = listOf(CrewMember("2", "Sam", 24, 22, listOf(TypeCount("1", "Standard", 5, 5))))),
            null
        )
        // Saved before visits recorded people: counts as the owner's.
        val oldVisit = HistoryEntry.VisitEntry(Visit(jobName = "Old", arrivedAt = 0L))
        val pairVisit = HistoryEntry.VisitEntry(
            Visit(jobName = "Pair", arrivedAt = 0L, people = Visit.peopleOf(listOf("2", "3")))
        )

        fun shown(personId: String?) = listOf(solo, crewed, oldVisit, pairVisit)
            .filter { it.matchesPerson(personId, ownerId) }
            .map { it.jobName }
        assertEquals(listOf("Solo", "Crew", "Old", "Pair"), shown(null))
        assertEquals(listOf("Solo", "Old"), shown(ownerId))
        assertEquals(listOf("Crew", "Pair"), shown("2"))
        assertEquals(listOf("Pair"), shown("3"))
        assertEquals(emptyList<String>(), shown("4"))
        // Someone since deleted is kept without a link: not counted as anyone, nor as the owner.
        val gone = Visit(jobName = "", arrivedAt = 0L, people = listOf(VisitPerson("2", "Sam"), VisitPerson(null, "Old")))
        assertEquals(listOf("2"), gone.personIdsOr(ownerId))
        assertEquals(emptyList<String>(), gone.copy(people = listOf(VisitPerson(null, "Old"))).personIdsOr(ownerId))
        assertEquals(listOf(ownerId), gone.copy(people = emptyList()).personIdsOr(ownerId))
    }

    @Test
    fun visitPeopleComeFromEveryoneWhoWorkedItsRuns() {
        val ownerId = "1"
        fun member(id: String) = CrewMember(id, "P$id", 24, 22, listOf(TypeCount("1", "Standard", 1, 1)))
        fun run(startedAt: Long, vararg ids: String) = Run(
            jobName = "Job", startedAt = startedAt, plannedMs = 0L, actualMs = 60_000L,
            interior = 1, exterior = 1,
            crew = ids.map { member(it) }
        )

        // One run: exactly its crew.
        assertEquals(listOf("2", "3"), visitPeopleFromRuns(listOf(run(0L, "2", "3")), ownerId))
        // Several runs: everyone who worked any of them, once, in the order the runs started.
        assertEquals(
            listOf("1", "2", "3"),
            visitPeopleFromRuns(listOf(run(200L, "3", "2"), run(100L, "1", "2")), ownerId)
        )
        // A run with no crew saved counts as the owner's.
        assertEquals(listOf(ownerId), visitPeopleFromRuns(listOf(run(0L)), ownerId))
        assertEquals(emptyList<String>(), visitPeopleFromRuns(emptyList(), ownerId))
    }

    @Test
    fun visitsWithSeveralRunsBecomeOneEntry() {
        fun run(id: String, visitId: String?, startedAt: Long) = Run(
            jobName = "Job", startedAt = startedAt, plannedMs = 0L, actualMs = 60_000L,
            interior = 1, exterior = 1, visitId = visitId, id = id
        )
        val multi = Visit(jobName = "Job", arrivedAt = 100L, id = "1")
        val single = Visit(jobName = "Job", arrivedAt = 500L, id = "2")
        val empty = Visit(jobName = "Job", arrivedAt = 900L, id = "3")
        val runs = listOf(
            run("10", "1", 300L), run("11", "1", 200L),  // two runs on visit 1
            run("12", "2", 600L),                      // the only run on visit 2
            run("13", null, 700L),                    // no visit
            run("14", "99", 800L)                      // its visit is gone
        )

        val entries = buildEntries(runs, listOf(multi, single, empty))
        assertEquals(listOf(900L, 800L, 700L, 600L, 100L), entries.map { it.sortTime })
        val grouped = entries.filterIsInstance<HistoryEntry.MultiRunVisitEntry>().single()
        assertEquals("1", grouped.visit.id)
        assertEquals(listOf("11", "10"), grouped.runs.map { it.id })  // oldest first
        val runEntries = entries.filterIsInstance<HistoryEntry.RunEntry>()
        assertEquals(listOf("14", "13", "12"), runEntries.map { it.run.id })
        assertEquals(single, runEntries.single { it.run.id == "12" }.visit)
        assertEquals(listOf("3"), entries.filterIsInstance<HistoryEntry.VisitEntry>().map { it.visit.id })
    }

    @Test
    fun filtersKeepOnlyTheMatchingRunsOfAVisit() {
        val ownerId = "1"
        fun run(id: String, vararg crew: String) = Run(
            jobName = "Job", startedAt = id.toLong(), plannedMs = 0L, actualMs = 60_000L,
            interior = 5, exterior = 5, visitId = "1", id = id,
            crew = crew.map { CrewMember(it, "P$it", 24, 22, listOf(TypeCount("1", "Standard", 5, 5))) }
        )
        val entry = HistoryEntry.MultiRunVisitEntry(
            Visit(jobName = "Job", arrivedAt = 0L, id = "1"),
            listOf(run("1"), run("2", "2"), run("3", "1", "2"))
        )

        fun shownIds(personId: String?) = (entry.narrowed(emptySet(), null, personId, ownerId)
                as HistoryEntry.MultiRunVisitEntry?)?.runs?.map { it.id }
        assertEquals(listOf("1", "2", "3"), shownIds(null))
        assertEquals(listOf("1", "3"), shownIds(ownerId))  // a run with no crew is the owner's
        assertEquals(listOf("2", "3"), shownIds("2"))
        assertEquals(null, shownIds("5"))                 // nobody matches: hidden
        // Narrowing never loses the full list the card counts from.
        assertEquals(3, (entry.narrowed(emptySet(), null, "2", ownerId)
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
