package dev.wolsey.windowtimer.ui.timer

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.wolsey.windowtimer.timer.Mark
import dev.wolsey.windowtimer.timer.formatClock
import dev.wolsey.windowtimer.timer.formatCountdown
import dev.wolsey.windowtimer.timer.windowsText

// The Timer screen's clock: the estimate, the time, the alert marks and the run buttons.
// Times are in milliseconds; [elapsed] is how far the run has got, [total] its estimate.

/** One line saying what the estimate is and what it's made of. */
@Composable
internal fun EstimateText(
    isStopwatch: Boolean,
    canStart: Boolean,
    total: Long,
    crewSize: Int,
    interiorCount: Int,
    exteriorCount: Int
) {
    Text(
        text = if (isStopwatch) {
            "Stopwatch · no estimate. Count windows when you finish."
        } else if (canStart) {
            val crewText = if (crewSize > 1) ", $crewSize people" else ""
            "Estimated: ${formatClock(total)}  " +
                    "($interiorCount interior, $exteriorCount exterior$crewText)"
        } else "Enter window counts",
        style = MaterialTheme.typography.bodyLarge
    )
}

/** The big time: counting down, over time in red, or dimmed while paused. */
@Composable
internal fun ClockText(
    isStopwatch: Boolean,
    running: Boolean,
    paused: Boolean,
    canStart: Boolean,
    elapsed: Long,
    total: Long
) {
    val overtime = !isStopwatch && running && elapsed > total

    Text(
        text = when {
            isStopwatch -> formatClock(if (running) elapsed else 0L)
            overtime -> "+" + formatClock(elapsed - total)
            running -> formatCountdown(total - elapsed)
            canStart -> formatClock(total)
            else -> "--:--"
        },
        color = when {
            overtime -> MaterialTheme.colorScheme.error
            paused -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f)
            else -> Color.Unspecified
        },
        fontSize = 64.sp,
        fontFamily = FontFamily.Monospace,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth()
    )
}

/**
 * The alerts in order, ticked once they've gone off ([fired] of them so far). Each shows how
 * many windows should be done by then: [windows] holds one count per mark.
 */
@Composable
internal fun MarkList(
    marks: List<Mark>,
    windows: List<Double>,
    fired: Int,
    running: Boolean,
    canStart: Boolean,
    elapsed: Long
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        marks.forEachIndexed { index, mark ->
            val done = fired > index
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${if (done) "✓" else "·"}  ${mark.label}",
                        style = MaterialTheme.typography.titleMedium
                    )
                    windows.getOrNull(index)?.takeIf { canStart }?.let {
                        Text(
                            text = "  ·  ${windowsText(it)}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                val markMs = mark.timeMs
                val remaining = markMs - elapsed

                Text(
                    text = when {
                        !canStart -> "--:--"
                        running && remaining >= 0 -> formatCountdown(remaining)
                        else -> if (!done) formatClock(markMs) else "00:00"
                    },
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.titleMedium
                )
            }
        }
    }
}

/**
 * Start when idle (Join instead, when [joins]: the crew's run this phone was invited to);
 * Pause or Resume, Cancel and Finish while running.
 */
@Composable
internal fun RunButtons(
    running: Boolean,
    paused: Boolean,
    canStart: Boolean,
    joins: Boolean = false,
    onStart: () -> Unit,
    onPauseToggle: () -> Unit,
    onCancel: () -> Unit,
    onFinish: () -> Unit
) {
    if (running) {
        OutlinedButton(
            onClick = onPauseToggle,
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
        ) {
            Text(if (paused) "Resume" else "Pause", fontSize = 20.sp)
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            OutlinedButton(
                onClick = onCancel,
                modifier = Modifier
                    .weight(1f)
                    .height(64.dp)
            ) {
                Text("Cancel", fontSize = 22.sp)
            }
            Button(
                onClick = onFinish,
                modifier = Modifier
                    .weight(1f)
                    .height(64.dp)
            ) {
                Text("Finish", fontSize = 22.sp)
            }
        }
    } else {
        Button(
            onClick = onStart,
            enabled = canStart || joins,
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp)
        ) {
            Text(if (joins) "Join" else "Start", fontSize = 22.sp)
        }
    }
}
