package dev.wolsey.windowtimer.ui.timer

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.wolsey.windowtimer.data.Breakdown
import dev.wolsey.windowtimer.data.sync.InviteStatus
import dev.wolsey.windowtimer.timer.Invites
import dev.wolsey.windowtimer.timer.SessionInputs
import dev.wolsey.windowtimer.timer.SessionLink
import dev.wolsey.windowtimer.timer.SharedSession
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// The crew's shared timer on the Timer screen: joining one, and whether the run is shared.

/** A crew timer running on the server that this phone could join. */
data class JoinOffer(val session: SharedSession, val startedByName: String?)

/** What's entered, as shared with the crew's timer. */
fun RunInputs.toSession(): SessionInputs =
    SessionInputs(Breakdown.encode(rows.toCounts()), crewIds, availability, unknownIds, address)

/** What's entered, following the crew's timer [s]. */
fun RunInputs.following(s: SharedSession): RunInputs = copy(
    jobName = s.jobName,
    address = s.inputs.address.ifBlank { address },
    rows = if (s.inputs.breakdown.isBlank()) rows else Breakdown.decode(s.inputs.breakdown).toRows(),
    crewIds = s.inputs.crewIds,
    availability = s.inputs.availability,
    unknownIds = s.inputs.unknownIds
)

/** The crew timers running now, each with a button to join it. */
@Composable
internal fun JoinCrewTimers(offers: List<JoinOffer>, onJoin: (JoinOffer) -> Unit) {
    val time = remember { SimpleDateFormat("h:mm a", Locale.getDefault()) }
    offers.forEach { offer ->
        val s = offer.session
        Card(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "Crew timer: ${s.jobName.ifBlank { "no job name" }}",
                        style = MaterialTheme.typography.titleSmall
                    )
                    Text(
                        listOfNotNull(
                            offer.startedByName?.let { "Started by $it" },
                            "at ${time.format(Date(s.startedAtServer))}",
                            if (s.paused) "paused" else null
                        ).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Button(onClick = { onJoin(offer) }) { Text("Join") }
            }
        }
    }
}

/**
 * Invites to this phone's person: [running] false, those waiting for their run to start, and
 * those it started without them onsite, with Join; true, those that started while this phone
 * times another job. Each has "Not me".
 */
@Composable
internal fun InviteCards(
    invites: List<Invites.Incoming>,
    running: Boolean,
    onJoin: (Invites.Incoming) -> Unit,
    onNotMe: (String) -> Unit
) {
    invites.forEach { invite ->
        Card(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(Invites.title(invite), style = MaterialTheme.typography.titleSmall)
                    Text(
                        when {
                            running -> "Finish or discard the run here to join it."
                            invite.handled == Invites.Handled.ASKED -> "Mark your arrival, then Join."
                            invite.invite.status == InviteStatus.STARTED -> "Started: joining…"
                            else -> "Not started yet. Mark your arrival, and this phone joins when it starts."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                TextButton(onClick = { onNotMe(invite.invite.id) }) { Text("Not me") }
                if (!running && invite.handled == Invites.Handled.ASKED) {
                    Button(onClick = { onJoin(invite) }) { Text("Join") }
                }
            }
        }
    }
}

/**
 * While running: whether the crew's phones are following this run. [onNotMe], when this
 * phone joined the run from an invite, offers to leave it.
 */
@Composable
internal fun SharingLine(sharing: SessionLink.Sharing, onKeepSeparate: () -> Unit, onNotMe: (() -> Unit)? = null) {
    val text = when (sharing.mode) {
        SessionLink.Mode.OFF -> return
        SessionLink.Mode.WAITING -> "Not shared yet: can't reach the server. Timing carries on here."
        SessionLink.Mode.SHARED -> when {
            sharing.autoJoined -> "Joined the crew's timer, which was already running for this job."
            onNotMe != null -> "Joined: you were put on this run's crew."
            else -> "Shared with the crew's phones."
        }
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
        if (sharing.autoJoined) TextButton(onClick = onKeepSeparate) { Text("Keep separate") }
        else if (onNotMe != null) TextButton(onClick = onNotMe) { Text("Not me") }
    }
}

/**
 * Asks before discarding a shared run: the starter (or an admin) stops it for everyone;
 * anyone else only leaves it.
 */
@Composable
internal fun DiscardSharedRunDialog(canCancel: Boolean, onDiscard: () -> Unit, onKeep: () -> Unit) {
    AlertDialog(
        onDismissRequest = onKeep,
        title = { Text(if (canCancel) "Discard the crew's run?" else "Leave the crew's timer?") },
        text = {
            Text(
                if (canCancel) "It stops on every phone, and nothing will be recorded in history."
                else "It keeps running on the other phones. This phone stops following it."
            )
        },
        confirmButton = {
            TextButton(onClick = onDiscard) { Text(if (canCancel) "Discard" else "Leave") }
        },
        dismissButton = {
            TextButton(onClick = onKeep) { Text("Keep running") }
        }
    )
}
