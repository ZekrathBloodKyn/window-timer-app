@file:Suppress("AssignedValueIsNeverRead")

package dev.wolsey.windowtimer.ui.jobs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Search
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.wolsey.windowtimer.data.Breakdown
import dev.wolsey.windowtimer.data.db.Job
import dev.wolsey.windowtimer.data.db.JobKind
import dev.wolsey.windowtimer.data.db.WindowType
import dev.wolsey.windowtimer.ui.timer.CountRow
import dev.wolsey.windowtimer.ui.timer.TypeCountRows
import dev.wolsey.windowtimer.ui.timer.toCounts
import dev.wolsey.windowtimer.ui.timer.toRows

/**
 * The saved jobs, with search, notes and edits. Its state and edits are in [JobsViewModel];
 * this draws them, and keeps only which dialog is open.
 */
@Composable
fun JobsScreen(onBack: () -> Unit, viewModel: JobsViewModel = viewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val jobs = state.jobs
    val search = viewModel.search

    var notesFor by remember { mutableStateOf<Job?>(null) }
    var deleting by remember { mutableStateOf<Job?>(null) }
    var converting by remember { mutableStateOf<Job?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(horizontal = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.padding(top = 24.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            Text("Jobs", style = MaterialTheme.typography.headlineMedium)
        }

        val shownJobs = state.shownJobs

        if (jobs.isEmpty()) {
            Text("No saved jobs yet. Save one from the timer screen.")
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
            if (shownJobs.isEmpty()) {
                Text("No jobs match \"${search.trim()}\".")
            }
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(shownJobs, key = { it.id }) { job ->
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.padding(
                                start = 16.dp, top = 8.dp, bottom = 8.dp, end = 4.dp
                            ),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(job.name, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "${job.interior} interior · ${job.exterior} exterior",
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                // Only shown once a job uses more than one window type.
                                val breakdown = Breakdown.decode(job.breakdown)
                                if (breakdown.size > 1) {
                                    Text(
                                        Breakdown.describe(breakdown),
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                                if (job.address.isNotBlank()) {
                                    Text(job.address, style = MaterialTheme.typography.bodySmall)
                                }
                                if (job.isConstruction) {
                                    Text("Construction", style = MaterialTheme.typography.labelMedium)
                                }
                                state.linkedJob(job)?.let { linked ->
                                    Text(
                                        "Linked: ${linked.name}",
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                                val counts = state.noteCounts[job.id] ?: NoteCounts()
                                val noteCount = counts.notes
                                val reminderCount = counts.reminders
                                TextButton(onClick = { notesFor = job }) {
                                    Text(
                                        when {
                                            noteCount == 0 && reminderCount == 0 -> "Notes"
                                            reminderCount == 0 -> "Notes ($noteCount)"
                                            else -> "Notes ($noteCount) · Reminders ($reminderCount)"
                                        }
                                    )
                                }
                                if (job.isConstruction) {
                                    TextButton(onClick = { converting = job }) {
                                        Text("Convert to standard")
                                    }
                                }
                            }
                            IconButton(onClick = { viewModel.startEdit(job) }) {
                                Icon(Icons.Default.Edit, contentDescription = "Edit ${job.name}")
                            }
                            IconButton(onClick = { deleting = job }) {
                                Icon(Icons.Default.Delete, contentDescription = "Delete ${job.name}")
                            }
                        }
                    }
                }
            }
        }
    }

    state.editing?.let { job ->
        EditJobDialog(
            job = job,
            allJobs = jobs,
            types = state.types,
            error = state.editError,
            onNameChange = viewModel::clearEditError,
            onSave = viewModel::saveEdit,
            onDismiss = viewModel::cancelEdit
        )
    }

    @Suppress("AssignedValueIsNeverRead")
    notesFor?.let { job ->
        JobNotesDialog(
            job = job,
            notes = state.notesFor(job),
            onAdd = { text, isReminder -> viewModel.addNote(job, text, isReminder) },
            onDelete = viewModel::deleteNote,
            onDismiss = { notesFor = null }
        )
    }

    @Suppress("AssignedValueIsNeverRead")
    deleting?.let { job ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete \"${job.name}\"?") },
            text = { Text("Its notes and reminders are deleted too. Its recorded runs stay in History.") },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    viewModel.delete(job)
                }) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { deleting = null }) { Text("Keep") }
            }
        )
    }
    @Suppress("AssignedValueIsNeverRead")
    converting?.let { job ->
        AlertDialog(
            onDismissRequest = { converting = null },
            title = { Text("Convert \"${job.name}\" to standard?") },
            text = {
                Text(
                    "Its Construction windows become Standard, with the same numbers " +
                            "(for example 50 Construction becomes 50 Standard). " +
                            "Its history stays the same."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    converting = null
                    viewModel.convertToStandard(job)
                }) { Text("Convert") }
            },
            dismissButton = {
                TextButton(onClick = { converting = null }) { Text("Cancel") }
            }
        )
    }
}

