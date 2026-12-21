package dev.wolsey.windowtimer.ui.history

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.wolsey.windowtimer.data.Breakdown
import dev.wolsey.windowtimer.data.Crew
import dev.wolsey.windowtimer.data.RunSummary
import dev.wolsey.windowtimer.data.db.Run
import dev.wolsey.windowtimer.data.db.Visit
import dev.wolsey.windowtimer.data.store.PersonStore
import dev.wolsey.windowtimer.data.store.RunStore
import dev.wolsey.windowtimer.data.store.TypeStore
import dev.wolsey.windowtimer.data.store.VisitStore
import dev.wolsey.windowtimer.data.summarize
import dev.wolsey.windowtimer.data.visitPeopleFromRuns
import dev.wolsey.windowtimer.timer.formatClock
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

@Composable
fun HistoryScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // Live views of the database; they update by themselves whenever anything changes.
    val runs by remember { RunStore.runs(context) }.collectAsState(initial = emptyList())
    val visits by remember { VisitStore.visits(context) }.collectAsState(initial = emptyList())
    val people by remember { PersonStore.people(context) }.collectAsState(initial = emptyList())
    val types by remember { TypeStore.types(context) }.collectAsState(initial = emptyList())

    val dateFormat = remember { SimpleDateFormat("EEE MMM d, h:mm a", Locale.getDefault()) }
    val timeFormat = remember { SimpleDateFormat("h:mm a", Locale.getDefault()) }

    // The jobs to show; empty = all jobs. "" stands for entries saved without a name.
    var jobFilter by rememberSaveable { mutableStateOf(arrayOf<String>()) }
    var presetName by rememberSaveable { mutableStateOf(TimeFramePreset.LAST_30.name) }
    var customFrom by rememberSaveable { mutableLongStateOf(System.currentTimeMillis()) }
    var customTo by rememberSaveable { mutableLongStateOf(System.currentTimeMillis()) }
    var personId by rememberSaveable { mutableLongStateOf(-2L) }   // -1 = everyone
    var typeIds by rememberSaveable { mutableStateOf(longArrayOf()) }  // empty = all types
    var pickingFrom by remember { mutableStateOf(false) }
    var pickingTo by remember { mutableStateOf(false) }
    var editingRun by remember { mutableStateOf<Run?>(null) }
    var editingVisit by remember { mutableStateOf<Visit?>(null) }
    var adding by remember { mutableStateOf(false) }
    var addMenuOpen by remember { mutableStateOf(false) }
    var addingVisit by remember { mutableStateOf(false) }
    var filtersOpen by remember { mutableStateOf(HistoryPanels.filtersOpen(context)) }
    var summaryOpen by remember { mutableStateOf(HistoryPanels.summaryOpen(context)) }

    BackHandler(onBack = onBack)

    val entries = remember(runs, visits) { buildEntries(runs, visits) }
    val names = entryJobNames(entries)
    // Jobs whose last entry is gone drop out; if none are left, that means all jobs.
    val activeJobs = jobFilter.mapNotNull { f -> names.firstOrNull { it.equals(f, ignoreCase = true) } }
        .distinctBy { it.lowercase() }
    val standard = types.firstOrNull { it.isStandard }
    val typeOptions = remember(runs, types) { runTypes(runs, types) }
    // Types no run has any more drop out; if none are left, that means all types.
    val activeTypes = typeOptions.filter { it.first in typeIds }
    val activeTypeIds = activeTypes.map { it.first }.toSet()
    val preset = TimeFramePreset.entries.firstOrNull { it.name == presetName } ?: TimeFramePreset.LAST_30
    val range = timeRangeFor(preset, customFrom, customTo)
    val ownerId = people.firstOrNull { it.isOwner }?.id ?: 0L
    // With more than one person, start on the owner (the first person). Choosing "Everyone"
    // is remembered as -1. A person who has been deleted also falls back to the owner.
    val activePerson = when {
        people.size < 2 || personId == -1L -> null
        else -> people.firstOrNull { it.id == personId }
            ?: people.firstOrNull { it.isOwner }
            ?: people.first()
    }

    val shown = entries.mapNotNull { entry ->
        if (!entry.matchesJobs(activeJobs) || (range != null && entry.sortTime !in range)) null
        // Choosing a person shows the runs they worked and the visits they were at. A visit
        // with several runs keeps just the runs that match.
        else entry.narrowed(activeTypeIds, standard, activePerson?.id, ownerId)
    }
    // Averages are about runs only; visits that had no run don't count.
    val summary = summarize(
        shown.flatMap { it.shownRuns },
        activePerson?.id,
        ownerId,
        visits.associateBy { it.id }
    )

    val visitWindowTotals = remember(runs) {
        runs.mapNotNull { r -> r.visitId?.let { it to r.windows } }
            .groupBy({ it.first }, { it.second })
            .mapValues { it.value.sum() }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(horizontal = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 24.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            Text(
                "History",
                style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier.weight(1f)
            )
            Box {
                TextButton(onClick = { addMenuOpen = true }) { Text("Add") }
                DropdownMenu(expanded = addMenuOpen, onDismissRequest = { addMenuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text("Add past run") },
                        onClick = { addMenuOpen = false; adding = true }
                    )
                    DropdownMenuItem(
                        text = { Text("Add past visit") },
                        onClick = { addMenuOpen = false; addingVisit = true }
                    )
                }
            }
        }

        if (entries.isEmpty()) {
            Text("Nothing yet. Finish a timer or mark an arrival to record something.")
        } else {
            val rangeFormat = remember { SimpleDateFormat("MMM d, yyyy", Locale.getDefault()) }
            CollapsibleHeader(
                title = "Filters",
                expanded = filtersOpen,
                onToggle = {
                    filtersOpen = !filtersOpen
                    HistoryPanels.setFiltersOpen(context, filtersOpen)
                },
                // Closed, it says what the filters are set to, so hidden filters aren't a surprise.
                detail = if (filtersOpen) null else filterSummary(
                    timeFrame = if (preset == TimeFramePreset.CUSTOM) {
                        "${rangeFormat.format(Date(customFrom))} – ${rangeFormat.format(Date(customTo))}"
                    } else preset.label,
                    personName = activePerson?.name,
                    jobs = activeJobs,
                    typeNames = activeTypes.map { it.second }
                )
            )
            AnimatedVisibility(visible = filtersOpen) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    JobFilter(
                        names = names,
                        selected = activeJobs,
                        onChange = {
                            @Suppress("AssignedValueIsNeverRead")
                            jobFilter = it.toTypedArray()
                        }
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterDropdown(
                            label = "Time frame",
                            selectedLabel = preset.label,
                            options = TimeFramePreset.entries.map { it to it.label },
                            onSelect = {
                                @Suppress("AssignedValueIsNeverRead")
                                presetName = it.name
                            },
                            modifier = Modifier.weight(1f)
                        )
                        if (people.size > 1) {
                            FilterDropdown(
                                label = "Person",
                                selectedLabel = activePerson?.name ?: "Everyone",
                                options = listOf(-1L to "Everyone") + people.map { it.id to it.name },
                                onSelect = {
                                    @Suppress("AssignedValueIsNeverRead")
                                    personId = it
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    // Only worth offering once more than one type has been recorded.
                    if (typeOptions.size > 1) {
                        TypeFilter(
                            options = typeOptions,
                            selected = activeTypes,
                            onChange = {
                                @Suppress("AssignedValueIsNeverRead")
                                typeIds = it.toLongArray()
                            }
                        )
                    }

                    if (preset == TimeFramePreset.CUSTOM) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = { pickingFrom = true },
                                modifier = Modifier.weight(1f)
                            ) { Text("From ${rangeFormat.format(Date(customFrom))}") }
                            OutlinedButton(
                                onClick = { pickingTo = true },
                                modifier = Modifier.weight(1f)
                            ) { Text("To ${rangeFormat.format(Date(customTo))}") }
                        }
                    }
                }
            }

            if (summary != null) {
                SummaryCard(
                    summary = summary,
                    personName = activePerson?.name,
                    expanded = summaryOpen,
                    onToggle = {
                        summaryOpen = !summaryOpen
                        HistoryPanels.setSummaryOpen(context, summaryOpen)
                    }
                )
            }
            if (shown.isEmpty()) Text("Nothing matches these filters.")
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(
                    shown,
                    key = { entry ->
                        when (entry) {
                            is HistoryEntry.RunEntry -> "run-${entry.run.id}"
                            is HistoryEntry.VisitEntry -> "visit-${entry.visit.id}"
                            is HistoryEntry.MultiRunVisitEntry -> "multi-visit-${entry.visit.id}"
                        }
                    }
                ) { entry ->
                    when (entry) {
                        is HistoryEntry.RunEntry -> RunCard(
                            run = entry.run,
                            visit = entry.visit,
                            date = dateFormat.format(Date(entry.run.startedAt)),
                            timeFormat = timeFormat,
                            onEdit = { editingRun = entry.run },
                            onEditVisit = { entry.visit?.let { editingVisit = it } },
                            onDelete = { scope.launch { RunStore.delete(context, entry.run) } },
                            visitWindows = entry.run.visitId?.let { visitWindowTotals[it] } ?: entry.run.windows,
                        )

                        is HistoryEntry.MultiRunVisitEntry -> MultiRunVisitCard(
                            entry = entry,
                            peopleNames = if (people.size < 2) emptyList()
                            else visitPeopleFromRuns(entry.allRuns, ownerId)
                                .mapNotNull { id -> people.firstOrNull { it.id == id }?.name },
                            date = dateFormat.format(Date(entry.visit.arrivedAt)),
                            timeFormat = timeFormat,
                            visitWindows = visitWindowTotals[entry.visit.id] ?: 0,
                            onEditVisit = { editingVisit = entry.visit },
                            onDeleteVisit = { scope.launch { VisitStore.delete(context, entry.visit) } },
                            onEditRun = { editingRun = it },
                            onDeleteRun = { run -> scope.launch { RunStore.delete(context, run) } }
                        )

                        is HistoryEntry.VisitEntry -> VisitCard(
                            visit = entry.visit,
                            // Names are only worth showing once there's more than one person.
                            peopleNames = if (people.size < 2) emptyList()
                            else entry.visit.personIdsOr(ownerId)
                                .mapNotNull { id -> people.firstOrNull { it.id == id }?.name },
                            date = dateFormat.format(Date(entry.visit.arrivedAt)),
                            timeFormat = timeFormat,
                            onEdit = { editingVisit = entry.visit },
                            onDelete = { scope.launch { VisitStore.delete(context, entry.visit) } }
                        )
                    }
                }
            }
        }
    }

    @Suppress("AssignedValueIsNeverRead")
    editingRun?.let { run ->
        EditRunDialog(
            run = run,
            onSave = { updated ->
                scope.launch { RunStore.update(context, updated) }
                editingRun = null
            },
            onDismiss = { editingRun = null }
        )
    }

    @Suppress("AssignedValueIsNeverRead")
    editingVisit?.let { visit ->
        EditVisitDialog(
            visit = visit,
            showPeople = visit.id !in visitWindowTotals,
            onSave = { updated ->
                scope.launch { VisitStore.update(context, updated) }
                editingVisit = null
            },
            onDismiss = { editingVisit = null }
        )
    }

    @Suppress("AssignedValueIsNeverRead")
    if (adding) {
        AddRunDialog(
            onSave = { run ->
                scope.launch { RunStore.addHistorical(context, run) }
                adding = false
            },
            onDismiss = { adding = false }
        )
    }

    @Suppress("AssignedValueIsNeverRead")
    if (addingVisit) {
        AddVisitDialog(
            onSave = { visit ->
                scope.launch { VisitStore.add(context, visit) }
                addingVisit = false
            },
            onDismiss = { addingVisit = false }
        )
    }

    @Suppress("AssignedValueIsNeverRead")
    if (pickingFrom) {
        DatePickDialog(
            initial = customFrom,
            onConfirm = { customFrom = it },
            onDismiss = { pickingFrom = false }
        )
    }

    @Suppress("AssignedValueIsNeverRead")
    if (pickingTo) {
        DatePickDialog(
            initial = customTo,
            onConfirm = { customTo = it },
            onDismiss = { pickingTo = false }
        )
    }
}

