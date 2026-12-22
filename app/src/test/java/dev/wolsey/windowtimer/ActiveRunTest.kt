package dev.wolsey.windowtimer

import dev.wolsey.windowtimer.timer.IntervalGroup
import dev.wolsey.windowtimer.timer.Mark
import dev.wolsey.windowtimer.timer.ServiceSnapshot
import dev.wolsey.windowtimer.ui.timer.CountRow
import dev.wolsey.windowtimer.ui.timer.RunInputs
import junit.framework.TestCase.assertEquals
import junit.framework.TestCase.assertNull
import org.junit.Test

/** Saving a run in progress so it can be picked back up after Android kills the app. */
class ActiveRunTest {

    private val snapshot = ServiceSnapshot(
        jobName = "Smith House",
        plannedBreakdown = "[{\"typeId\":1}]",
        interior = 20,
        exterior = 18,
        startedAt = 1_700_000_000_000L,
        totalMs = 7_200_000L,
        marks = listOf(
            Mark(1_800_000L, "25%", 0, IntervalGroup.ALL),
            Mark(3_600_000L, "Interior done", 3, IntervalGroup.INTERIOR)
        ),
        firedCount = 1,
        stopwatch = false,
        stopwatchEveryMs = 0L,
        paused = false,
        pausedElapsedMs = 0L,
        startRealtime = 50_000L,
        zeroWallMs = 1_700_000_000_000L,
        bootCount = 12
    )

    @Test
    fun serviceSnapshotReadsBackWhatWasSaved() {
        assertEquals(snapshot, ServiceSnapshot.decode(snapshot.encode()))
        assertEquals(
            snapshot.copy(stopwatch = true, marks = emptyList(), paused = true, pausedElapsedMs = 9L),
            ServiceSnapshot.decode(
                snapshot.copy(stopwatch = true, marks = emptyList(), paused = true, pausedElapsedMs = 9L)
                    .encode()
            )
        )
    }

    @Test
    fun unreadableSnapshotsAreIgnored() {
        assertNull(ServiceSnapshot.decode(null))
        assertNull(ServiceSnapshot.decode(""))
        assertNull(ServiceSnapshot.decode("not json"))
        assertNull(ServiceSnapshot.decode("{\"jobName\":\"x\"}"))
        // A mark group this version doesn't know.
        assertNull(ServiceSnapshot.decode(snapshot.encode().replace("INTERIOR", "SIDEWAYS")))
    }

    @Test
    fun elapsedKeepsCountingWhileTheAppWasGone() {
        // Same boot: the exact clock, 10 minutes on.
        assertEquals(600_000L, snapshot.elapsedAt(650_000L, 0L, nowBootCount = 12))
        // Phone restarted: the realtime clock started over, so go by the wall clock.
        assertEquals(
            900_000L,
            snapshot.elapsedAt(1_000L, snapshot.zeroWallMs + 900_000L, nowBootCount = 13)
        )
        // Boot count can't be read: the wall clock again.
        assertEquals(
            5_000L,
            snapshot.elapsedAt(999_999L, snapshot.zeroWallMs + 5_000L, nowBootCount = -1)
        )
        // Wall clock set back before the run: never negative.
        assertEquals(0L, snapshot.elapsedAt(1_000L, snapshot.zeroWallMs - 60_000L, nowBootCount = 13))
        // Paused: stays where it stopped, however long ago.
        assertEquals(
            123_000L,
            snapshot.copy(paused = true, pausedElapsedMs = 123_000L)
                .elapsedAt(99_999_999L, snapshot.zeroWallMs + 99_999_999L, nowBootCount = 12)
        )
    }

    @Test
    fun runInputsReadBackWhatWasSaved() {
        val inputs = RunInputs(
            jobName = "Smith House",
            address = "12 Oak St",
            rows = listOf(CountRow("1", "Standard", "20", "18"), CountRow("2", "French", "", "4")),
            crewIds = listOf("1", "3"),
            availability = "3:600000-",
            unknownIds = "3"
        )
        assertEquals(inputs, RunInputs.decode(inputs.encode()))
        assertNull(RunInputs.decode(null))
        assertNull(RunInputs.decode("{}"))
    }
}
