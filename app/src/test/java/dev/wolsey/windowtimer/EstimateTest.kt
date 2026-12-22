package dev.wolsey.windowtimer

import dev.wolsey.windowtimer.TestData.hour
import dev.wolsey.windowtimer.TestData.types
import dev.wolsey.windowtimer.data.TypeCount
import dev.wolsey.windowtimer.data.db.WindowType
import dev.wolsey.windowtimer.timer.IntervalPlan
import dev.wolsey.windowtimer.timer.buildMarks
import dev.wolsey.windowtimer.timer.formatClock
import dev.wolsey.windowtimer.timer.formatCountdown
import dev.wolsey.windowtimer.timer.formatWindows
import dev.wolsey.windowtimer.timer.interiorMillis
import dev.wolsey.windowtimer.timer.markAlertText
import dev.wolsey.windowtimer.timer.markMillis
import dev.wolsey.windowtimer.timer.nextStopwatchAlert
import dev.wolsey.windowtimer.timer.soundStage
import dev.wolsey.windowtimer.timer.totalMillis
import dev.wolsey.windowtimer.timer.windowsAtMarks
import dev.wolsey.windowtimer.timer.windowsText
import junit.framework.TestCase.assertEquals
import org.junit.Assert
import org.junit.Test

/** Estimates from window counts, the alert marks and the clock formats. */
class EstimateTest {

    @Test
    fun standardInteriorWindowsTakeOneHourPer24() {
        val counts = listOf(TypeCount("1", "Standard", interior = 24, exterior = 0))
        Assert.assertEquals(3_600_000L, totalMillis(counts, types))
    }

    @Test
    fun typesAreAddedAtTheirOwnPace() {
        val counts = listOf(
            TypeCount("1", "Standard", interior = 24, exterior = 0),  // 1 hour
            TypeCount("2", "French", interior = 0, exterior = 11)     // 1 hour
        )
        Assert.assertEquals(7_200_000L, totalMillis(counts, types))
    }

    @Test
    fun deletedTypeIsTimedAtTheStandardPace() {
        val counts = listOf(TypeCount("99", "Gone", interior = 22, exterior = 0))
        Assert.assertEquals(3_300_000L, totalMillis(counts, types))   // 22 / 24 hour
    }

    @Test
    fun noWindowsMeansNoTime() {
        Assert.assertEquals(0L, totalMillis(emptyList(), types))
    }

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
        val standard = WindowType("Standard", 24, 22, true, "1")
        val types = listOf(standard)

        val both = listOf(TypeCount("1", "Standard", 24, 22))
        assertEquals(hour, interiorMillis(both, types, emptyList()))
        assertEquals(2 * hour, totalMillis(both, types, emptyList()))

        assertEquals(0L, interiorMillis(listOf(TypeCount("1", "Standard", 0, 22)), types, emptyList()))
        val interiorOnly = listOf(TypeCount("1", "Standard", 12, 0))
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
    fun stopwatchAlertsLandOnEveryMultipleOfTheInterval() {
        val every = 15 * 60_000L
        assertEquals(every, nextStopwatchAlert(0L, every))
        assertEquals(every, nextStopwatchAlert(every - 1, every))
        // Right on an alert (or just after), the next one is a full interval away.
        assertEquals(2 * every, nextStopwatchAlert(every, every))
        assertEquals(2 * every, nextStopwatchAlert(every + 200, every))
        assertEquals(5 * every, nextStopwatchAlert(4 * every + 1, every))
    }

    @Test
    fun marksShowTheirShareOfAllTheWindows() {
        val marks = buildMarks(4 * hour, 2 * hour, IntervalPlan(count = 4))
        // 12 interior and 8 exterior: a quarter of the 20 at each mark.
        assertEquals(listOf(5.0, 10.0, 15.0, 20.0), windowsAtMarks(marks, 12, 8))
    }

    @Test
    fun marksKeepDecimals() {
        val quarters = buildMarks(hour, 0L, IntervalPlan(count = 4))
        assertEquals(listOf(2.5, 5.0, 7.5, 10.0), windowsAtMarks(quarters, 10, 0))
        val thirds = windowsAtMarks(buildMarks(hour, 0L, IntervalPlan(count = 3)), 10, 0)
        assertEquals(10.0 / 3, thirds[0], 1e-9)
        assertEquals(20.0 / 3, thirds[1], 1e-9)
        assertEquals(10.0, thirds[2], 1e-9)
    }

    @Test
    fun separateGroupsCountOnlyTheirOwnKind() {
        val plan = IntervalPlan(separate = true, interiorCount = 4, exteriorCount = 2)
        val marks = buildMarks(3 * hour, 2 * hour, plan)
        // Interior first: 12 interior in quarters, then 8 exterior in halves.
        assertEquals(listOf(3.0, 6.0, 9.0, 12.0, 4.0, 8.0), windowsAtMarks(marks, 12, 8))
        val exteriorFirst = buildMarks(3 * hour, 2 * hour, plan.copy(interiorFirst = false))
        assertEquals(listOf(4.0, 8.0, 3.0, 6.0, 9.0, 12.0), windowsAtMarks(exteriorFirst, 12, 8))
    }

    @Test
    fun windowCountsShowUpToTwoDecimals() {
        assertEquals("5", formatWindows(5.0))
        assertEquals("2.5", formatWindows(2.5))
        assertEquals("3.33", formatWindows(10.0 / 3))
        assertEquals("6.67", formatWindows(20.0 / 3))
        assertEquals("2.68", formatWindows(2.675))
        assertEquals("10", formatWindows(10.0))
        assertEquals("0", formatWindows(0.0))
    }

    @Test
    fun windowsTextUsesTheRightNoun() {
        assertEquals("1 window", windowsText(1.0))
        assertEquals("2.5 windows", windowsText(2.5))
        assertEquals("1.25 windows", windowsText(1.25))
        assertEquals("1 window", windowsText(1.001))
    }

    @Test
    fun markAlertTextAddsWindowsWhenThereAreAny() {
        val mark = buildMarks(hour, 0L, IntervalPlan(count = 4))[1]
        assertEquals("50% of estimated time · 10 windows", markAlertText(mark, 10.0))
        assertEquals("50% of estimated time · 2.33 windows", markAlertText(mark, 7.0 / 3))
        assertEquals("50% of estimated time", markAlertText(mark, 0.0))
        assertEquals("50% of estimated time", markAlertText(mark, null))
    }
}
