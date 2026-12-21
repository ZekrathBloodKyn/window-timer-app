@file:Suppress("AssignedValueIsNeverRead")

package dev.wolsey.windowtimer.ui.jobs

import androidx.activity.compose.BackHandler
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import dev.wolsey.windowtimer.data.Breakdown
import dev.wolsey.windowtimer.data.db.Job
import dev.wolsey.windowtimer.data.db.JobKind
import dev.wolsey.windowtimer.data.store.JobNoteStore
import dev.wolsey.windowtimer.data.store.JobStore
import dev.wolsey.windowtimer.data.store.TypeStore
import dev.wolsey.windowtimer.ui.timer.CountRow
import dev.wolsey.windowtimer.ui.timer.TypeCountRows
import dev.wolsey.windowtimer.ui.timer.toCounts
import dev.wolsey.windowtimer.ui.timer.toRows
import kotlinx.coroutines.launch

@Composable
fun JobsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // A live view of the saved jobs; it updates by itself whenever they change.
    val jobs by remember { JobStore.jobs(context) }.collectAsState(initial = emptyList())
    val notes by remember { JobNoteStore.all(context) }.collectAsState(initial = emptyList())

    var notesFor by remember { mutableStateOf<Job?>(null) }
    var search by rememberSaveable { mutableStateOf("") }
    var editing by remember { mutableStateOf<Job?>(null) }
    var deleting by remember { mutableStateOf<Job?>(null) }
    var converting by remember { mutableStateOf<Job?>(null) }

    BackHandler(onBack = onBack)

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

        // Matches the name or the address, ignoring case.
        val query = search.trim()
        val shownJobs = if (query.isEmpty()) jobs else jobs.filter {
            it.name.contains(query, ignoreCase = true) || it.address.contains(query, ignoreCase = true)
        }

        if (jobs.isEmpty()) {
            Text("No saved jobs yet. Save one from the timer screen.")
        } else {
            OutlinedTextField(
                value = search,
                onValueChange = { search = it.take(40) },
                placeholder = { Text("Search jobs") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = if (search.isNotEmpty()) {
                    {
                        IconButton(onClick = { search = "" }) {
                            Icon(Icons.Default.Close, contentDescription = "Clear search")
                        }
                    }
                } else null,
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            if (shownJobs.isEmpty()) {
                Text("No jobs match \"$query\".")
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
                                jobs.firstOrNull { it.id == job.linkedJobId }?.let { linked ->
                                    Text(
                                        "Linked: ${linked.name}",
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                                val jobNotes = notes.filter { it.jobId == job.id }
                                val noteCount = jobNotes.count { !it.isReminder }
                                val reminderCount = jobNotes.count { it.isReminder && !it.done }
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
                            IconButton(onClick = { editing = job }) {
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

    @Suppress("AssignedValueIsNeverRead")
    editing?.let { job ->
        EditJobDialog(
            job = job,
            allJobs = jobs,
            onSave = { updated ->
                // Renaming also moves the job's recorded runs, all in one step.
                if (JobStore.update(context, job, updated)) {
                    editing = null
                    null
                } else {
                    "Another job already has that name"
                }
            },
            onDismiss = { editing = null }
        )
    }

    @Suppress("AssignedValueIsNeverRead")
    notesFor?.let { job -> JobNotesDialog(job = job, onDismiss = { notesFor = null }) }

    @Suppress("AssignedValueIsNeverRead")
    deleting?.let { job ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete \"${job.name}\"?") },
            text = { Text("Its notes and reminders are deleted too. Its recorded runs stay in History.") },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    scope.launch { JobStore.delete(context, job) }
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
                    scope.launch { JobStore.convertToStandard(context, job) }
                }) { Text("Convert") }
            },
            dismissButton = {
                TextButton(onClick = { converting = null }) { Text("Cancel") }
            }
        )
    }
}

/**
 * Edits one job. onSave returns an error message to show, or null when the
 * save worked (the caller then closes the dialog).
 */
@Composable
private fun EditJobDialog(
    job: Job,
    allJobs: List<Job>,
    onSave: suspend (Job) -> String?,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var name by remember { mutableStateOf(job.name) }
    var address by remember { mutableStateOf(job.address) }
    var kind by remember { mutableStateOf(job.kind) }
    var linkedId by remember { mutableStateOf(job.linkedJobId) }
    var pickingLink by remember { mutableStateOf(false) }
    val linked = allJobs.firstOrNull { it.id == linkedId }
    var error by remember { mutableStateOf<String?>(null) }

    val types by remember { TypeStore.types(context) }.collectAsState(initial = emptyList())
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
                    onValueChange = { name = it.take(40); error = null },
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
                    scope.launch {
                        error = onSave(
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