package dev.wolsey.windowtimer.ui.history

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import dev.wolsey.windowtimer.data.store.PersonStore
import dev.wolsey.windowtimer.ui.timer.CrewChips

/**
 * Who was at a visit. Shown only once there's more than one person to choose from. When
 * none of [selected] exist, it starts on [fallback] if given, otherwise on the owner.
 *
 * With [saveStart], that starting choice is passed to [onChange] as if it had been picked.
 * Without it, the start is only shown, and [onChange] is called only when a chip is tapped.
 */
@Composable
fun VisitPeoplePicker(
    selected: List<Long>,
    onChange: (List<Long>) -> Unit,
    fallback: List<Long> = emptyList(),
    saveStart: Boolean = true
) {
    val context = LocalContext.current
    val people by remember { PersonStore.people(context) }.collectAsState(initial = emptyList())

    val needsStart = people.isNotEmpty() && people.none { it.id in selected }
    val start = if (!needsStart) selected else {
        fallback.filter { id -> people.any { it.id == id } }
            .ifEmpty { listOf((people.firstOrNull { it.isOwner } ?: people.first()).id) }
    }

    // With one person there's nothing to choose; a visit saved with nobody counts as theirs.
    if (saveStart) {
        LaunchedEffect(people) {
            if (needsStart && people.size > 1) onChange(start)
        }
    }

    if (people.size > 1) {
        CrewChips(
            people = people,
            selectedIds = start,
            onChange = onChange,
            enabled = true
        )
    }
}
