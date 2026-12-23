package dev.wolsey.windowtimer.ui.history

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.wolsey.windowtimer.data.Breakdown
import dev.wolsey.windowtimer.data.Crew
import dev.wolsey.windowtimer.data.RunSummary
import dev.wolsey.windowtimer.data.db.Run
import dev.wolsey.windowtimer.data.db.Visit
import dev.wolsey.windowtimer.timer.formatClock
import java.text.SimpleDateFormat
import java.util.Date
import kotlin.math.abs

/**
 * "On site 9:12 AM – 11:40 AM (2:28:00)", or "Arrived 9:12 AM · still on site", after
 * "Sweeping · " for a sweeping visit.
 */
internal fun visitText(visit: Visit, timeFormat: SimpleDateFormat): String {
    val sweeping = if (visit.sweeping) "Sweeping · " else ""
    val arrived = timeFormat.format(Date(visit.arrivedAt))
    val departed = visit.departedAt ?: return "${sweeping}Arrived $arrived · still on site"
    val length = formatClock(departed - visit.arrivedAt)
    return "${sweeping}On site $arrived – ${timeFormat.format(Date(departed))} ($length)"
}

/** The averages for what the filters show, folded to one line or open. */
@Composable
internal fun SummaryCard(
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

/**
 * One run: job, date, times, the estimate against the actual time, counts and crew, with its
 * visit's times if it had one.
 */
@Composable
internal fun RunCard(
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
internal fun RunDetails(run: Run) {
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
        val crew = run.crew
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

/** Windows per hour of time on site, once the departure is marked; none for a sweeping visit. */
@Composable
internal fun OnSitePace(visit: Visit, visitWindows: Int) {
    if (visit.sweeping) return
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
internal fun MultiRunVisitCard(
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

/** A visit with no runs: job, date, times on site and who was there. */
@Composable
internal fun VisitCard(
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
