package dev.wolsey.windowtimer

import dev.wolsey.windowtimer.data.db.GeoPlace
import dev.wolsey.windowtimer.data.db.Job
import dev.wolsey.windowtimer.ui.route.PlanState
import dev.wolsey.windowtimer.ui.route.moveStop
import dev.wolsey.windowtimer.ui.route.routeUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/** What the Route screen shows. */
class RouteStateTest {
    private fun job(name: String, address: String = "$name St", id: String) =
        Job(name = name, interior = 1, exterior = 0, savedAt = 0L, address = address, id = id)

    private val a = job("A", id = "1")
    private val b = job("B", id = "2")
    private val c = job("C", id = "3")
    private val noAddress = job("D", address = "", id = "4")
    private val jobs = listOf(a, b, c, noAddress)

    private fun state(route: List<String>, places: List<GeoPlace> = emptyList(), search: String = "") =
        routeUiState(route, jobs, places, "Shop Rd", search, true, true, PlanState())

    @Test
    fun staleNamesStayInTheRouteButArentStops() {
        val s = state(listOf("a", "Gone", "C"))
        assertEquals(listOf(a, c), s.stops)
        assertEquals(listOf(0, 2), s.stopIndices)
    }

    @Test
    fun onlyJobsWithAnAddressNotOnTheRouteCanBeAdded() {
        val s = state(listOf("A"), search = " b ")
        assertEquals(listOf(b, c), s.available)
        assertEquals(listOf(b), s.shownAvailable)
        assertEquals(listOf(noAddress), s.withoutAddress)
    }

    @Test
    fun movingAStopSkipsOverStaleNames() {
        // Moving C (position 2) up puts it where A (position 0) is.
        assertEquals(listOf("C", "A", "Gone"), listOf("A", "Gone", "C").moveStop(2, 0))
    }

    @Test
    fun mapsGoesToASpotYouSetYourself() {
        val places = listOf(
            GeoPlace("a st", 1.0, 2.0, manual = true),
            GeoPlace("b st", 3.0, 4.0, label = "found")
        )
        val s = state(listOf("A", "B"), places)
        assertEquals("1.0,2.0", s.navTarget(a.address))
        assertEquals("B St", s.navTarget(b.address))
    }

    @Test
    fun reorderingTheStopsDoesntChangeWhatAPlanDependsOn() {
        assertEquals(state(listOf("A", "B")).planKey, state(listOf("B", "A")).planKey)
        assertNotEquals(state(listOf("A", "B")).planKey, state(listOf("A", "C")).planKey)
    }
}
