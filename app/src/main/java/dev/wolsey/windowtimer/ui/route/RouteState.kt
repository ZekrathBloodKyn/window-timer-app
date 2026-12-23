package dev.wolsey.windowtimer.ui.route

import dev.wolsey.windowtimer.data.db.GeoPlace
import dev.wolsey.windowtimer.data.db.Job
import dev.wolsey.windowtimer.data.routing.LatLng
import dev.wolsey.windowtimer.data.store.GeoStore

/** Maps links take one destination plus up to 9 waypoints. */
const val MAX_STOPS = 10

/** What the last plan found. */
data class PlanState(
    val planning: Boolean = false,
    /** Why the last plan failed, if it did. */
    val message: String? = null,
    val driveSeconds: Double? = null,
    /** Stops the service couldn't find on the map, left at the end. */
    val unplaced: List<String> = emptyList()
)

/** Everything the Route screen draws. Built by [routeUiState]. */
data class RouteUiState(
    /** The route as job names, in order. A renamed or deleted job leaves a stale name. */
    val route: List<String> = emptyList(),
    val jobs: List<Job> = emptyList(),
    val places: List<GeoPlace> = emptyList(),
    val shopAddress: String = "",
    val search: String = "",
    val autoOrder: Boolean = true,
    val returnToShop: Boolean = true,
    val plan: PlanState = PlanState(),
    /** Positions in [route] of the stops that still exist; buttons act on these. */
    val stopIndices: List<Int> = emptyList(),
    /** The jobs on the route, in order. */
    val stops: List<Job> = emptyList(),
    /** Jobs with an address that aren't on the route yet. */
    val available: List<Job> = emptyList(),
    /** [available], narrowed by [search] on name or address, ignoring case. */
    val shownAvailable: List<Job> = emptyList(),
    val withoutAddress: List<Job> = emptyList()
) {
    /** Where [address] is on the map, if it's been found or set. */
    fun placeFor(address: String): GeoPlace? = places.firstOrNull { it.address == GeoStore.key(address) }

    /** A spot you set yourself is what Maps navigates to, not the address text. */
    fun navTarget(address: String): String =
        placeFor(address)?.takeIf { it.manual }?.let { "${it.lat},${it.lng}" } ?: address

    val shopPoint: LatLng? get() = placeFor(shopAddress)?.let { LatLng(it.lat, it.lng) }

    /** After a plan, Maps starts from the shop. */
    val fromShop: Boolean get() = plan.driveSeconds != null && shopAddress.isNotBlank()

    /** Where Maps goes, in order: the stops, then back to the shop if the plan ends there. */
    val mapsAddresses: List<String>
        get() = stops.map { navTarget(it.address) } +
                if (fromShop && returnToShop) listOf(navTarget(shopAddress)) else emptyList()

    /**
     * What a plan depends on: which stops and their addresses (not their order, so planning
     * can't trigger itself), the options, and spots you set yourself (automatic lookups would
     * trigger it too).
     */
    val planKey: List<Any>
        get() = listOf(
            stops.map { it.name.lowercase() + "|" + it.address.trim().lowercase() }.sorted(),
            returnToShop,
            autoOrder,
            places.filter { it.manual }.map { "${it.address}|${it.lat}|${it.lng}" }.sorted()
        )
}

/** Works out what the Route screen shows. */
fun routeUiState(
    route: List<String>,
    jobs: List<Job>,
    places: List<GeoPlace>,
    shopAddress: String,
    search: String,
    autoOrder: Boolean,
    returnToShop: Boolean,
    plan: PlanState
): RouteUiState {
    val stopIndices = route.indices.filter { i -> jobs.any { it.name.equals(route[i], ignoreCase = true) } }
    val available = jobs.filter { job ->
        job.address.isNotBlank() && route.none { it.equals(job.name, ignoreCase = true) }
    }
    val query = search.trim()
    return RouteUiState(
        route = route,
        jobs = jobs,
        places = places,
        shopAddress = shopAddress,
        search = search,
        autoOrder = autoOrder,
        returnToShop = returnToShop,
        plan = plan,
        stopIndices = stopIndices,
        stops = stopIndices.map { i -> jobs.first { it.name.equals(route[i], ignoreCase = true) } },
        available = available,
        shownAvailable = if (query.isEmpty()) available else available.filter {
            it.name.contains(query, ignoreCase = true) || it.address.contains(query, ignoreCase = true)
        },
        withoutAddress = jobs.filter { it.address.isBlank() }
    )
}

/** Moves the stop at route position [from] to where the stop at [to] is. */
fun List<String>.moveStop(from: Int, to: Int): List<String> =
    toMutableList().apply { add(to, removeAt(from)) }

/** The Location dialog: which address it's checking, and how the last change went. */
data class LocationFix(val address: String, val message: String? = null, val busy: Boolean = false)
