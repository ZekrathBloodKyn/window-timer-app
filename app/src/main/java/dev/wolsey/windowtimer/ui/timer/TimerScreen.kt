package dev.wolsey.windowtimer.ui.timer

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.wolsey.windowtimer.data.TypeCount
import dev.wolsey.windowtimer.timer.InviteRules
import dev.wolsey.windowtimer.timer.Invites
import dev.wolsey.windowtimer.timer.NOT_HERE_MS
import dev.wolsey.windowtimer.timer.SessionLink
import dev.wolsey.windowtimer.timer.TimerService
import dev.wolsey.windowtimer.ui.jobs.JobNotesSection
import dev.wolsey.windowtimer.ui.jobs.ReminderPopup
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * The main screen: what's being timed, the crew, the estimate and the run's buttons.
 * Its state and what the buttons do are in [TimerViewModel]; this draws them, and keeps
 * only which dialog is open.
 */
@Composable
fun TimerScreen(
    onOpenSettings: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenRoute: () -> Unit,
    onOpenJobs: () -> Unit,
    viewModel: TimerViewModel = viewModel()
) {
    val context = LocalContext.current
    val state by viewModel.state.collectAsStateWithLifecycle()
    val notes by viewModel.notes.collectAsStateWithLifecycle()
    val crews by viewModel.crews.collectAsStateWithLifecycle()
    val sharing by viewModel.sharing.collectAsStateWithLifecycle()
    val joinable by viewModel.joinable.collectAsStateWithLifecycle()
    val incoming by viewModel.incoming.collectAsStateWithLifecycle()
    val joinedFromInvite by viewModel.joinedFromInvite.collectAsStateWithLifecycle()
    // What's typed is read straight from the ViewModel, so text fields never lag behind.
    val inputs = viewModel.inputs
    val run = inputs.run
    val running = state.running

    var confirmCancel by remember { mutableStateOf(false) }
    var confirmNotMe by remember { mutableStateOf<String?>(null) }
    var showFinish by remember { mutableStateOf(false) }
    var finishElapsedMs by remember { mutableLongStateOf(0L) }
    var counterFor by remember { mutableStateOf<Pair<String, WindowKind>?>(null) }
    var editingPlan by remember { mutableStateOf(false) }
    val visitTimeFormat = remember { SimpleDateFormat("EEE h:mm a", Locale.getDefault()) }

    // Ask for notification permission once (Android 13+).
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* The timer works either way; only the notification is hidden if denied. */ }

    LaunchedEffect(Unit) {
        viewModel.onScreenShown()
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(
                context, Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    LaunchedEffect(running) { viewModel.onRunningChanged(running) }

    // Keep the screen on while a timer is actually counting; let it sleep when paused or idle.
    val view = LocalView.current
    DisposableEffect(running, state.paused) {
        view.keepScreenOn = running && !state.paused
        onDispose { view.keepScreenOn = false }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        TimerHeader(onOpenSettings, onOpenJobs, onOpenHistory, onOpenRoute)

        val me = state.data.people.firstOrNull { it.isOwner }?.id
        val visit = state.data.openVisit
        val onsite = visit != null && me != null && me in visit.personIds
        // Arrived at the job of a run this phone was asked to join: Start joins it.
        val startJoins = if (running || !onsite) null else incoming.firstOrNull {
            it.handled == Invites.Handled.ASKED && InviteRules.sameJob(it.invite.jobName, run.jobName)
        }
        InviteCards(
            // Before a run: those still to start, or asked about. During one: those it had to ask about.
            invites = incoming.filter {
                if (running) it.handled == Invites.Handled.ASKED
                else it.handled == null || it.handled == Invites.Handled.ASKED
            },
            running = running,
            onJoin = viewModel::joinInvite,
            onNotMe = viewModel::notMe
        )
        if (!running) JoinCrewTimers(joinable, viewModel::joinCrewTimer)

        ModeChips(
            isStopwatch = state.isStopwatch,
            enabled = !running,
            onStopwatchChange = viewModel::setStopwatchMode
        )

        JobNameField(
            name = run.jobName,
            onNameChange = viewModel::setJobName,
            jobs = state.data.jobs,
            onPick = viewModel::pickJob,
            onDeleteJob = viewModel::deleteJob,
            enabled = !running,
            modifier = Modifier.fillMaxWidth()
        )

        // Notes and reminders for a job that's already saved.
        if (state.existingJob != null) {
            JobNotesSection(notes, viewModel::addNote, viewModel::deleteNote, Modifier.fillMaxWidth())
        }

        AddressField(run.address, viewModel::setAddress, enabled = !running)

        VisitRow(
            visit = state.data.openVisit,
            mine = state.data.openVisit.let { v ->
                v != null && (v.people.isEmpty() || state.data.people.firstOrNull { it.isOwner }?.id in v.personIds)
            },
            timeFormat = visitTimeFormat,
            canArrive = run.jobName.isNotBlank(),
            sweeping = state.data.openVisit?.sweeping ?: inputs.sweepingArrival,
            onSweepingChange = viewModel::setSweeping,
            onArrive = viewModel::markArrival,
            onDepart = viewModel::markDeparture
        )

        // Only shown once there's more than one person to choose from.
        if (state.data.people.size > 1) {
            val personTimes = rememberPersonTimes(
                crew = state.crew,
                availability = state.presence,
                onChange = viewModel::setAvailability,
                running = running,
                elapsedMs = state.elapsedMs,
                unknownIds = state.unknownIds,
                onUnknownChange = viewModel::setUnknown
            )
            CrewChips(
                people = state.data.people,
                selectedIds = run.crewIds,
                onChange = { viewModel.setCrew(it, fromCrewChips = true) },
                enabled = !running,
                canEditTimes = personTimes.canEdit,
                onEditTimes = personTimes.open,
                onAddDuringRun = if (running) { person -> viewModel.addToRun(person.id) } else null
            )
            SavedCrewChips(
                people = state.data.people,
                crews = crews,
                crewEditor = viewModel.crewEditor,
                selectedIds = run.crewIds,
                onChange = { viewModel.setCrew(it, fromCrewChips = false) },
                enabled = !running
            )
            LiveTimes(
                crew = state.crew,
                availability = state.presence,
                onChange = viewModel::setAvailability,
                running = running,
                elapsedMs = state.elapsedMs,
                unknownIds = state.unknownIds
            )
        }

        TypeCountRows(
            rows = run.rows,
            types = state.data.types,
            onRowsChange = viewModel::setRows,
            enabled = !running,
            onCount = { typeId, kind -> counterFor = typeId to kind }
        )
        if (running) {
            OutlinedButton(onClick = { editingPlan = true }, modifier = Modifier.fillMaxWidth()) {
                Text("Edit planned windows")
            }
        }

        SaveJobSection(
            existingJob = state.existingJob,
            saveAsConstruction = inputs.saveAsConstruction,
            onSaveAsConstructionChange = viewModel::setSaveAsConstruction,
            running = running,
            canSave = !running && run.jobName.isNotBlank(),
            onSave = viewModel::saveJob
        )

        EstimateText(
            state.isStopwatch, state.canStart, state.total, state.crew.size,
            state.interiorCount, state.exteriorCount
        )
        ClockText(state.isStopwatch, running, state.paused, state.canStart, state.elapsedMs, state.total)
        if (running) SharingLine(
            sharing,
            viewModel::keepSeparate,
            onNotMe = joinedFromInvite?.let { id -> { confirmNotMe = id } }
        )
        if (!state.isStopwatch) MarkList(
            marks = state.marks,
            windows = state.windows,
            fired = state.service.fired,
            running = running,
            canStart = state.canStart,
            elapsed = state.elapsedMs
        )

        RunButtons(
            running = running,
            paused = state.paused,
            canStart = state.canStart,
            joins = startJoins != null,
            onStart = { startJoins?.let(viewModel::joinInvite) ?: viewModel.start() },
            onPauseToggle = viewModel::togglePause,
            onCancel = { confirmCancel = true },
            onFinish = {
                finishElapsedMs = TimerService.elapsedMs()   // time at the moment of the tap
                showFinish = true
            }
        )
    }

    @Suppress("AssignedValueIsNeverRead")
    if (confirmCancel) {
        val onDiscard = {
            confirmCancel = false
            viewModel.discardRun()
        }
        if (sharing.mode == SessionLink.Mode.SHARED) {
            DiscardSharedRunDialog(sharing.canCancel, onDiscard, onKeep = { confirmCancel = false })
        } else {
            DiscardRunDialog(onDiscard = onDiscard, onKeep = { confirmCancel = false })
        }
    }

    confirmNotMe?.let { id ->
        DiscardSharedRunDialog(
            canCancel = false,
            onDiscard = {
                confirmNotMe = null
                viewModel.notMe(id)
            },
            onKeep = { confirmNotMe = null }
        )
    }

    @Suppress("AssignedValueIsNeverRead")
    if (showFinish) {
        // A stopwatch run has every type on offer, since nothing was planned per type.
        val stopwatchPlanned = state.data.types.map { type ->
            state.counts.firstOrNull { it.typeId == type.id } ?: TypeCount(type.id, type.name, 0, 0)
        }
        FinishFlow(
            planned = if (state.isStopwatch) stopwatchPlanned else state.counts,
            stopwatch = state.isStopwatch,
            crew = state.crew,
            onConfirm = { done, members ->
                showFinish = false
                viewModel.finishRun(done, members, finishElapsedMs)
            },
            onDismiss = { showFinish = false },
            availability = state.offsets.mapValues { (_, a) ->
                if (a.startMs >= NOT_HERE_MS) a.copy(startMs = finishElapsedMs) else a
            },
            elapsedMs = finishElapsedMs,
        )
    }

    @Suppress("AssignedValueIsNeverRead")
    if (editingPlan) {
        EditPlannedDialog(
            rows = run.rows,
            types = state.data.types,
            stopwatch = state.isStopwatch,
            onSave = { newRows ->
                editingPlan = false
                viewModel.savePlannedRows(newRows)
            },
            onDismiss = { editingPlan = false }
        )
    }

    state.reminders?.let { waiting ->
        ReminderPopup(
            jobName = waiting.jobName,
            reminders = waiting.notes,
            onDone = viewModel::remindersDone,
            onLater = viewModel::remindersLater
        )
    }

    val lost = state.interrupted
    if (lost != null && !running) {
        InterruptedRunDialog(
            jobName = lost.snapshot.jobName,
            paused = lost.snapshot.paused,
            elapsedMs = lost.elapsedMs,
            onResume = viewModel::resumeInterrupted,
            onDiscard = viewModel::discardInterrupted
        )
    }

    @Suppress("AssignedValueIsNeverRead")
    counterFor?.let { (typeId, kind) ->
        val row = run.rows.firstOrNull { it.typeId == typeId }
        if (row != null) {
            val kindLabel = if (kind == WindowKind.INTERIOR) "Interior" else "Exterior"
            val current = (if (kind == WindowKind.INTERIOR) row.interior else row.exterior)
                .toIntOrNull() ?: 0
            FullScreenCounter(
                title = "${row.name} · $kindLabel windows",
                count = current,
                onCountChange = { n -> viewModel.setCount(typeId, kind, n) },
                onDone = { counterFor = null }
            )
        }
    }
}
