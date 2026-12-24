package dev.wolsey.windowtimer.ui.timer

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import dev.wolsey.windowtimer.data.db.Job
import dev.wolsey.windowtimer.data.db.Visit
import java.text.SimpleDateFormat
import java.util.Date

// Sections of the Timer screen. They only lay things out: the screen holds the state and
// does the work in the callbacks.

/** The title and settings button, then the buttons to the other screens. */
@Composable
internal fun TimerHeader(
    onOpenSettings: () -> Unit,
    onOpenJobs: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenRoute: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("Window Timer", style = MaterialTheme.typography.headlineMedium)
        IconButton(onClick = onOpenSettings) {
            Icon(Icons.Default.Settings, contentDescription = "Settings")
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        OutlinedButton(onClick = onOpenJobs, modifier = Modifier.weight(1f)) {
            Text("Jobs")
        }
        OutlinedButton(onClick = onOpenHistory, modifier = Modifier.weight(1f)) {
            Text("History")
        }
        OutlinedButton(onClick = onOpenRoute, modifier = Modifier.weight(1f)) {
            Text("Route")
        }
    }
}

/** Countdown or stopwatch; fixed once a run has started. */
@Composable
internal fun ModeChips(isStopwatch: Boolean, enabled: Boolean, onStopwatchChange: (Boolean) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(
            selected = !isStopwatch,
            enabled = enabled,
            onClick = { onStopwatchChange(false) },
            label = { Text("Countdown") }
        )
        FilterChip(
            selected = isStopwatch,
            enabled = enabled,
            onClick = { onStopwatchChange(true) },
            label = { Text("Stopwatch") }
        )
    }
}

/** The job's address, with a button to clear it. */
@Composable
internal fun AddressField(address: String, onAddressChange: (String) -> Unit, enabled: Boolean) {
    OutlinedTextField(
        value = address,
        onValueChange = { onAddressChange(it.take(120)) },
        label = { Text("Address (optional)") },
        enabled = enabled,
        trailingIcon = if (address.isNotEmpty() && enabled) {
            {
                IconButton(onClick = { onAddressChange("") }) {
                    Icon(Icons.Default.Close, contentDescription = "Clear address")
                }
            }
        } else null,
        maxLines = 2,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
        modifier = Modifier.fillMaxWidth()
    )
}

/**
 * Arrival and departure for the job name that's entered; [visit] is its open visit. [mine]:
 * this phone's person is on it; when the crew's visit was marked on another phone without
 * them, they can mark their own arrival at it. The Sweeping chip marks the arrival, or once
 * arrived the open visit, as a sweeping visit.
 */
@Composable
internal fun VisitRow(
    visit: Visit?,
    mine: Boolean,
    timeFormat: SimpleDateFormat,
    canArrive: Boolean,
    sweeping: Boolean,
    onSweepingChange: (Boolean) -> Unit,
    onArrive: () -> Unit,
    onDepart: (Visit) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (visit != null && !mine) {
                Text(
                    text = "Crew arrived ${timeFormat.format(Date(visit.arrivedAt))}",
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.weight(1f)
                )
                OutlinedButton(onClick = onArrive) {
                    Text("Mark arrival")
                }
            } else if (visit == null) {
                OutlinedButton(
                    onClick = onArrive,
                    enabled = canArrive,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Mark arrival")
                }
            } else {
                Text(
                    text = "Arrived ${timeFormat.format(Date(visit.arrivedAt))}",
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.weight(1f)
                )
                OutlinedButton(onClick = { onDepart(visit) }) {
                    Text("Mark departure")
                }
            }
        }
        FilterChip(
            selected = sweeping,
            onClick = { onSweepingChange(!sweeping) },
            enabled = visit != null || canArrive,
            label = { Text("Sweeping visit") }
        )
    }
}

/**
 * The construction switch and the Save job button. The switch sets the kind a new job is
 * saved as; a job that's already saved ([existingJob]) shows its own kind and can't change.
 */
@Composable
internal fun SaveJobSection(
    existingJob: Job?,
    saveAsConstruction: Boolean,
    onSaveAsConstructionChange: (Boolean) -> Unit,
    running: Boolean,
    canSave: Boolean,
    onSave: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text("Construction job", style = MaterialTheme.typography.bodyLarge)
            if (existingJob != null) {
                Text(
                    "Already saved. Change its kind on the Jobs screen.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Switch(
            checked = existingJob?.isConstruction ?: saveAsConstruction,
            onCheckedChange = onSaveAsConstructionChange,
            enabled = !running && existingJob == null
        )
    }
    OutlinedButton(
        onClick = onSave,
        enabled = canSave,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text("Save job")
    }
}
