package dev.wolsey.windowtimer.ui.timer

import dev.wolsey.windowtimer.data.Breakdown
import dev.wolsey.windowtimer.data.TypeCount
import dev.wolsey.windowtimer.data.db.Job
import dev.wolsey.windowtimer.data.db.JobNote
import dev.wolsey.windowtimer.data.db.Person
import dev.wolsey.windowtimer.data.db.Visit
import dev.wolsey.windowtimer.data.db.WindowType
import dev.wolsey.windowtimer.timer.Availability
import dev.wolsey.windowtimer.timer.AvailabilityCodec
import dev.wolsey.windowtimer.timer.IntervalPlan
import dev.wolsey.windowtimer.timer.Mark
import dev.wolsey.windowtimer.timer.ServiceSnapshot
import dev.wolsey.windowtimer.timer.TimerService
import dev.wolsey.windowtimer.timer.buildMarks
import dev.wolsey.windowtimer.timer.interiorMillis
import dev.wolsey.windowtimer.timer.totalMillis
import dev.wolsey.windowtimer.timer.windowsAtMarks

/**
 * What's been entered on the Timer screen: the run's inputs (saved with the run, see
 * [RunInputs]) plus the two switches that only matter before a run starts, and whether
 * the next arrival is marked as a sweeping visit.
 */
data class TimerInputs(
    val run: RunInputs = RunInputs("", "", emptyList(), emptyList(), "", ""),
    val stopwatchMode: Boolean = false,
    val saveAsConstruction: Boolean = false,
    val sweepingArrival: Boolean = false
)

/** The timer service's side of the run, as the screen last read it. */
data class ServiceState(
    val running: Boolean = false,
    val paused: Boolean = false,
    val elapsedMs: Long = 0L,
    val totalMs: Long = 0L,
    val marks: List<Mark> = emptyList(),
    val stopwatch: Boolean = false,
    val fired: Int = 0
) {
    companion object {
        fun now() = ServiceState(
            running = TimerService.running,
            paused = TimerService.paused,
            elapsedMs = TimerService.elapsedMs(),
            totalMs = TimerService.totalMs,
            marks = TimerService.marks,
            stopwatch = TimerService.stopwatch,
            fired = TimerService.firedCount
        )
    }
}

/** What's saved in the database that the Timer screen shows or works from. */
data class TimerData(
    val types: List<WindowType> = emptyList(),
    val people: List<Person> = emptyList(),
    val jobs: List<Job> = emptyList(),
    val openVisit: Visit? = null
)

/** Reminders waiting for the job that was just picked, shown as a popup. */
data class JobReminders(val jobName: String, val notes: List<JobNote>)

/** A run Android killed the app during, which the service hasn't picked back up. */
data class InterruptedRun(val snapshot: ServiceSnapshot, val elapsedMs: Long)

/** Everything the Timer screen draws. Built by [timerUiState]. */
data class TimerUiState(
    val inputs: TimerInputs,
    val service: ServiceState,
    val data: TimerData,
    /** The saved job whose name matches what's entered, if any. */
    val existingJob: Job?,
    /** The picked people who still exist. */
    val crew: List<Person>,
    /** The crew's arrival and leaving times, as entered (picked clock times not yet fixed). */
    val presence: Map<String, Availability>,
    /** [presence] as offsets from the timer's start, for the estimate. */
    val offsets: Map<String, Availability>,
    /** Who has "times unknown" switched on. */
    val unknownIds: Set<String>,
    val counts: List<TypeCount>,
    val interiorCount: Int,
    val exteriorCount: Int,
    /** The estimate; while running, the one the service is timing. */
    val total: Long,
    val isStopwatch: Boolean,
    val canStart: Boolean,
    /** The alerts; while running, the ones the service was started with. */
    val marks: List<Mark>,
    /** The windows that should be done at each of [marks]. */
    val windows: List<Double>,
    val interrupted: InterruptedRun?,
    val reminders: JobReminders?
) {
    val running get() = service.running
    val paused get() = service.paused
    val elapsedMs get() = service.elapsedMs
    val standard: WindowType? get() = data.types.firstOrNull { it.isStandard }
}

/**
 * Works out what the Timer screen shows from what's been entered, the service, and what's
 * saved. [clockNow] turns picked clock times into offsets; [plan] lays out the alerts.
 */
fun timerUiState(
    inputs: TimerInputs,
    service: ServiceState,
    data: TimerData,
    clockNow: Long,
    plan: IntervalPlan,
    interrupted: InterruptedRun? = null,
    reminders: JobReminders? = null
): TimerUiState {
    val run = inputs.run
    val crew = data.people.filter { it.id in run.crewIds }
    val crewIdSet = crew.map { it.id }.toSet()
    val presence = AvailabilityCodec.decode(run.availability).filterKeys { it in crewIdSet }
    val offsets = presence.mapValues { it.value.resolve(clockNow) }
    val counts = run.rows.toCounts()
    val interiorCount = Breakdown.totalInterior(counts)
    val exteriorCount = Breakdown.totalExterior(counts)
    val total =
        if (service.running) service.totalMs else totalMillis(counts, data.types, crew, offsets)
    val isStopwatch = if (service.running) service.stopwatch else inputs.stopwatchMode
    val marks = if (service.running) service.marks
    else buildMarks(total, interiorMillis(counts, data.types, crew, offsets), plan)
    return TimerUiState(
        inputs = inputs,
        service = service,
        data = data,
        existingJob = data.jobs.firstOrNull { it.name.equals(run.jobName.trim(), ignoreCase = true) },
        crew = crew,
        presence = presence,
        offsets = offsets,
        unknownIds = run.unknownIds.split(',').filter { it.isNotEmpty() }.toSet(),
        counts = counts,
        interiorCount = interiorCount,
        exteriorCount = exteriorCount,
        total = total,
        isStopwatch = isStopwatch,
        canStart = isStopwatch || total > 0,
        marks = marks,
        windows = windowsAtMarks(marks, interiorCount, exteriorCount),
        interrupted = interrupted,
        reminders = reminders
    )
}
