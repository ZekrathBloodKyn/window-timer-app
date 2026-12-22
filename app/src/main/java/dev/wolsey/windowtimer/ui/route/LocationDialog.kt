package dev.wolsey.windowtimer.ui.route

import android.content.ActivityNotFoundException
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import dev.wolsey.windowtimer.data.db.GeoPlace

/**
 * Shows where the app thinks [fix]'s address is, and lets you correct it: search again,
 * type the exact spot, or forget it. [place] is null until the address has been looked up.
 */
@Composable
fun LocationDialog(
    title: String,
    fix: LocationFix,
    place: GeoPlace?,
    search: String,
    onSearchChange: (String) -> Unit,
    coordinates: String,
    onCoordinatesChange: (String) -> Unit,
    onLookUp: () -> Unit,
    onSetSpot: () -> Unit,
    onForget: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val address = fix.address

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("Address: $address", style = MaterialTheme.typography.bodySmall)

                if (place == null) {
                    Text("Not looked up yet. It's found when the route is next planned, or look it up below.")
                } else {
                    Text(
                        if (place.manual) "You set this location."
                        else "Found: ${place.label.ifBlank { "(no name returned)" }}"
                    )
                    Text("%.5f, %.5f".format(place.lat, place.lng), style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(onClick = {
                        val uri = "https://www.google.com/maps/search/?api=1&query=${place.lat},${place.lng}".toUri()
                        try {
                            context.startActivity(Intent(Intent.ACTION_VIEW, uri))
                        } catch (_: ActivityNotFoundException) {
                            Toast.makeText(context, "No app found to show the map", Toast.LENGTH_LONG).show()
                        }
                    }) { Text("Show on map") }
                }

                HorizontalDivider()

                Text("Search again", style = MaterialTheme.typography.titleSmall)
                OutlinedTextField(
                    value = search,
                    onValueChange = onSearchChange,
                    label = { Text("Search for") },
                    supportingText = { Text("Try a corrected address or a nearby business. The job's address isn't changed.") },
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    enabled = !fix.busy && search.isNotBlank(),
                    onClick = onLookUp
                ) { Text(if (fix.busy) "Looking up…" else "Look up") }

                HorizontalDivider()

                Text("Set the exact spot", style = MaterialTheme.typography.titleSmall)
                OutlinedTextField(
                    value = coordinates,
                    onValueChange = onCoordinatesChange,
                    label = { Text("Latitude, longitude") },
                    placeholder = { Text("40.1149, -111.6549") },
                    supportingText = {
                        Text("In Google Maps, press and hold on the spot, then tap the numbers to copy them.")
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    enabled = coordinates.isNotBlank(),
                    onClick = onSetSpot
                ) { Text("Use these coordinates") }

                if (place != null) {
                    TextButton(onClick = onForget) { Text(if (place.manual) "Go back to automatic" else "Forget and look up again") }
                }

                fix.message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } }
    )
}