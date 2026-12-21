package dev.wolsey.windowtimer.ui.history

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import dev.wolsey.windowtimer.data.db.Run
import dev.wolsey.windowtimer.data.db.Visit
import dev.wolsey.windowtimer.data.store.PersonStore
import dev.wolsey.windowtimer.data.store.RunStore
import dev.wolsey.windowtimer.data.store.TypeStore
import dev.wolsey.windowtimer.data.store.VisitStore
import dev.wolsey.windowtimer.data.summarize
import dev.wolsey.windowtimer.data.visitPeopleFromRuns
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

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
