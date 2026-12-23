package dev.wolsey.windowtimer.ui.route

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import dev.wolsey.windowtimer.data.RoutingSettings
import dev.wolsey.windowtimer.data.ShopSettings
import dev.wolsey.windowtimer.data.db.GeoPlace
import dev.wolsey.windowtimer.data.db.Job
import dev.wolsey.windowtimer.data.routing.RoutePlanner
import dev.wolsey.windowtimer.data.routing.RoutingException
import dev.wolsey.windowtimer.data.routing.parseCoordinates
import dev.wolsey.windowtimer.data.store.GeoStore
import dev.wolsey.windowtimer.data.store.JobStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The Route screen's stops, their order and the plan. It belongs to the screen's visit; the
 * route and search are kept over rotation and if Android kills the app.
 */
class RouteViewModel(
    private val app: Application,
    private val handle: SavedStateHandle
) : AndroidViewModel(app) {

    private val route = handle.getStateFlow(KEY_ROUTE, arrayListOf<String>())
    /**
     * The search box. Compose state, so the field reads what's typed straight back; it's
     * kept over rotation and if Android kills the app.
     */
    var search: String by mutableStateOf(handle[KEY_SEARCH] ?: "")
        private set
    private val shopAddress = ShopSettings.load(app)
    private val autoOrder = MutableStateFlow(RoutingSettings.autoOrder(app))
    private val returnToShop = MutableStateFlow(RoutingSettings.returnToShop(app))
    private val plan = MutableStateFlow(PlanState())
    /** Bumped when a location is set by hand, to plan the route again. */
    private val refresh = MutableStateFlow(0)

    val state: StateFlow<RouteUiState> =
        combine(
            listOf<Flow<Any?>>(
                route, JobStore.jobs(app), GeoStore.places(app), snapshotFlow { search }, autoOrder, returnToShop, plan
            )
        ) { v ->
            @Suppress("UNCHECKED_CAST")
            routeUiState(
                route = v[0] as List<String>,
                jobs = v[1] as List<Job>,
                places = v[2] as List<GeoPlace>,
                shopAddress = shopAddress,
                search = v[3] as String,
                autoOrder = v[4] as Boolean,
                returnToShop = v[5] as Boolean,
                plan = v[6] as PlanState
            )
        }.stateIn(viewModelScope, SharingStarted.Eagerly, RouteUiState(shopAddress = shopAddress))

    init {
        // Re-order by itself when the set of stops, their addresses or the options change. A
        // change mid-plan starts it over.
        viewModelScope.launch {
            combine(state.map { it.planKey }.distinctUntilChanged(), refresh) { key, _ -> key }
                .collectLatest { if (autoOrder.value) orderStops() }
        }
    }

    // ---- The route ---------------------------------------------------------------------

    /** Adds the job [name] at the end of the route. */
    fun addStop(name: String) = setRoute(route.value + name)

    /** [index] is the stop's place in the list shown; the route can hold stale names too. */
    fun removeStop(index: Int) {
        val at = state.value.stopIndices.getOrNull(index) ?: return
        setRoute(route.value.toMutableList().apply { removeAt(at) })
    }

    /** Moves the stop at [index] one place earlier. */
    fun moveUp(index: Int) = move(index, index - 1)
    /** Moves the stop at [index] one place later. */
    fun moveDown(index: Int) = move(index, index + 1)

    /** Takes every stop off the route. */
    fun clearRoute() = setRoute(emptyList())

    /** Filters the job list by what's typed, kept to 40 characters. */
    fun onSearchChange(text: String) {
        search = text.take(40)
        handle[KEY_SEARCH] = search
    }

    // ---- Ordering ----------------------------------------------------------------------

    /** Turns ordering the stops by themselves on or off, and saves it. */
    fun setAutoOrder(on: Boolean) {
        autoOrder.value = on
        RoutingSettings.saveAutoOrder(app, on)
    }

    /** Sets whether the route ends back at the shop, and saves it. */
    fun setReturnToShop(on: Boolean) {
        returnToShop.value = on
        RoutingSettings.saveReturnToShop(app, on)
    }

    /** Puts the stops in driving order now. */
    fun orderNow() {
        viewModelScope.launch { orderStops() }
    }

    /** A location was set by hand, which can change the best order. */
    fun onLocationChanged() = refresh.update { it + 1 }

    // ---- The Location dialog -----------------------------------------------------------

    private val _fix = MutableStateFlow<LocationFix?>(null)
    val fix: StateFlow<LocationFix?> = _fix.asStateFlow()

    // Compose state, like the search, so the fields read what's typed straight back.
    var fixSearch: String by mutableStateOf("")
        private set
    var fixCoordinates: String by mutableStateOf("")
        private set

    /** Opens the Location dialog for [address]. */
    fun openLocation(address: String) {
        fixSearch = address
        fixCoordinates = ""
        _fix.value = LocationFix(address)
    }

    /** Closes the Location dialog. */
    fun closeLocation() {
        _fix.value = null
    }

    /** What's typed to search for the address again. */
    fun onFixSearchChange(text: String) {
        fixSearch = text.take(120)
    }

    /** The coordinates typed or pasted for the exact spot. */
    fun onFixCoordinatesChange(text: String) {
        fixCoordinates = text.take(60)
    }

    /** Looks the address up again with the search text, near the shop for a job's address. */
    fun lookUpLocation() {
        val address = _fix.value?.address ?: return
        val near = if (address == shopAddress) null else state.value.shopPoint
        val search = fixSearch
        _fix.update { it?.copy(busy = true, message = null) }
        viewModelScope.launch {
            val message = try {
                if (GeoStore.lookup(app, address, search, near) == null) "Nothing found for that search."
                else {
                    onLocationChanged()
                    "Location updated."
                }
            } catch (e: RoutingException) {
                e.message
            }
            _fix.update { if (it?.address == address) it.copy(busy = false, message = message) else it }
        }
    }

    /** Pins the address to the typed latitude and longitude. */
    fun setLocationSpot() {
        val address = _fix.value?.address ?: return
        val point = parseCoordinates(fixCoordinates)
        if (point == null) {
            fixMessage(address, "That doesn't look like a latitude and longitude.")
            return
        }
        viewModelScope.launch {
            GeoStore.setManual(app, address, point)
            if (_fix.value?.address == address) fixCoordinates = ""
            fixMessage(address, "Location set.")
            onLocationChanged()
        }
    }

    /** Drops the saved location so it's looked up again next time. */
    fun forgetLocation() {
        val address = _fix.value?.address ?: return
        viewModelScope.launch {
            GeoStore.clear(app, address)
            fixMessage(address, "Will be looked up again.")
            onLocationChanged()
        }
    }

    private fun fixMessage(address: String, message: String) =
        _fix.update { if (it?.address == address) it.copy(message = message) else it }

    /** Puts the stops in driving order and rewrites the route. */
    private suspend fun orderStops() {
        val stops = state.value.stops
        if (stops.size < 2) {
            plan.update { it.copy(driveSeconds = null, unplaced = emptyList()) }
            return
        }
        plan.update { it.copy(planning = true, message = null) }
        try {
            val result = RoutePlanner.plan(app, shopAddress, stops, returnToShop.value)
            // Stale names stay out; the route becomes exactly the planned order.
            setRoute((result.ordered + result.unplaced).map { it.name })
            plan.update {
                it.copy(driveSeconds = result.driveSeconds, unplaced = result.unplaced.map { j -> j.name })
            }
        } catch (e: RoutingException) {
            plan.update { it.copy(message = e.message, driveSeconds = null) }
        } finally {
            plan.update { it.copy(planning = false) }
        }
    }

    private fun move(index: Int, toIndex: Int) {
        val indices = state.value.stopIndices
        val from = indices.getOrNull(index) ?: return
        val to = indices.getOrNull(toIndex) ?: return
        setRoute(route.value.moveStop(from, to))
    }

    private fun setRoute(names: List<String>) {
        handle[KEY_ROUTE] = ArrayList(names)
    }

    private companion object {
        const val KEY_ROUTE = "route"
        const val KEY_SEARCH = "search"
    }
}