/**
 * Edits one job. [error] is why the last save was refused, shown under the name until
 * the name changes; a save that works closes the dialog.
 */
@Composable
private fun EditJobDialog(
    job: Job,
    allJobs: List<Job>,
    types: List<WindowType>,
    error: String?,
    onNameChange: () -> Unit,
    onSave: (Job) -> Unit,
    onDismiss: () -> Unit
) {
    var name by remember { mutableStateOf(job.name) }
    var address by remember { mutableStateOf(job.address) }
    var kind by remember { mutableStateOf(job.kind) }
    var linkedId by remember { mutableStateOf(job.linkedJobId) }
    var pickingLink by remember { mutableStateOf(false) }
    val linked = allJobs.firstOrNull { it.id == linkedId }
    val standard = types.firstOrNull { it.isStandard }

    // Filled in once the Standard type has loaded, so jobs saved before window
    // types existed show up as Standard.
    var rows by remember { mutableStateOf<List<CountRow>?>(null) }
    LaunchedEffect(standard?.id) {
        if (rows == null && standard != null) {
            rows = Breakdown.resolve(job.breakdown, job.interior, job.exterior, standard).toRows()
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit job") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(40); onNameChange() },
                    label = { Text("Job name") },
                    isError = error != null,
                    supportingText = { error?.let { Text(it) } },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = address,
                    onValueChange = { address = it.take(120) },
                    label = { Text("Address (optional)") },
                    maxLines = 2,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                    modifier = Modifier.fillMaxWidth()
                )
                Text("Kind", style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = kind == JobKind.STANDARD,
                        onClick = { kind = JobKind.STANDARD },
                        label = { Text("Standard") }
                    )
                    FilterChip(
                        selected = kind == JobKind.CONSTRUCTION,
                        onClick = { kind = JobKind.CONSTRUCTION },
                        label = { Text("Construction") }
                    )
                }

                Text("Linked job", style = MaterialTheme.typography.titleSmall)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(linked?.name ?: "None", modifier = Modifier.weight(1f))
                    TextButton(onClick = { pickingLink = true }) {
                        Text(if (linked == null) "Link" else "Change")
                    }
                    if (linked != null) {
                        TextButton(onClick = { linkedId = null }) { Text("Unlink") }
                    }
                }
                Text(
                    "For a site you come back to as a different kind of job. Each shows the other.",
                    style = MaterialTheme.typography.bodySmall
                )
                rows?.let { current ->
                    TypeCountRows(
                        rows = current,
                        types = types,
                        onRowsChange = { rows = it },
                        enabled = true
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank() && rows != null,
                onClick = {
                    val counts = rows?.toCounts() ?: return@TextButton
                    onSave(
                        job.copy(
                            name = name.trim(),
                            address = address.trim(),
                            interior = Breakdown.totalInterior(counts),
                            exterior = Breakdown.totalExterior(counts),
                            breakdown = Breakdown.encode(counts),
                            kind = kind,
                            linkedJobId = linkedId
                        )
                    )
                }
            ) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )

    if (pickingLink) {
        AlertDialog(
            onDismissRequest = { pickingLink = false },
            title = { Text("Link to a job") },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    allJobs.filter { it.id != job.id }.forEach { other ->
                        TextButton(
                            onClick = { linkedId = other.id; pickingLink = false },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(other.name + if (other.isConstruction) " (construction)" else "")
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { pickingLink = false }) { Text("Cancel") }
            }
        )
    }
}