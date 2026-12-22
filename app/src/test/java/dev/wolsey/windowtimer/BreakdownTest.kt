package dev.wolsey.windowtimer

import dev.wolsey.windowtimer.TestData.standard
import dev.wolsey.windowtimer.data.Breakdown
import dev.wolsey.windowtimer.data.TypeCount
import dev.wolsey.windowtimer.data.db.WindowType
import junit.framework.TestCase.assertEquals
import junit.framework.TestCase.assertTrue
import org.junit.Assert
import org.junit.Test

/** Window counts by type: storing them, reading older jobs, and totals. */
class BreakdownTest {

    @Test
    fun breakdownSurvivesEncodeAndDecode() {
        val counts = listOf(
            TypeCount("1", "Standard", 12, 10),
            TypeCount("2", "French", 3, 0)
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
        Assert.assertEquals(listOf(TypeCount("1", "Standard", 3, 2)), resolved)
    }

    @Test
    fun jobWithNoWindowsResolvesToNoRows() {
        Assert.assertTrue(Breakdown.resolve("", 0, 0, standard).isEmpty())
    }

    @Test
    fun totalsAddUpAcrossTypes() {
        val counts = listOf(TypeCount("1", "Standard", 12, 10), TypeCount("2", "French", 3, 4))
        Assert.assertEquals(15, Breakdown.totalInterior(counts))
        Assert.assertEquals(14, Breakdown.totalExterior(counts))
    }

    @Test
    fun convertingConstructionCountsMovesThemToStandardWithTheSameNumbers() {
        val standard = WindowType("Standard", 20, 20, true, id = "1")

        // Added to Standard's own count.
        val mixed = listOf(
            TypeCount("2", "Construction", 30, 20),
            TypeCount("1", "Standard", 4, 0)
        )
        assertEquals(
            listOf(TypeCount("1", "Standard", 34, 20)),
            Breakdown.convertType(mixed, "Construction", standard)
        )

        // No Standard row yet: one is created.
        assertEquals(
            listOf(TypeCount("1", "Standard", 30, 20)),
            Breakdown.convertType(listOf(TypeCount("2", "Construction", 30, 20)), "Construction", standard)
        )

        // Nothing to convert leaves it alone.
        val other = listOf(TypeCount("3", "French", 5, 5))
        assertEquals(other, Breakdown.convertType(other, "Construction", standard))
    }
}