/** "On site 9:12 AM – 11:40 AM (2:28:00)", or "Arrived 9:12 AM · still on site". */
private fun visitText(visit: Visit, timeFormat: SimpleDateFormat): String {
    val arrived = timeFormat.format(Date(visit.arrivedAt))
    val departed = visit.departedAt ?: return "Arrived $arrived · still on site"
    val length = formatClock(departed - visit.arrivedAt)
    return "On site $arrived – ${timeFormat.format(Date(departed))} ($length)"
}

/**
 * Picks any number of jobs; none picked means all jobs. Typing narrows the list, and the
 * menu stays open so several can be ticked. The picked jobs show as chips underneath.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun JobFilter(names: List<String>, selected: List<String>, onChange: (List<String>) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    val matches = if (query.isBlank()) names
    else names.filter { it.ifBlank { "Unnamed job" }.contains(query.trim(), ignoreCase = true) }
    fun isPicked(name: String) = selected.any { it.equals(name, ignoreCase = true) }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = {
            @Suppress("AssignedValueIsNeverRead")
            expanded = it
        }) {
            OutlinedTextField(
                value = query,
                onValueChange = {
                    query = it.take(40)
                    expanded = true
                },
                label = { Text("Jobs") },
                placeholder = {
                    Text(if (selected.isEmpty()) "All jobs" else "Search to add a job")
                },
                singleLine = true,
                trailingIcon = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (query.isNotEmpty()) {
                            IconButton(onClick = { query = "" }) {
                                Icon(Icons.Default.Close, contentDescription = "Clear search")
                            }
                        }
                        ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded)
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryEditable)
            )
            ExposedDropdownMenu(
                expanded = expanded,
                onDismissRequest = {
                    expanded = false
                    query = ""
                }
            ) {
                matches.forEach { name ->
                    val picked = isPicked(name)
                    DropdownMenuItem(
                        text = { Text(name.ifBlank { "Unnamed job" }) },
                        leadingIcon = { Checkbox(checked = picked, onCheckedChange = null) },
                        onClick = {
                            onChange(
                                if (picked) selected.filterNot { it.equals(name, ignoreCase = true) }
                                else selected + name
                            )
                        }
                    )
                }
                if (matches.isEmpty()) {
                    DropdownMenuItem(text = { Text("No matching jobs") }, onClick = {}, enabled = false)
                }
            }
        }

        if (selected.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                selected.forEach { name ->
                    val shown = name.ifBlank { "Unnamed job" }
                    InputChip(
                        selected = true,
                        onClick = { onChange(selected - name) },
                        label = { Text(shown) },
                        trailingIcon = {
                            Icon(
                                Icons.Default.Close,
                                contentDescription = "Remove $shown",
                                modifier = Modifier.size(InputChipDefaults.IconSize)
                            )
                        }
                    )
                }
                if (selected.size > 1) {
                    TextButton(onClick = { onChange(emptyList()) }) { Text("Clear") }
                }
            }
        }
    }
}

/** Picks any number of window types; the menu stays open so several can be ticked. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TypeFilter(
    options: List<Pair<Long, String>>,
    selected: List<Pair<Long, String>>,
    onChange: (Set<Long>) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val selectedIds = selected.map { it.first }.toSet()
    val label = when {
        selected.isEmpty() -> "All types"
        selected.size <= 2 -> selected.joinToString(", ") { it.second }
        else -> "${selected.size} types"
    }

    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = {
            @Suppress("AssignedValueIsNeverRead")
            expanded = it
        }
    ) {
        OutlinedTextField(
            value = label,
            onValueChange = {},
            readOnly = true,
            singleLine = true,
            label = { Text("Window types") },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text("All types") },
                leadingIcon = { Checkbox(checked = selectedIds.isEmpty(), onCheckedChange = null) },
                onClick = { onChange(emptySet()) }
            )
            options.forEach { (id, name) ->
                DropdownMenuItem(
                    text = { Text(name) },
                    leadingIcon = { Checkbox(checked = id in selectedIds, onCheckedChange = null) },
                    onClick = {
                        onChange(if (id in selectedIds) selectedIds - id else selectedIds + id)
                    }
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T> FilterDropdown(
    label: String,
    selectedLabel: String,
    options: List<Pair<T, String>>,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(false) }

    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = {
            @Suppress("AssignedValueIsNeverRead")
            expanded = it
        },
        modifier = modifier
    ) {
        OutlinedTextField(
            value = selectedLabel,
            onValueChange = {},
            readOnly = true,
            singleLine = true,
            label = { Text(label) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { (value, text) ->
                DropdownMenuItem(
                    text = { Text(text) },
                    onClick = { onSelect(value); expanded = false }
                )
            }
        }
    }
}

@Composable
private fun SummaryCard(
    summary: RunSummary,
    personName: String?,
    expanded: Boolean,
    onToggle: () -> Unit
) {
    val diff = summary.avgDiffMs
    val diffText = (if (diff >= 0) "+" else "−") + formatClock(abs(diff))

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            val runs = "${summary.count} run${if (summary.count == 1) "" else "s"}"
            // Closed, only this line shows.
            CollapsibleHeader(
                title = if (personName == null) "Summary · $runs" else "$personName · $runs",
                expanded = expanded,
                onToggle = onToggle,
                label = "summary",
                titleStyle = MaterialTheme.typography.titleMedium
            )
            if (!expanded) return@Column
            if (summary.fullRunCount > 0) {
                val note =
                    if (summary.fullRunCount == summary.count) ""
                    else " (${summary.fullRunCount} complete runs with an estimate)"
                Text("Avg estimate ${formatClock(summary.avgPlannedMs)}$note")
                Text("Avg actual ${formatClock(summary.avgActualMs)} ($diffText vs estimate)")
            }
            summary.overallPace?.let {
                Text(
                    if (personName == null) "Crew pace %.1f windows/hr".format(it)
                    else "$personName's pace %.1f windows/hr".format(it)
                )
            }
            summary.visitPace?.let {
                Text("On-site pace %.1f windows/hr".format(it))
            }
            summary.windowsPerDay?.let {
                val days = "${summary.workDays} day${if (summary.workDays == 1) "" else "s"}"
                Text("Avg %.1f windows/day ($days worked)".format(it))
            }
            // Only worth showing when it differs, i.e. at least one run had more than one person.
            val crewPace = summary.overallPace
            val perPerson = summary.perPersonPace
            if (crewPace != null && perPerson != null && abs(crewPace - perPerson) >= 0.05) {
                Text("Per person %.1f windows/hr".format(perPerson))
            }
        }
    }
}

@Composable
private fun RunCard(
    run: Run,
    visit: Visit?,
    date: String,
    timeFormat: SimpleDateFormat,
    onEdit: () -> Unit,
    onEditVisit: () -> Unit,
    onDelete: () -> Unit,
    visitWindows: Int
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        run.jobName.ifBlank { "Unnamed job" },
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(date, style = MaterialTheme.typography.bodySmall)
                    if (run.isPartial) {
                        Text(
                            "Partial job",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.tertiary
                        )
                    }
                }
                Row {
                    IconButton(onClick = onEdit) {
                        Icon(Icons.Default.Edit, contentDescription = "Edit run")
                    }
                    IconButton(onClick = onDelete) {
                        Icon(Icons.Default.Delete, contentDescription = "Delete run")
                    }
                }
            }
            RunDetails(run)
            if (visit != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        visitText(visit, timeFormat),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onEditVisit) { Text("Edit visit") }
                }
                OnSitePace(visit, visitWindows)
            }
        }
    }
}

/** A run's times, windows, types and crew: everything on its card below the title. */
@Composable
private fun RunDetails(run: Run) {
    // The estimate covered the full job, so only compare it when everything was done.
    val diffText = if (run.isPartial || run.plannedMs <= 0L) "" else {
        val diff = run.actualMs - run.plannedMs
        " (" + (if (diff >= 0) "+" else "−") + formatClock(abs(diff)) + ")"
    }

    val interiorText =
        if (run.interior < run.plannedInterior) "${run.interior} of ${run.plannedInterior} interior"
        else "${run.interior} interior"
    val exteriorText =
        if (run.exterior < run.plannedExterior) "${run.exterior} of ${run.plannedExterior} exterior"
        else "${run.exterior} exterior"

    Column {
        Text(
            if (run.plannedMs > 0) {
                "Estimate ${formatClock(run.plannedMs)} · Actual ${formatClock(run.actualMs)}$diffText"
            } else {
                "Stopwatch · Actual ${formatClock(run.actualMs)}"
            },
            style = MaterialTheme.typography.bodyMedium
        )
        val pace = run.actualPace?.let { " · %.1f windows/hr".format(it) } ?: ""
        Text(
            "$interiorText · $exteriorText$pace",
            style = MaterialTheme.typography.bodyMedium
        )
        val breakdown = Breakdown.decode(run.breakdown)
        if (breakdown.size > 1) {
            Text(Breakdown.describe(breakdown), style = MaterialTheme.typography.bodySmall)
        }
        val crew = Crew.decode(run.crew)
        if (crew.size > 1) {
            crew.forEach { member ->
                // Pace is windows over the time they were there.
                val presentMs = member.presentMs(run.actualMs)
                val pace = if (presentMs > 0 && member.windows > 0)
                    " · %.1f/hr".format(member.windows * 3_600_000.0 / presentMs)
                else ""
                val away = buildList {
                    if (member.startMs > 0) add("from ${formatClock(member.startMs)}")
                    member.endMs?.let { add("until ${formatClock(it)}") }
                    member.away.forEach {
                        add("away ${formatClock(it.fromMs)}–${formatClock(it.toMs)}")
                    }
                }.joinToString(" ")
                Text(
                    "${member.name}: ${member.windows} windows$pace" +
                            if (away.isNotEmpty()) " ($away)" else "",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }
}

/** Windows per hour of time on site, once the departure is marked. */
@Composable
private fun OnSitePace(visit: Visit, visitWindows: Int) {
    val onSite = visit.departedAt?.let { it - visit.arrivedAt }
    if (onSite != null && onSite > 0 && visitWindows > 0) {
        Text(
            "On-site pace %.1f windows/hr".format(visitWindows * 3_600_000.0 / onSite),
            style = MaterialTheme.typography.bodySmall
        )
    }
}

/**
 * A visit with several runs: the visit's times, pace and people once at the top, then a
 * sub-card per shown run, oldest first. Tinted so it stands apart from single-run cards.
 */
@Composable
private fun MultiRunVisitCard(
    entry: HistoryEntry.MultiRunVisitEntry,
    peopleNames: List<String>,
    date: String,
    timeFormat: SimpleDateFormat,
    visitWindows: Int,
    onEditVisit: () -> Unit,
    onDeleteVisit: () -> Unit,
    onEditRun: (Run) -> Unit,
    onDeleteRun: (Run) -> Unit
) {
    val visit = entry.visit
    val total = entry.allRuns.size
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        visit.jobName.ifBlank { "Unnamed job" },
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        if (entry.runs.size == total) "$date · $total runs"
                        else "$date · ${entry.runs.size} of $total runs shown",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                Row {
                    IconButton(onClick = onEditVisit) {
                        Icon(Icons.Default.Edit, contentDescription = "Edit visit")
                    }
                    // Its runs are kept and go back to being cards of their own.
                    IconButton(onClick = onDeleteVisit) {
                        Icon(Icons.Default.Delete, contentDescription = "Delete visit")
                    }
                }
            }
            Column {
                Text(visitText(visit, timeFormat), style = MaterialTheme.typography.bodyMedium)
                OnSitePace(visit, visitWindows)
                if (peopleNames.isNotEmpty()) {
                    Text(peopleNames.joinToString(), style = MaterialTheme.typography.bodySmall)
                }
            }
            entry.runs.forEach { run ->
                OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(start = 12.dp, end = 4.dp, bottom = 12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    timeFormat.format(Date(run.startedAt)),
                                    style = MaterialTheme.typography.titleSmall
                                )
                                if (run.isPartial) {
                                    Text(
                                        "Partial job",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.tertiary
                                    )
                                }
                            }
                            IconButton(onClick = { onEditRun(run) }) {
                                Icon(Icons.Default.Edit, contentDescription = "Edit run")
                            }
                            IconButton(onClick = { onDeleteRun(run) }) {
                                Icon(Icons.Default.Delete, contentDescription = "Delete run")
                            }
                        }
                        RunDetails(run)
                    }
                }
            }
        }
    }
}

@Composable
private fun VisitCard(
    visit: Visit,
    peopleNames: List<String>,
    date: String,
    timeFormat: SimpleDateFormat,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        visit.jobName.ifBlank { "Unnamed job" },
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(date, style = MaterialTheme.typography.bodySmall)
                    Text(
                        "No run",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.tertiary
                    )
                }
                Row {
                    IconButton(onClick = onEdit) {
                        Icon(Icons.Default.Edit, contentDescription = "Edit visit")
                    }
                    IconButton(onClick = onDelete) {
                        Icon(Icons.Default.Delete, contentDescription = "Delete visit")
                    }
                }
            }
            Text(visitText(visit, timeFormat), style = MaterialTheme.typography.bodyMedium)
            if (peopleNames.isNotEmpty()) {
                Text(peopleNames.joinToString(), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}