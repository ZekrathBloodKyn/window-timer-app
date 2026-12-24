package dev.wolsey.windowtimer.ui.timer

import android.app.Application
import android.content.Intent
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import dev.wolsey.windowtimer.alerts.Alerts
import dev.wolsey.windowtimer.data.Breakdown
import dev.wolsey.windowtimer.data.Crew
import dev.wolsey.windowtimer.data.CrewMember
import dev.wolsey.windowtimer.data.TypeCount
import dev.wolsey.windowtimer.data.db.Job
import dev.wolsey.windowtimer.data.db.JobKind
import dev.wolsey.windowtimer.data.db.JobNote
import dev.wolsey.windowtimer.data.db.SavedCrew
import dev.wolsey.windowtimer.data.db.Visit
import dev.wolsey.windowtimer.data.store.JobNoteStore
import dev.wolsey.windowtimer.data.store.JobStore
import dev.wolsey.windowtimer.data.store.PersonStore
import dev.wolsey.windowtimer.data.store.SavedCrewStore
import dev.wolsey.windowtimer.data.store.TypeStore
import dev.wolsey.windowtimer.data.store.VisitStore
import dev.wolsey.windowtimer.data.sync.SyncAccount
import dev.wolsey.windowtimer.timer.ActiveRun
import dev.wolsey.windowtimer.timer.Availability
import dev.wolsey.windowtimer.timer.AvailabilityCodec
import dev.wolsey.windowtimer.timer.IntervalSettings
import dev.wolsey.windowtimer.timer.InviteRules
import dev.wolsey.windowtimer.timer.Invites
import dev.wolsey.windowtimer.timer.SessionAction
import dev.wolsey.windowtimer.timer.SessionLink
import dev.wolsey.windowtimer.timer.TimerService
import dev.wolsey.windowtimer.timer.formatClock
import dev.wolsey.windowtimer.timer.interiorMillis
import dev.wolsey.windowtimer.timer.totalMillis
import dev.wolsey.windowtimer.ui.NameCheckedEditor
import dev.wolsey.windowtimer.ui.saveThenToast
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The Timer screen's state and what its buttons do. It belongs to the Timer's back stack
 * entry, which stays at the bottom while other screens are open, so what's been entered
 * stays too; [SavedStateHandle] keeps it if Android kills the app in the background.
 *
 * Saves go through the stores, which finish them even if the app moves on (see
 * outlivingCaller). This class's own coroutines are for the screen and stop with it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TimerViewModel(
    private val app: Application,
    private val handle: SavedStateHandle
) : AndroidViewModel(app) {

    /**
     * What's been entered. Compose state rather than a flow, so the text fields that edit it
     * read their changes back straight away; what's worked out from it goes through [state].
     */
    var inputs: TimerInputs by mutableStateOf(restoreInputs())
        private set
    private val inputsFlow = snapshotFlow { inputs }

    /** Read from the service while the screen is watching, a few times a second. */
    private val service = MutableStateFlow(ServiceState.now())

    private val types = TypeStore.types(app)
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    private val people = PersonStore.people(app)
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    private val jobs = JobStore.jobs(app)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_AFTER_MS), emptyList())
    private val openVisit = inputsFlow.map { it.run.jobName }.distinctUntilChanged()
        .flatMapLatest { VisitStore.openVisit(app, it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_AFTER_MS), null)

    /** The time now, refreshed twice a minute, for turning picked clock times into offsets. */
    private val clock = flow {
        while (true) {
            emit(System.currentTimeMillis())
            delay(30_000)
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_AFTER_MS), System.currentTimeMillis())

    /** Read again each time the screen opens, so changes made in Settings apply. */
    private val plan = MutableStateFlow(IntervalSettings.load(app))
    private val interrupted = MutableStateFlow<InterruptedRun?>(null)
    private val reminders = MutableStateFlow<JobReminders?>(null)

    /** The state built from every source's latest value. */
    private fun current(): TimerUiState = timerUiState(
        inputs = inputs,
        service = service.value,
        data = TimerData(types.value, people.value, jobs.value, openVisit.value),
        clockNow = clock.value,
        plan = plan.value,
        interrupted = interrupted.value,
        reminders = reminders.value
    )

    /** Every source is a StateFlow, so any change rebuilds the state from their latest values. */
    val state: StateFlow<TimerUiState> =
        combine(
            listOf<Flow<Any?>>(
                inputsFlow, service, types, people, jobs, openVisit, clock, plan, interrupted, reminders
            )
        ) { current() }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_AFTER_MS), current())

    /** The notes and reminders of the saved job whose name is entered, if there is one. */
    val notes: StateFlow<List<JobNote>> = state.map { it.existingJob?.id }.distinctUntilChanged()
        .flatMapLatest { id -> if (id == null) flowOf(emptyList()) else JobNoteStore.forJob(app, id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_AFTER_MS), emptyList())

    /** The saved crews offered as chips, and saving the picked crew as a new one. */
    val crews: StateFlow<List<SavedCrew>> = SavedCrewStore.crews(app)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_AFTER_MS), emptyList())
    val crewEditor = NameCheckedEditor<SavedCrew>(viewModelScope) { SavedCrewStore.save(app, it) }

    /** Whether the run is shared with the crew's phones. */
    val sharing: StateFlow<SessionLink.Sharing> = SessionLink.sharing

    /** Crew timers running on the server that this phone could join, while it isn't timing. */
    private val _joinable = MutableStateFlow<List<JoinOffer>>(emptyList())

    /** This screen just started a run: its crew and times go to the shared timer once it's going. */
    private var startedHere = false
    val joinable: StateFlow<List<JoinOffer>> = _joinable

    /** Invites to this phone's person, to runs on other phones. */
    val incoming: StateFlow<List<Invites.Incoming>> = Invites.incoming

    /** The invite whose run this phone joined, while that run lasts. */
    val joinedFromInvite: StateFlow<String?> = Invites.joinedFrom

    init {
        // Poll the service only while the screen's state is being watched.
        viewModelScope.launch {
            service.subscriptionCount.map { it > 0 }.distinctUntilChanged().collectLatest { watched ->
                while (watched) {
                    service.value = ServiceState.now()
                    delay(250)
                }
            }
        }
        // Look for crew timers to join, while the screen is watched and nothing is running.
        viewModelScope.launch {
            service.subscriptionCount.map { it > 0 }.distinctUntilChanged().collectLatest { watched ->
                while (watched) {
                    _joinable.value = if (TimerService.running) emptyList()
                    else SessionLink.activeSessions(app)
                        // One this phone is invited to has its own card.
                        .filter { s ->
                            Invites.incoming.value.filter { it.handled == null || it.handled == Invites.Handled.ASKED }
                                .none { InviteRules.sameJob(it.invite.jobName, s.jobName) || it.invite.sessionId == s.id }
                        }
                        .map { s ->
                            JoinOffer(s, people.value.firstOrNull { it.userId == s.startedBy && s.startedBy.isNotEmpty() }?.name)
                        }
                    delay(JOIN_POLL_MS)
                }
            }
        }
        // Invites, both ways, while the screen is watched.
        viewModelScope.launch {
            service.subscriptionCount.map { it > 0 }.distinctUntilChanged().collectLatest { watched ->
                while (watched) {
                    Invites.poll(app)
                    takeDeclines()
                    fillInvitedJob()
                    if (Invites.unhandled().isNotEmpty() && !TimerService.waiting) Invites.startWaiting(app)
                    delay(JOIN_POLL_MS)
                }
            }
        }
        // What other phones enter for the shared run shows here too.
        viewModelScope.launch {
            SessionLink.remote.collect { s ->
                // Only when it differs: following rewrites the count rows, which would upset typing.
                if (s != null && (s.inputs != inputs.run.toSession() || s.jobName != inputs.run.jobName)) {
                    update(share = false) { it.copy(run = it.run.following(s), stopwatchMode = s.stopwatch) }
                    // Someone joined, left or arrived, or the counts changed, on another phone:
                    // a new estimate, the same one that phone works out.
                    retimeFromAvailability()
                }
            }
        }
        // The Standard row is always there to start with.
        viewModelScope.launch {
            types.collect { list ->
                val standard = list.firstOrNull { it.isStandard }
                if (standard != null && inputs.run.rows.isEmpty()) {
                    updateRun { it.copy(rows = listOf(CountRow(standard.id, standard.name))) }
                }
            }
        }
        // Start with the crew from the last run, or just "Me" the first time.
        viewModelScope.launch {
            people.collect { list ->
                // A run that ended while the app was closed: put its starting crew back.
                if (list.isNotEmpty()) restoreStartingCrew()
                // Not while running: a shared run's crew may be people this phone hasn't received yet.
                if (list.isNotEmpty() && !TimerService.running && list.none { it.id in inputs.run.crewIds }) {
                    val last = PersonStore.lastCrewIds(app).filter { id -> list.any { it.id == id } }
                    updateRun {
                        it.copy(crewIds = last.ifEmpty { listOfNotNull(list.firstOrNull { p -> p.isOwner }?.id) })
                    }
                }
            }
        }
    }

    // ---- Screen events -----------------------------------------------------------------

    /** The screen has opened: re-read the alert settings and look for an interrupted run. */
    fun onScreenShown() {
        plan.value = IntervalSettings.load(app)
        interrupted.value = if (TimerService.running) null
        else ActiveRun.loadService(app)?.let { InterruptedRun(it, ActiveRun.elapsedNow(app, it)) }
    }

    /**
     * The service started or stopped a run, or the screen opened during one. While one is
     * going, keep what was entered for it saved, and re-estimate from who's here now.
     */
    fun onRunningChanged(running: Boolean) {
        if (!running) {
            restoreStartingCrew()
            return
        }
        interrupted.value = null
        _joinable.value = emptyList()
        RunInputs.save(app, inputs.run)
        // Only for a run this screen started: one joined, or started elsewhere, keeps its own.
        if (startedHere) SessionLink.shareStartInputs(app, inputs.run.toSession())
        // Whoever was invited is told which shared timer to join: for a run started here,
        // everyone with an account on its crew. Joining someone else's run, this phone's own
        // invites are for a run that won't start.
        if (startedHere) SessionLink.runId()?.let { id -> Invites.runStarted(app, id, inputs.run.jobName, inputs.run.crewIds) }
        else Invites.forgetPlan(app)
        // A run just joined: what's entered here is still this phone's own until the shared
        // crew and counts arrive, and they re-estimate when they do.
        val shared = SessionLink.current(app)
        val behind = !startedHere && shared != null && shared.inputs != inputs.run.toSession()
        startedHere = false
        if (!behind) retimeFromAvailability()
    }

    // ---- What's entered ----------------------------------------------------------------

    /** Changes the job name as typed. Picking a saved job from the list is [pickJob]. */
    fun setJobName(name: String) {
        updateRun { it.copy(jobName = name) }
        if (!TimerService.running) Invites.jobChanged(app, name)
    }

    /** Changes the address. */
    fun setAddress(address: String) = updateRun { it.copy(address = address) }

    /** Switches between a countdown and a stopwatch, before the run starts. */
    fun setStopwatchMode(on: Boolean) = update { it.copy(stopwatchMode = on) }

    /** Whether Save job saves it as a construction job. */
    fun setSaveAsConstruction(on: Boolean) = update { it.copy(saveAsConstruction = on) }

    /**
     * Sweeping visit: before arrival it's what the arrival is marked as; once arrived, it
     * changes the open visit.
     */
    fun setSweeping(on: Boolean) {
        val visit = openVisit.value
        if (visit == null) update { it.copy(sweepingArrival = on) }
        else app.saveThenToast(if (on) "Marked as sweeping" else "No longer sweeping") {
            VisitStore.setSweeping(app, visit.id, on)
        }
    }

    /** Rows changed on the screen; the checklist starts over. */
    fun setRows(rows: List<CountRow>) {
        updateRun { it.copy(rows = rows) }
        resetChecks()
    }

    /** The full-screen counter set one row's count. */
    fun setCount(typeId: String, kind: WindowKind, count: Int) {
        setRows(inputs.run.rows.map {
            when {
                it.typeId != typeId -> it
                kind == WindowKind.INTERIOR -> it.copy(interior = count.toString())
                else -> it.copy(exterior = count.toString())
            }
        })
    }

    /** Fills in a saved job, and shows any reminders waiting for it. */
    fun pickJob(job: Job) {
        val standard = types.value.firstOrNull { it.isStandard }
        updateRun {
            it.copy(
                jobName = job.name,
                address = job.address,
                rows = Breakdown.resolve(job.breakdown, job.interior, job.exterior, standard)
                    .toRows()
                    .ifEmpty { listOfNotNull(standard?.let { s -> CountRow(s.id, s.name) }) }
            )
        }
        if (!TimerService.running) Invites.jobChanged(app, job.name)
        resetChecks()
        viewModelScope.launch {
            val waiting = JobNoteStore.pendingReminders(app, job.id)
            if (waiting.isNotEmpty()) reminders.value = JobReminders(job.name, waiting)
        }
    }

    /**
     * A crew picked on the chips is who's at the job's open visit, until a run is saved to
     * it; the crew loaded when the screen opens isn't, so it can't overwrite a visit.
     * [fromCrewChips] starts the checklist over, as picking people changes the estimate.
     */
    fun setCrew(ids: List<String>, fromCrewChips: Boolean) {
        val before = inputs.run.crewIds
        updateRun { it.copy(crewIds = ids) }
        if (!TimerService.running) {
            Invites.crewChanged(app, before, ids, inputs.run.jobName)
            viewModelScope.launch {
                val me = SyncAccount.currentAuth(app)?.userId ?: return@launch
                val told = people.value.filter { p -> p.id in ids && p.id !in before && !p.userId.isNullOrEmpty() && p.userId != me }
                if (told.isNotEmpty()) toast("${told.joinToString { it.name }}: told. Their phone joins at Start once they've marked their arrival")
            }
        }
        openVisit.value?.let { visit ->
            val people = visitPeople(visit, added = ids - before.toSet(), removed = before - ids.toSet())
            viewModelScope.launch { VisitStore.setPeopleIfNoRuns(app, visit.id, people) }
        }
        if (fromCrewChips) resetChecks()
    }

    /**
     * Adds someone to the crew of the run in progress, arriving now: for a crew member
     * without the app, who can't join the shared timer themselves. One change, shared with the
     * crew's timer like any other, and the estimate follows. Their times can be changed after
     * with the pencil on their chip.
     */
    fun addToRun(id: String) {
        val s = current()
        if (!s.running || id in inputs.run.crewIds) return
        // At least 1 ms: a start of 0 means "here from the start".
        val arrived = Availability(startMs = s.elapsedMs.coerceAtLeast(1L))
        val times = AvailabilityCodec.decode(inputs.run.availability) + (id to arrived)
        updateRun { it.copy(crewIds = it.crewIds + id, availability = AvailabilityCodec.encode(times)) }
        openVisit.value?.let { visit ->
            val people = visitPeople(visit, added = listOf(id), removed = emptyList())
            viewModelScope.launch { VisitStore.setPeopleIfNoRuns(app, visit.id, people) }
        }
        retimeFromAvailability()
        Invites.addedToRun(app, id)
        people.value.firstOrNull { it.id == id }?.let { toast("${it.name} added, arriving now") }
    }

    /** New arrival and leaving times; while running, the estimate follows them. */
    fun setAvailability(map: Map<String, Availability>) {
        updateRun { it.copy(availability = AvailabilityCodec.encode(map)) }
        retimeFromAvailability()
    }

    /**
     * Turns "times unknown" on or off for the person [id]: on shows Arrived and Left buttons for
     * them.
     */
    fun setUnknown(id: String, on: Boolean) {
        val ids = current().unknownIds
        updateRun { it.copy(unknownIds = (if (on) ids + id else ids - id).joinToString(",")) }
    }

    // ---- Saves -------------------------------------------------------------------------

    /**
     * Marks arrival at the job now, with the crew picked, as a sweeping visit if that's switched
     * on.
     */
    fun markArrival() {
        val run = inputs.run
        val me = people.value.firstOrNull { it.isOwner }?.id
        val visit = openVisit.value
        if (visit != null && me != null && me !in visit.personIds) {
            // The crew's visit, marked on another phone: this phone's person arrives at it.
            app.saveThenToast("Arrival marked") { VisitStore.addPerson(app, visit.id, me) }
            return
        }
        val present = run.crewIds.filter { id -> id in people.value.map { it.id } && !ownPhone(id) }
        val sweeping = inputs.sweepingArrival
        // The next arrival starts as an ordinary one again.
        update { it.copy(sweepingArrival = false) }
        app.saveThenToast("Arrival marked") { VisitStore.markArrival(app, run.jobName, present, sweeping) }
    }

    /** A crew member with the app on their own phone: they mark their own arrival there. */
    private fun ownPhone(id: String): Boolean =
        people.value.firstOrNull { it.id == id }?.let { !it.isOwner && !it.userId.isNullOrEmpty() } == true

    /**
     * Who's at [visit] after the crew chips [added] and [removed] people. Only those change,
     * so another phone's crew on a shared visit stays, and crew members with the app on their
     * own phone are neither added nor taken off: they mark their own arrival.
     */
    private fun visitPeople(visit: Visit, added: List<String>, removed: List<String>): List<String> {
        val known = people.value.map { it.id }.toSet()
        val gone = removed.filter { !ownPhone(it) }.toSet()
        return (visit.personIds.filter { it !in gone } + added.filter { it in known && !ownPhone(it) }).distinct()
    }

    /**
     * Joins the run of an invite this phone was asked about (not onsite when it started, or
     * busy): from its card, or Start once arrived.
     */
    fun joinInvite(invite: Invites.Incoming) {
        viewModelScope.launch {
            val session = Invites.sessionFor(app, invite.invite)
            if (session == null) {
                toast("Can't find that run right now")
                return@launch
            }
            Invites.markJoined(app, invite.invite.id)
            joinCrewTimer(JoinOffer(session, invite.fromName))
        }
    }

    /** Marks departure from [visit] now. */
    fun markDeparture(visit: Visit) {
        app.saveThenToast("Departure marked") { VisitStore.markDeparture(app, visit) }
    }

    /** From the job-name dropdown. */
    fun deleteJob(job: Job) {
        viewModelScope.launch { JobStore.delete(app, job) }
    }

    /** Adds a note, or a reminder, to the saved job with this name. */
    fun addNote(text: String, isReminder: Boolean) {
        val job = state.value.existingJob ?: return
        viewModelScope.launch { JobNoteStore.add(app, job.id, text, isReminder) }
    }

    /** Deletes a note. */
    fun deleteNote(note: JobNote) {
        viewModelScope.launch { JobNoteStore.delete(app, note) }
    }

    /** Saves the job with its counts and address, as a construction job if that's switched on. */
    fun saveJob() {
        val s = current()
        val name = s.inputs.run.jobName.trim()
        val job = Job(
            name = name,
            interior = s.interiorCount,
            exterior = s.exteriorCount,
            savedAt = System.currentTimeMillis(),
            address = s.inputs.run.address.trim(),
            breakdown = Breakdown.encode(s.counts),
            kind = if (s.inputs.saveAsConstruction) JobKind.CONSTRUCTION else JobKind.STANDARD
        )
        app.saveThenToast("Saved \"$name\"") { JobStore.save(app, job) }
    }

    /** Marks the reminders shown as done, so they don't come back. */
    fun remindersDone() {
        val waiting = reminders.value ?: return
        reminders.value = null
        viewModelScope.launch { JobNoteStore.markDone(app, waiting.notes) }
    }

    /** Hides the reminders shown until the job is next picked. */
    fun remindersLater() {
        reminders.value = null
    }

    // ---- The run -----------------------------------------------------------------------

    /**
     * Starts the run: saves the crew for next time, fixes people's clock times against the start,
     * and starts the timer service with the estimate.
     */
    fun start() {
        val s = current()
        PersonStore.saveLastCrew(app, s.crew.map { it.id })
        PersonStore.saveStartingCrew(app, s.crew.map { it.id })

        // Fix picked clock times against the real start time.
        val startNow = System.currentTimeMillis()
        val frozen = s.presence.mapValues { it.value.resolve(startNow) }
        updateRun { it.copy(availability = AvailabilityCodec.encode(frozen)) }

        startedHere = true
        ContextCompat.startForegroundService(
            app,
            serviceIntent(TimerService.ACTION_START)
                .putExtra(TimerService.EXTRA_TOTAL_MS, totalMillis(s.counts, s.data.types, s.crew, frozen))
                .putExtra(TimerService.EXTRA_INTERIOR_MS, interiorMillis(s.counts, s.data.types, s.crew, frozen))
                .putExtra(TimerService.EXTRA_JOB_NAME, s.inputs.run.jobName.trim())
                .putExtra(TimerService.EXTRA_INTERIOR, s.interiorCount)
                .putExtra(TimerService.EXTRA_EXTERIOR, s.exteriorCount)
                .putExtra(TimerService.EXTRA_BREAKDOWN, Breakdown.encode(s.counts))
                .putExtra(TimerService.EXTRA_STOPWATCH, s.isStopwatch)
        )
    }

    /** Pauses the run, or resumes it. */
    fun togglePause() {
        val paused = service.value.paused
        app.startService(
            serviceIntent(if (paused) TimerService.ACTION_RESUME else TimerService.ACTION_PAUSE)
        )
        service.update { it.copy(paused = !paused) }   // the next poll confirms it
    }

    /**
     * Throws the run away. On a shared timer, whoever started it (or an admin) stops it for
     * everyone; anyone else leaves it.
     */
    fun discardRun() {
        app.startService(serviceIntent(TimerService.ACTION_CANCEL))
        Alerts.stop()
        clearRunTimes()
        toast("Run discarded")
    }

    /** Records the run: [done] windows by [members], timed at [elapsedMs] (when Finish was tapped). */
    fun finishRun(done: List<TypeCount>, members: List<CrewMember>, elapsedMs: Long) {
        toast("Recorded ${formatClock(elapsedMs)}")
        app.startService(
            serviceIntent(TimerService.ACTION_FINISH)
                .putExtra(TimerService.EXTRA_ACTUAL_MS, elapsedMs)
                .putExtra(TimerService.EXTRA_DONE_INTERIOR, Breakdown.totalInterior(done))
                .putExtra(TimerService.EXTRA_DONE_EXTERIOR, Breakdown.totalExterior(done))
                .putExtra(TimerService.EXTRA_DONE_BREAKDOWN, Breakdown.encode(done))
                .putExtra(TimerService.EXTRA_DONE_CREW, Crew.encode(members))
        )
        Alerts.stop()
        clearRunTimes()
    }

    /**
     * Planned windows edited mid-run. The service re-times from them and keeps them as the
     * run's planned counts; a stopwatch just records them.
     */
    fun savePlannedRows(rows: List<CountRow>) {
        updateRun { it.copy(rows = rows) }
        val s = current()
        app.startService(
            serviceIntent(TimerService.ACTION_RETIME)
                .putExtra(TimerService.EXTRA_TOTAL_MS, totalMillis(s.counts, s.data.types, s.crew, s.offsets))
                .putExtra(TimerService.EXTRA_INTERIOR_MS, interiorMillis(s.counts, s.data.types, s.crew, s.offsets))
                .putExtra(TimerService.EXTRA_INTERIOR, s.interiorCount)
                .putExtra(TimerService.EXTRA_EXTERIOR, s.exteriorCount)
                .putExtra(TimerService.EXTRA_BREAKDOWN, Breakdown.encode(s.counts))
        )
        toast("Planned windows updated")
    }

    /**
     * "Not me" to invite [id]: the other phone takes this phone's person off its crew. After
     * joining its run, this phone leaves it, recording nothing.
     */
    fun notMe(id: String) {
        Invites.decline(app, id)
        toast("Told them you're not on this one")
    }

    /**
     * Invited to a job with nothing typed here yet: the job's name goes in, so marking
     * arrival is one tap.
     */
    private fun fillInvitedJob() {
        if (TimerService.running || inputs.run.jobName.isNotBlank()) return
        val invited = Invites.incoming.value
            .filter { it.handled == null || it.handled == Invites.Handled.ASKED }
            .map { it.invite.jobName.trim() }.filter { it.isNotEmpty() }.distinct()
        val name = invited.singleOrNull() ?: return
        jobs.value.firstOrNull { InviteRules.sameJob(it.name, name) }?.let { pickJob(it) } ?: setJobName(name)
    }

    /** People who said "Not me" to this phone's invites: off the crew, before the run. */
    private fun takeDeclines() {
        val declines = Invites.takeDeclines(app)
        if (declines.isEmpty() || TimerService.running) return
        val gone = declines.map { it.first }.toSet()
        if (inputs.run.crewIds.any { it in gone }) updateRun { it.copy(crewIds = it.crewIds.filter { id -> id !in gone }) }
        val names = people.value.filter { it.id in gone }.joinToString { it.name }
        if (names.isNotEmpty()) toast("$names said they're not on this one")
    }

    /** Joins a crew timer that's already running, as this phone's person. */
    fun joinCrewTimer(offer: JoinOffer) {
        _joinable.value = emptyList()
        PersonStore.saveStartingCrew(app, inputs.run.crewIds)
        update(share = false) { it.copy(run = it.run.following(offer.session), stopwatchMode = offer.session.stopwatch) }
        ContextCompat.startForegroundService(
            app,
            serviceIntent(TimerService.ACTION_JOIN).putExtra(TimerService.EXTRA_SESSION, offer.session.encode())
        )
    }

    /** Splits this phone's timer back out of the crew's, which it joined automatically. */
    fun keepSeparate() {
        app.startService(serviceIntent(TimerService.ACTION_SEPARATE))
        toast("Timing this phone's run on its own")
    }

    /** Picks up the run that was interrupted. */
    fun resumeInterrupted() {
        interrupted.value = null
        ContextCompat.startForegroundService(app, serviceIntent(TimerService.ACTION_RESTORE))
    }

    /** Throws away the run that was interrupted. */
    fun discardInterrupted() {
        interrupted.value = null
        ActiveRun.clear(app)
        clearRunTimes()
        restoreStartingCrew()
        toast("Run discarded")
    }

    // ---- Helpers -----------------------------------------------------------------------

    /** While running, re-estimate when someone arrives, leaves, or is marked as joining later. */
    private fun retimeFromAvailability() {
        val s = current()
        if (!s.running || s.isStopwatch) return
        val total = totalMillis(s.counts, s.data.types, s.crew, s.offsets)
        if (total <= 0) return
        app.startService(
            serviceIntent(TimerService.ACTION_RETIME)
                .putExtra(TimerService.EXTRA_TOTAL_MS, total)
                .putExtra(TimerService.EXTRA_INTERIOR_MS, interiorMillis(s.counts, s.data.types, s.crew, s.offsets))
        )
    }

    /**
     * The run is over: the crew goes back to who was picked when it started here, or before
     * this phone joined it, so whoever joined or was added mid-run isn't kept for the next
     * one. Not while an interrupted run can still be picked up.
     */
    private fun restoreStartingCrew() {
        if (TimerService.running || ActiveRun.loadService(app) != null) return
        val known = people.value.map { it.id }.toSet()
        if (known.isEmpty()) return
        val ids = PersonStore.takeStartingCrew(app)?.filter { it in known } ?: return
        if (ids.isNotEmpty() && ids != inputs.run.crewIds) updateRun { it.copy(crewIds = ids) }
    }

    /** The run is over: its crew times and "times unknown" switches start over. */
    private fun clearRunTimes() = updateRun { it.copy(availability = "", unknownIds = "") }

    /** The checklist starts over. Ignored by the service while a run is in progress. */
    private fun resetChecks() {
        TimerService.resetFired()
        service.update { it.copy(fired = 0) }
    }

    private fun updateRun(change: (RunInputs) -> RunInputs) = update(share = true) { it.copy(run = change(it.run)) }

    /**
     * Changes what's entered and saves it: for Android, and with the run while one is going.
     * While running, a change made here is shared with the crew's timer ([share]); one that
     * came from it isn't sent back.
     */
    private fun update(share: Boolean = true, change: (TimerInputs) -> TimerInputs) {
        val new = change(inputs)
        if (new == inputs) return
        val before = inputs.run
        inputs = new
        handle[KEY_RUN] = new.run.encode()
        handle[KEY_STOPWATCH] = new.stopwatchMode
        handle[KEY_CONSTRUCTION] = new.saveAsConstruction
        handle[KEY_SWEEPING] = new.sweepingArrival
        if (TimerService.running) {
            RunInputs.save(app, new.run)
            if (share && new.run.toSession() != before.toSession()) {
                SessionLink.act(app, SessionAction.Inputs(new.run.toSession(), before.toSession()))
            }
        }
    }

    /**
     * After Android killed the app, what was entered comes back from [handle]. On a fresh
     * start while a run is saved (after Android killed the app, or after leaving with Back
     * mid-run), it comes back from the saved run. Otherwise the screen starts empty.
     */
    private fun restoreInputs(): TimerInputs {
        val shared = SessionLink.current(app)
        val run = (RunInputs.decode(handle.get<String>(KEY_RUN)) ?: RunInputs.load(app))
            ?.let { if (shared != null && TimerService.running) it.following(shared) else it }
        return TimerInputs(
            run = run ?: TimerInputs().run,
            stopwatchMode = handle[KEY_STOPWATCH] ?: false,
            saveAsConstruction = handle[KEY_CONSTRUCTION] ?: false,
            sweepingArrival = handle[KEY_SWEEPING] ?: false
        )
    }

    private fun serviceIntent(action: String) =
        Intent(app, TimerService::class.java).setAction(action)

    private fun toast(message: String) = Toast.makeText(app, message, Toast.LENGTH_SHORT).show()

    private companion object {
        const val KEY_RUN = "run"
        const val KEY_STOPWATCH = "stopwatch"
        const val KEY_CONSTRUCTION = "construction"
        const val KEY_SWEEPING = "sweeping_arrival"
        /** How long state keeps updating after the screen stops watching, e.g. over a rotation. */
        const val STOP_AFTER_MS = 5_000L
        /** How often to look for crew timers to join while the screen is open. */
        const val JOIN_POLL_MS = 10_000L
    }
}
