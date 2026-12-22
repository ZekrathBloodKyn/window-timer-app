package dev.wolsey.windowtimer

import dev.wolsey.windowtimer.TestData.crewRun
import dev.wolsey.windowtimer.TestData.day
import dev.wolsey.windowtimer.TestData.hour
import dev.wolsey.windowtimer.TestData.soloRun
import dev.wolsey.windowtimer.data.db.Visit
import dev.wolsey.windowtimer.data.summarize
import junit.framework.TestCase.assertEquals
import org.junit.Test
import java.time.ZoneOffset

/** The History summary: averages, paces and windows per day. */
class StatsTest {

    @Test
    fun summaryForEveryoneUsesCrewAndPerPersonPace() {
        val s = summarize(listOf(crewRun(), soloRun()), null, ownerId = "1")!!
        assertEquals(2, s.count)
        assertEquals(18.0, s.overallPace!!, 0.001)     // 36 windows in 2 h
        assertEquals(12.0, s.perPersonPace!!, 0.001)   // 3 person-hours
    }

    @Test
    fun summaryForOnePersonOnlyCountsTheirRunsAndWindows() {
        val sam = summarize(listOf(crewRun(), soloRun()), "2", ownerId = "1")!!
        assertEquals(1, sam.count)
        assertEquals(10.0, sam.overallPace!!, 0.001)

        // The solo run has no crew record, so it counts as the owner's.
        val me = summarize(listOf(crewRun(), soloRun()), "1", ownerId = "1")!!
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
        val s = summarize(runs, null, ownerId = "1", zone = ZoneOffset.UTC)!!
        assertEquals(2, s.workDays)                    // Tue and Wed had no runs
        assertEquals(24.0, s.windowsPerDay!!, 0.001)   // 48 windows over 2 days

        val sam = summarize(runs, "2", ownerId = "1", zone = ZoneOffset.UTC)!!
        assertEquals(1, sam.workDays)
        assertEquals(10.0, sam.windowsPerDay!!, 0.001)
    }

    @Test
    fun onSitePaceUsesVisitTimeAndCountsEachVisitOnce() {
        val twoHours = 2 * 3_600_000L
        val visit = Visit("A", arrivedAt = 0L, departedAt = twoHours, id = "5")
        val run = crewRun().copy(visitId = "5")

        // 24 windows over 2 hours on site
        val one = summarize(listOf(run), null, "1", mapOf("5" to visit))!!
        assertEquals(12.0, one.visitPace!!, 0.001)

        // Two runs in the same visit: 48 windows, and the 2 hours count once
        val two = summarize(listOf(run, run.copy(id = "2")), null, "1", mapOf("5" to visit))!!
        assertEquals(24.0, two.visitPace!!, 0.001)

        // One person's share: Sam did 10 of the 24
        val sam = summarize(listOf(run), "2", "1", mapOf("5" to visit))!!
        assertEquals(5.0, sam.visitPace!!, 0.001)
    }

    @Test
    fun sweepingVisitsAreLeftOutOfTheOnSitePace() {
        val twoHours = 2 * 3_600_000L
        val windows = Visit("A", arrivedAt = 0L, departedAt = twoHours, id = "5")
        val sweeping = Visit("B", arrivedAt = 0L, departedAt = 10 * twoHours, sweeping = true, id = "6")
        val run = crewRun().copy(visitId = "5")
        val swept = crewRun().copy(id = "2", visitId = "6")

        // Only the windows visit counts: 24 windows over its 2 hours.
        val s = summarize(listOf(run, swept), null, "1", mapOf("5" to windows, "6" to sweeping))!!
        assertEquals(12.0, s.visitPace!!, 0.001)
        // A sweeping visit alone gives no on-site pace.
        assertEquals(null, summarize(listOf(swept), null, "1", mapOf("6" to sweeping))!!.visitPace)
    }

    @Test
    fun onSitePaceIsMissingWithoutAFinishedVisit() {
        val open = Visit("A", arrivedAt = 0L, departedAt = null, id = "5")
        val run = crewRun().copy(visitId = "5")
        assertEquals(null, summarize(listOf(run), null, "1", mapOf("5" to open))!!.visitPace)
        assertEquals(null, summarize(listOf(run), null, "1")!!.visitPace)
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
}
