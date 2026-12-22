package dev.wolsey.windowtimer

import dev.wolsey.windowtimer.TestData.hour
import dev.wolsey.windowtimer.TestData.me
import dev.wolsey.windowtimer.TestData.sam
import dev.wolsey.windowtimer.TestData.standard
import dev.wolsey.windowtimer.TestData.types
import dev.wolsey.windowtimer.data.db.Job
import dev.wolsey.windowtimer.timer.Availability
import dev.wolsey.windowtimer.timer.AvailabilityCodec
import dev.wolsey.windowtimer.timer.IntervalPlan
import dev.wolsey.windowtimer.timer.Mark
import dev.wolsey.windowtimer.timer.IntervalGroup
import dev.wolsey.windowtimer.timer.buildMarks
import dev.wolsey.windowtimer.timer.totalMillis
import dev.wolsey.windowtimer.ui.timer.CountRow
import dev.wolsey.windowtimer.ui.timer.ServiceState
import dev.wolsey.windowtimer.ui.timer.TimerData
import dev.wolsey.windowtimer.ui.timer.TimerInputs
import dev.wolsey.windowtimer.ui.timer.timerUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the Timer screen shows, worked out from what's entered, the service and what's saved. */
class TimerStateTest {
    private val plan = IntervalPlan(count = 4)
    private val data = TimerData(types = types, people = listOf(me, sam))

    private fun inputs(
        interior: String = "", crew: List<String> = listOf(me.id), name: String = "",
        availability: String = "", unknown: String = "", stopwatch: Boolean = false
    ) = TimerInputs().let {
        it.copy(
            run = it.run.copy(
                jobName = name,
                rows = listOf(CountRow(standard.id, standard.name, interior = interior)),
                crewIds = crew,
                availability = availability,
                unknownIds = unknown
            ),
            stopwatchMode = stopwatch
        )
    }

    @Test
    fun beforeAStartTheEstimateAndMarksComeFromWhatsEntered() {
        val s = timerUiState(inputs(interior = "24"), ServiceState(), data, 0L, plan)

        // Me does 24 standard interior windows an hour.
        assertEquals(hour, s.total)
        assertEquals(24, s.interiorCount)
        assertTrue(s.canStart)
        assertFalse(s.isStopwatch)
        assertEquals(buildMarks(hour, hour, plan), s.marks)
        assertEquals(listOf(6.0, 12.0, 18.0, 24.0), s.windows)
    }

    @Test
    fun nothingEnteredCantStartUnlessItsAStopwatch() {
        assertFalse(timerUiState(inputs(), ServiceState(), data, 0L, plan).canStart)
        val stopwatch = timerUiState(inputs(stopwatch = true), ServiceState(), data, 0L, plan)
        assertTrue(stopwatch.canStart)
        assertTrue(stopwatch.isStopwatch)
    }

    @Test
    fun whileRunningTheServicesTimingWins() {
        val marks = listOf(Mark(30 * 60_000L, "100%", 3, IntervalGroup.ALL))
        val service = ServiceState(running = true, totalMs = 30 * 60_000L, marks = marks, stopwatch = false)

        // What's entered would give an hour, but the service is timing 30 minutes.
        val s = timerUiState(inputs(interior = "24", stopwatch = true), service, data, 0L, plan)

        assertEquals(30 * 60_000L, s.total)
        assertEquals(marks, s.marks)
        assertFalse(s.isStopwatch)
        assertEquals(listOf(24.0), s.windows)
    }

    @Test
    fun theCrewIsOnlyPeopleWhoStillExist() {
        // 99 was deleted, so its times are dropped. Sam arrives half an hour in.
        val times = AvailabilityCodec.encode(
            mapOf(sam.id to Availability(startMs = 30 * 60_000L), "99" to Availability(startMs = 60_000L))
        )
        val s = timerUiState(
            inputs(interior = "42", crew = listOf(me.id, sam.id, "99"), availability = times),
            ServiceState(), data, 0L, plan
        )

        assertEquals(listOf(me, sam), s.crew)
        assertEquals(setOf(sam.id), s.presence.keys)
        assertEquals(totalMillis(s.counts, types, listOf(me, sam), s.offsets), s.total)
    }

    @Test
    fun unknownTimesAreReadFromTheirText() {
        val s = timerUiState(inputs(unknown = "b2,,b5"), ServiceState(), data, 0L, plan)
        assertEquals(setOf("b2", "b5"), s.unknownIds)
    }

    @Test
    fun aSavedJobMatchesItsNameIgnoringCaseAndSpaces() {
        val job = Job(name = "Smith House", interior = 1, exterior = 0, savedAt = 0L, id = "7")
        val withJob = data.copy(jobs = listOf(job))

        assertEquals(job, timerUiState(inputs(name = " smith house "), ServiceState(), withJob, 0L, plan).existingJob)
        assertNull(timerUiState(inputs(name = "Smith"), ServiceState(), withJob, 0L, plan).existingJob)
    }
}
