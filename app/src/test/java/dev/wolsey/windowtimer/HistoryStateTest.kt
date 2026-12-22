package dev.wolsey.windowtimer

import dev.wolsey.windowtimer.TestData.me
import dev.wolsey.windowtimer.TestData.sam
import dev.wolsey.windowtimer.TestData.soloRun
import dev.wolsey.windowtimer.TestData.types
import dev.wolsey.windowtimer.data.CrewMember
import dev.wolsey.windowtimer.data.db.Visit
import dev.wolsey.windowtimer.data.db.VisitPerson
import dev.wolsey.windowtimer.ui.history.HistoryData
import dev.wolsey.windowtimer.ui.history.HistoryFilterState
import dev.wolsey.windowtimer.ui.history.TimeFramePreset
import dev.wolsey.windowtimer.ui.history.historyUiState
import dev.wolsey.windowtimer.ui.history.shownRuns
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What History shows, worked out from its filters and what's saved. */
class HistoryStateTest {
    private val allTime = HistoryFilterState(preset = TimeFramePreset.ALL)
    private val runA = soloRun().copy(jobName = "A", id = "1")
    private val runB = soloRun().copy(jobName = "B", id = "2")
    private val data = HistoryData(runs = listOf(runA, runB), people = listOf(me), types = types)

    @Test
    fun withOnePersonThereIsNoPersonFilter() {
        assertNull(historyUiState(allTime.copy(personId = sam.id), data, 0L).activePerson)
    }

    @Test
    fun withACrewItStartsOnTheOwnerAndFallsBackFromSomeoneDeleted() {
        val crew = data.copy(people = listOf(me, sam))
        assertEquals(me, historyUiState(allTime, crew, 0L).activePerson)
        assertEquals(sam, historyUiState(allTime.copy(personId = sam.id), crew, 0L).activePerson)
        assertEquals(me, historyUiState(allTime.copy(personId = "99"), crew, 0L).activePerson)
        assertNull(
            historyUiState(allTime.copy(personId = HistoryFilterState.EVERYONE), crew, 0L).activePerson
        )
    }

    @Test
    fun someoneDeletedStillShowsByTheirSavedName() {
        val s = historyUiState(allTime, data.copy(people = listOf(me, sam)), 0L)
        val visit = Visit(
            jobName = "A", arrivedAt = 0L,
            people = listOf(VisitPerson(sam.id, "Sam then"), VisitPerson(null, "Old"), VisitPerson(null, ""))
        )
        assertEquals(listOf(sam.name, "Old"), s.visitNames(visit))
        assertEquals(listOf(me.name), s.visitNames(visit.copy(people = emptyList())))

        val old = CrewMember("~5", "Old", 20, 20)
        val run = soloRun().copy(crew = listOf(CrewMember(sam.id, "Sam then", 20, 20), old))
        assertEquals(listOf(sam.name, "Old"), s.runNames(listOf(run)))
    }

    @Test
    fun aChosenJobThatsGoneDropsOutAndNoneLeftMeansAll() {
        val s = historyUiState(allTime.copy(jobs = listOf("a", "Gone")), data, 0L)
        assertEquals(listOf("A"), s.activeJobs)
        assertEquals(listOf(runA), s.shown.flatMap { it.shownRuns })

        val none = historyUiState(allTime.copy(jobs = listOf("Gone")), data, 0L)
        assertEquals(emptyList<String>(), none.activeJobs)
        assertEquals(2, none.shown.size)
    }

    @Test
    fun visitWindowsAddUpOverItsRuns() {
        val visit = Visit(jobName = "A", arrivedAt = 0L, id = "5")
        val s = historyUiState(
            allTime,
            data.copy(
                runs = listOf(runA.copy(visitId = "5"), runB.copy(jobName = "A", visitId = "5")),
                visits = listOf(visit)
            ),
            0L
        )
        assertEquals(mapOf("5" to 24), s.visitWindowTotals)
    }
}
