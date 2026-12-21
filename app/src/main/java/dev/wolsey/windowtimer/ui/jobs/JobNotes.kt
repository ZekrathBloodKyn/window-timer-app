@file:Suppress("AssignedValueIsNeverRead")

package dev.wolsey.windowtimer.ui.jobs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import dev.wolsey.windowtimer.data.db.Job
import dev.wolsey.windowtimer.data.db.JobNote
import dev.wolsey.windowtimer.data.store.JobNoteStore
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * A job's notes and its reminders that are still waiting, with buttons to add more.
 * Reminders that were marked done are left out. Changes are saved straight away.
 */
@Composable
fun JobNotesSection(jobId: Long, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val notes by remember(jobId) { JobNoteStore.forJob(context, jobId) }
        .collectAsState(initial = emptyList())
    val shown = notes.filter { !it.isReminder || !it.done }
    var adding by remember { mutableStateOf<Boolean?>(null) }   // true = reminder, false = note
    val dateFormat = remember { SimpleDateFormat("MMM d", Locale.getDefault()) }

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        shown.forEach { note ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.padding(start = 12.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(note.text, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            (if (note.isReminder) "Reminder · " else "Note · ") +
                                    dateFormat.format(Date(note.createdAt)),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (note.isReminder) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(onClick = { scope.launch { JobNoteStore.delete(context, note) } }) {
                        Icon(Icons.Default.Close, contentDescription = "Delete")
                    }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { adding = false }) { Text("Add note") }
            TextButton(onClick = { adding = true }) { Text("Add reminder") }
        }
    }

    adding?.let { reminder ->
        AddNoteDialog(
            initialReminder = reminder,
            onSave = { text, isReminder ->
                adding = null
                scope.launch { JobNoteStore.add(context, jobId, text, isReminder) }
            },
            onDismiss = { adding = null }
        )
    }
}

@Composable
private fun AddNoteDialog(
    initialReminder: Boolean,
    onSave: (String, Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    var text by remember { mutableStateOf("") }
    var isReminder by remember { mutableStateOf(initialReminder) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isReminder) "Add reminder" else "Add note") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = !isReminder,
                        onClick = { isReminder = false },
                        label = { Text("Note") }
                    )
                    FilterChip(
                        selected = isReminder,
                        onClick = { isReminder = true },
                        label = { Text("Reminder") }
                    )
                }
                Text(
                    if (isReminder) "Pops up the next time this job is picked, until you mark it done."
                    else "Shown whenever this job is picked.",
                    style = MaterialTheme.typography.bodySmall
                )
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.take(500) },
                    label = { Text(if (isReminder) "Reminder" else "Note") },
                    minLines = 2,
                    maxLines = 6,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = text.isNotBlank(),
                onClick = { onSave(text.trim(), isReminder) }
            ) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

/**
 * The popup for a job's waiting reminders. "Done" stops them from coming back;
 * "Remind me next time" keeps them for the next time the job is picked.
 */
@Composable
fun ReminderPopup(
    jobName: String,
    reminders: List<JobNote>,
    onDone: () -> Unit,
    onLater: () -> Unit
) {
    val dateFormat = remember { SimpleDateFormat("MMM d", Locale.getDefault()) }
    AlertDialog(
        onDismissRequest = onLater,
        title = { Text(if (reminders.size == 1) "Reminder for $jobName" else "Reminders for $jobName") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                reminders.forEach { reminder ->
                    Column {
                        Text(reminder.text, style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "Added ${dateFormat.format(Date(reminder.createdAt))}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDone) { Text("Done") }
        },
        dismissButton = {
            TextButton(onClick = onLater) { Text("Remind me next time") }
        }
    )
}

/** The notes and reminders for one job, from the Jobs screen. */
@Composable
fun JobNotesDialog(job: Job, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Notes · ${job.name}") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                JobNotesSection(jobId = job.id)
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}
