package dev.wolsey.windowtimer.ui.timer

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import dev.wolsey.windowtimer.timer.formatClock

/** Asks before throwing away the run in progress. */
@Composable
internal fun DiscardRunDialog(onDiscard: () -> Unit, onKeep: () -> Unit) {
    AlertDialog(
        onDismissRequest = onKeep,
        title = { Text("Discard this run?") },
        text = { Text("Nothing will be recorded in history.") },
        confirmButton = {
            TextButton(onClick = onDiscard) { Text("Discard") }
        },
        dismissButton = {
            TextButton(onClick = onKeep) { Text("Keep running") }
        }
    )
}

/**
 * Offers to carry on a run Android stopped by closing the app. [jobName] is the run's job,
 * [paused] whether it was paused, and [elapsedMs] how far it has got by now.
 */
@Composable
internal fun InterruptedRunDialog(
    jobName: String,
    paused: Boolean,
    elapsedMs: Long,
    onResume: () -> Unit,
    onDiscard: () -> Unit
) {
    val what = if (jobName.isBlank()) "A run" else "The run for $jobName"
    AlertDialog(
        // A choice has to be made; tapping outside would leave the run in limbo.
        onDismissRequest = {},
        title = { Text("Run interrupted") },
        text = {
            Text(
                "$what was stopped when Android closed the app. " +
                        if (paused) "It was paused at ${formatClock(elapsedMs)}."
                        else "It's at ${formatClock(elapsedMs)}, counting the time the " +
                                "app was closed."
            )
        },
        confirmButton = {
            TextButton(onClick = onResume) { Text("Resume") }
        },
        dismissButton = {
            TextButton(onClick = onDiscard) { Text("Discard") }
        }
    )
}
