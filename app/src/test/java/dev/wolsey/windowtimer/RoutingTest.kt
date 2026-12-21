package dev.wolsey.windowtimer

import dev.wolsey.windowtimer.data.routing.RouteOptimizer
import dev.wolsey.windowtimer.data.routing.parseCoordinates
import junit.framework.TestCase.assertEquals
import org.junit.Test
import kotlin.math.abs

/** Ordering stops and reading coordinates. */
class RoutingTest {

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
}
