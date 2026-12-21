package dev.wolsey.windowtimer.ui.timer

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.wolsey.windowtimer.data.Breakdown
import dev.wolsey.windowtimer.data.db.WindowType

/**
 * Changes the planned window counts while a run is going. Nothing changes until Save,
 * so a stray tap mid-job can't shift the estimate. A countdown needs at least one window.
 */
@Composable
fun EditPlannedDialog(
    rows: List<CountRow>,
    types: List<WindowType>,
    stopwatch: Boolean,
    onSave: (List<CountRow>) -> Unit,
    onDismiss: () -> Unit
) {
    var draft by remember { mutableStateOf(rows) }
    val counts = draft.toCounts()
    val hasWindows = Breakdown.totalInterior(counts) + Breakdown.totalExterior(counts) > 0
    val canSave = stopwatch || hasWindows

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit planned windows") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    if (stopwatch) "Changes what's recorded as planned for this run."
                    else "The estimate and alerts are worked out again from the new counts.",
                    style = MaterialTheme.typography.bodySmall
                )
                TypeCountRows(
                    rows = draft,
                    types = types,
                    onRowsChange = { draft = it },
                    enabled = true
                )
                if (!canSave) {
                    Text(
                        "Enter at least one window.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        confirmButton = {
            TextButton(enabled = canSave, onClick = { onSave(draft) }) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
