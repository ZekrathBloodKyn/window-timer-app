package dev.wolsey.windowtimer.ui.history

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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.wolsey.windowtimer.data.db.Run
import dev.wolsey.windowtimer.data.db.Visit
import dev.wolsey.windowtimer.data.visitPeopleFromRuns
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Past runs and visits, with filters and a summary. Its state and edits are in
 * [HistoryViewModel]; this draws them, and keeps only which dialog or menu is open.
 */
@Composable
fun HistoryScreen(onBack: () -> Unit, viewModel: HistoryViewModel = viewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val choices by viewModel.choices.collectAsStateWithLifecycle()
    val filters = state.filters
    val people = state.data.people
    val preset = filters.preset
    val activePerson = state.activePerson

    val dateFormat = remember { SimpleDateFormat("EEE MMM d, h:mm a", Locale.getDefault()) }
    val timeFormat = remember { SimpleDateFormat("h:mm a", Locale.getDefault()) }

    var pickingFrom by remember { mutableStateOf(false) }
    var pickingTo by remember { mutableStateOf(false) }
    var editingRun by remember { mutableStateOf<Run?>(null) }
    var editingVisit by remember { mutableStateOf<Visit?>(null) }
    var adding by remember { mutableStateOf(false) }
    var addMenuOpen by remember { mutableStateOf(false) }
    var addingVisit by remember { mutableStateOf(false) }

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

        if (state.entries.isEmpty()) {
            Text("Nothing yet. Finish a timer or mark an arrival to record something.")
        } else {
            val rangeFormat = remember { SimpleDateFormat("MMM d, yyyy", Locale.getDefault()) }
            CollapsibleHeader(
                title = "Filters",
                expanded = state.filtersOpen,
                onToggle = viewModel::toggleFilters,
                // Closed, it says what the filters are set to, so hidden filters aren't a surprise.
                detail = if (state.filtersOpen) null else filterSummary(
                    timeFrame = if (preset == TimeFramePreset.CUSTOM) {
                        "${rangeFormat.format(Date(filters.customFrom))} – ${rangeFormat.format(Date(filters.customTo))}"
                    } else preset.label,
                    personName = activePerson?.name,
                    jobs = state.activeJobs,
                    typeNames = state.activeTypes.map { it.second }
                )
            )
            AnimatedVisibility(visible = state.filtersOpen) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    JobFilter(
                        names = state.jobNames,
                        selected = state.activeJobs,
                        onChange = viewModel::setJobs
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterDropdown(
                            label = "Time frame",
                            selectedLabel = preset.label,
                            options = TimeFramePreset.entries.map { it to it.label },
                            onSelect = viewModel::setPreset,
                            modifier = Modifier.weight(1f)
                        )
                        if (people.size > 1) {
                            FilterDropdown(
                                label = "Person",
                                selectedLabel = activePerson?.name ?: "Everyone",
                                options = listOf(HistoryFilterState.EVERYONE to "Everyone") +
                                        people.map { it.id to it.name },
                                onSelect = viewModel::setPerson,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    // Only worth offering once more than one type has been recorded.
                    if (state.typeOptions.size > 1) {
                        TypeFilter(
                            options = state.typeOptions,
                            selected = state.activeTypes,
                            onChange = viewModel::setTypes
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
                            ) { Text("From ${rangeFormat.format(Date(filters.customFrom))}") }
                            OutlinedButton(
                                onClick = { pickingTo = true },
                                modifier = Modifier.weight(1f)
                            ) { Text("To ${rangeFormat.format(Date(filters.customTo))}") }
                        }
                    }
                }
            }

            state.summary?.let { summary ->
                SummaryCard(
                    summary = summary,
                    personName = activePerson?.name,
                    expanded = state.summaryOpen,
                    onToggle = viewModel::toggleSummary
                )
            }
            if (state.shown.isEmpty()) Text("Nothing matches these filters.")
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(
                    state.shown,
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
                            onDelete = { viewModel.deleteRun(entry.run) },
                            visitWindows = entry.run.visitId?.let { state.visitWindowTotals[it] }
                                ?: entry.run.windows,
                        )

                        is HistoryEntry.MultiRunVisitEntry -> MultiRunVisitCard(
                            entry = entry,
                            peopleNames = state.names(visitPeopleFromRuns(entry.allRuns, state.ownerId)),
                            date = dateFormat.format(Date(entry.visit.arrivedAt)),
                            timeFormat = timeFormat,
                            visitWindows = state.visitWindowTotals[entry.visit.id] ?: 0,
                            onEditVisit = { editingVisit = entry.visit },
                            onDeleteVisit = { viewModel.deleteVisit(entry.visit) },
                            onEditRun = { editingRun = it },
                            onDeleteRun = viewModel::deleteRun
                        )

                        is HistoryEntry.VisitEntry -> VisitCard(
                            visit = entry.visit,
                            // Names are only worth showing once there's more than one person.
                            peopleNames = state.names(entry.visit.personIdsOr(state.ownerId)),
                            date = dateFormat.format(Date(entry.visit.arrivedAt)),
                            timeFormat = timeFormat,
                            onEdit = { editingVisit = entry.visit },
                            onDelete = { viewModel.deleteVisit(entry.visit) }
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
            choices = choices,
            crewEditor = viewModel.crewEditor,
            onSave = { updated ->
                viewModel.updateRun(updated)
                editingRun = null
            },
            onDismiss = { editingRun = null }
        )
    }

    @Suppress("AssignedValueIsNeverRead")
    editingVisit?.let { visit ->
        EditVisitDialog(
            visit = visit,
            people = choices.people,
            showPeople = visit.id !in state.visitWindowTotals,
            onSave = { updated ->
                viewModel.updateVisit(updated)
                editingVisit = null
            },
            onDismiss = { editingVisit = null }
        )
    }

    @Suppress("AssignedValueIsNeverRead")
    if (adding) {
        AddRunDialog(
            choices = choices,
            crewEditor = viewModel.crewEditor,
            onDeleteJob = viewModel::deleteJob,
            onSave = { run ->
                viewModel.addRun(run)
                adding = false
            },
            onDismiss = { adding = false }
        )
    }

    @Suppress("AssignedValueIsNeverRead")
    if (addingVisit) {
        AddVisitDialog(
            choices = choices,
            onDeleteJob = viewModel::deleteJob,
            onSave = { visit ->
                viewModel.addVisit(visit)
                addingVisit = false
            },
            onDismiss = { addingVisit = false }
        )
    }

    @Suppress("AssignedValueIsNeverRead")
    if (pickingFrom) {
        DatePickDialog(
            initial = filters.customFrom,
            onConfirm = viewModel::setCustomFrom,
            onDismiss = { pickingFrom = false }
        )
    }

    @Suppress("AssignedValueIsNeverRead")
    if (pickingTo) {
        DatePickDialog(
            initial = filters.customTo,
            onConfirm = viewModel::setCustomTo,
            onDismiss = { pickingTo = false }
        )
    }
}
