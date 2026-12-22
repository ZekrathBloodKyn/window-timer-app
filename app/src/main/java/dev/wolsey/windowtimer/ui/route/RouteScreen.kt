package dev.wolsey.windowtimer.ui.route

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlin.math.roundToInt

/**
 * Today's stops, in driving order, ready to open in Maps. Its state and the planning are in
 * [RouteViewModel]; this draws them, opens Maps, and keeps only which location is being set.
 */
@Composable
fun RouteScreen(onBack: () -> Unit, viewModel: RouteViewModel = viewModel()) {
    val context = LocalContext.current
    val state by viewModel.state.collectAsStateWithLifecycle()
    val jobs = state.jobs
    val stops = state.stops
    val shopAddress = state.shopAddress
    val autoOrder = state.autoOrder
    val returnToShop = state.returnToShop
    val search = viewModel.search
    val fix by viewModel.fix.collectAsStateWithLifecycle()   // the address being checked

    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
                Text("Route", style = MaterialTheme.typography.headlineMedium)
            }
            OutlinedButton(
                onClick = { openInMaps(context, shopAddress) },
                enabled = shopAddress.isNotBlank()
            ) { Text("Shop") }
        }

        if (shopAddress.isNotBlank()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    when (val shop = state.placeFor(shopAddress)) {
                        null -> "Shop location not looked up yet"
                        else -> if (shop.manual) "Shop: location set by you"
                        else "Shop found: ${shop.label.ifBlank { "%.4f, %.4f".format(shop.lat, shop.lng) }}"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = { viewModel.openLocation(shopAddress) }) { Text("Location") }
            }
        }

        Text("Today's stops", style = MaterialTheme.typography.titleMedium)

        // Ordering options.
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Order stops automatically", modifier = Modifier.weight(1f))
            Switch(
                checked = autoOrder,
                onCheckedChange = viewModel::setAutoOrder
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("End back at the shop", modifier = Modifier.weight(1f))
            Switch(
                checked = returnToShop,
                onCheckedChange = viewModel::setReturnToShop
            )
        }

        if (stops.isEmpty()) {
            Text("No stops yet. Add jobs from the list below.")
        } else {
            stops.forEachIndexed { index, job ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("${index + 1}", style = MaterialTheme.typography.titleLarge)
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 12.dp)
                        ) {
                            Text(job.name, style = MaterialTheme.typography.titleMedium)
                            Text(job.address, style = MaterialTheme.typography.bodySmall)
                            state.placeFor(job.address)?.let { place ->
                                Text(
                                    if (place.manual) "Location set by you"
                                    else "Found: ${place.label.ifBlank { "%.4f, %.4f".format(place.lat, place.lng) }}",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                            Row {
                                TextButton(
                                    onClick = { openInMaps(context, state.navTarget(job.address)) },
                                    enabled = job.address.isNotBlank()
                                ) { Text("Navigate") }
                                TextButton(
                                    onClick = { viewModel.openLocation(job.address) },
                                    enabled = job.address.isNotBlank()
                                ) { Text("Location") }
                            }
                        }
                        // With automatic ordering the app decides the order, so the
                        // manual arrows only show when it's off.
                        if (!autoOrder) {
                            IconButton(
                                enabled = index > 0,
                                onClick = { viewModel.moveUp(index) }
                            ) {
                                Icon(Icons.Default.KeyboardArrowUp, contentDescription = "Move up")
                            }
                            IconButton(
                                enabled = index < stops.lastIndex,
                                onClick = { viewModel.moveDown(index) }
                            ) {
                                Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Move down")
                            }
                        }
                        IconButton(onClick = { viewModel.removeStop(index) }) {
                            Icon(Icons.Default.Close, contentDescription = "Remove from route")
                        }
                    }
                }
            }

            // What the last plan found.
            if (state.plan.planning) Text("Planning route…", style = MaterialTheme.typography.bodySmall)
            state.plan.message?.let {
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            state.plan.driveSeconds?.let {
                Text(
                    "Driving time about ${formatDrive(it)}" +
                            if (returnToShop) " (round trip from the shop)" else " (from the shop)",
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            if (state.plan.unplaced.isNotEmpty()) {
                Text(
                    "Couldn't find on the map, so left at the end: ${state.plan.unplaced.joinToString()}",
                    style = MaterialTheme.typography.bodySmall
                )
            }
            if (!autoOrder) {
                OutlinedButton(
                    onClick = viewModel::orderNow,
                    enabled = !state.plan.planning && stops.size > 1,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Order stops now") }
            }

            if (stops.size > MAX_STOPS) {
                Text(
                    "Maps supports up to $MAX_STOPS stops. Remove ${stops.size - MAX_STOPS}.",
                    color = MaterialTheme.colorScheme.error
                )
            }

            // After a plan, Maps starts from the shop and can finish there.
            val fromShop = state.fromShop
            val addresses = state.mapsAddresses

            // Full width each, one above the other: side by side, the Maps button left no room
            // for Clear route, and halves would wrap the labels at this size.
            Button(
                onClick = {
                    openInMaps(context, addresses, origin = state.navTarget(shopAddress).takeIf { fromShop })
                },
                enabled = addresses.size <= MAX_STOPS,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
            ) {
                Text("Open route in Maps", fontSize = 18.sp)
            }

            Text(
                if (fromShop) "Starts at the shop" + if (returnToShop) " and ends there." else " and ends at the last stop."
                else "Starts from your current location and ends at the last stop.",
                style = MaterialTheme.typography.bodySmall
            )

            OutlinedButton(
                onClick = viewModel::clearRoute,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
            ) {
                Text("Clear route", fontSize = 18.sp)
            }
        }

        Text("Add a job", style = MaterialTheme.typography.titleMedium)

        val shownAvailable = state.shownAvailable

        if (state.available.isEmpty()) {
            Text(
                if (jobs.isEmpty()) "No saved jobs yet."
                else "Every job with an address is already on the route."
            )
        } else {
            OutlinedTextField(
                value = search,
                onValueChange = viewModel::onSearchChange,
                placeholder = { Text("Search jobs") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = if (search.isNotEmpty()) {
                    {
                        IconButton(onClick = { viewModel.onSearchChange("") }) {
                            Icon(Icons.Default.Close, contentDescription = "Clear search")
                        }
                    }
                } else null,
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            if (shownAvailable.isEmpty()) {
                Text("No jobs match \"${search.trim()}\".")
            }
            shownAvailable.forEach { job ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(job.name, style = MaterialTheme.typography.titleMedium)
                        Text(job.address, style = MaterialTheme.typography.bodySmall)
                        Text(
                            text = "Navigate",
                            style = MaterialTheme.typography.labelLarge,
                            color = if (job.address.isNotBlank()) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
                            modifier = Modifier
                                .clickable(enabled = job.address.isNotBlank()) {
                                    openInMaps(
                                        context,
                                        job.address
                                    )
                                }
                                .padding(vertical = 6.dp)
                        )
                    }
                    OutlinedButton(onClick = { viewModel.addStop(job.name) }) { Text("Add") }
                }
            }
        }

        if (state.withoutAddress.isNotEmpty()) {
            Text(
                "No address (add one on the timer screen and save the job again): " +
                        state.withoutAddress.joinToString { it.name },
                style = MaterialTheme.typography.bodySmall
            )
        }

        fix?.let {
            val address = it.address
            LocationDialog(
                title = if (address == shopAddress) "Shop location"
                else jobs.firstOrNull { job -> job.address == address }?.name ?: "Location",
                fix = it,
                place = state.placeFor(address),
                search = viewModel.fixSearch,
                onSearchChange = viewModel::onFixSearchChange,
                coordinates = viewModel.fixCoordinates,
                onCoordinatesChange = viewModel::onFixCoordinatesChange,
                onLookUp = viewModel::lookUpLocation,
                onSetSpot = viewModel::setLocationSpot,
                onForget = viewModel::forgetLocation,
                onDismiss = viewModel::closeLocation
            )
        }
    }
}

/** "1 h 12 min" or "48 min". */
private fun formatDrive(seconds: Double): String {
    val minutes = (seconds / 60).roundToInt()
    return if (minutes >= 60) "${minutes / 60} h ${minutes % 60} min" else "$minutes min"
}

/**
 * Opens Google Maps with directions through every address, in order. With an [origin] the
 * route starts there; otherwise it starts from the phone's current location.
 */
private fun openInMaps(context: Context, addresses: List<String>, origin: String? = null) {
    if (addresses.isEmpty()) return

    val builder = "https://www.google.com/maps/dir/".toUri().buildUpon()
        .appendQueryParameter("api", "1")
        .appendQueryParameter("travelmode", "driving")
        .appendQueryParameter("destination", addresses.last())
    if (origin != null) builder.appendQueryParameter("origin", origin)
    if (addresses.size > 1) {
        builder.appendQueryParameter("waypoints", addresses.dropLast(1).joinToString("|"))
    }

    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, builder.build()))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, "No app found to open the route", Toast.LENGTH_LONG).show()
    }
}

/** Opens Google Maps with directions to one address. */
private fun openInMaps(context: Context, address: String) {
    if (address.isBlank()) return
    openInMaps(context, listOf(address))
}