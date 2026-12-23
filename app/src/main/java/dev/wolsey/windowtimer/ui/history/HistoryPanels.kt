package dev.wolsey.windowtimer.ui.history

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.core.content.edit

/**
 * Whether History's filters and summary are open. Kept between visits to the screen, so
 * whatever was folded away stays folded away.
 */
object HistoryPanels {
    private const val PREFS = "history"
    private const val KEY_FILTERS = "filtersOpen"
    private const val KEY_SUMMARY = "summaryOpen"

    /** Whether the filters are open; open the first time. */
    fun filtersOpen(context: Context): Boolean = prefs(context).getBoolean(KEY_FILTERS, true)
    /** Whether the summary is open; open the first time. */
    fun summaryOpen(context: Context): Boolean = prefs(context).getBoolean(KEY_SUMMARY, true)

    /** Remembers whether the filters are open. */
    fun setFiltersOpen(context: Context, open: Boolean) =
        prefs(context).edit { putBoolean(KEY_FILTERS, open) }

    /** Remembers whether the summary is open. */
    fun setSummaryOpen(context: Context, open: Boolean) =
        prefs(context).edit { putBoolean(KEY_SUMMARY, open) }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

/**
 * What the filters are set to, in a line, for when they're folded away:
 * "Last 30 days · Sam · 2 jobs · Standard". Jobs, person and types only show when narrowed.
 */
fun filterSummary(
    timeFrame: String,
    personName: String?,
    jobs: List<String>,
    typeNames: List<String>
): String = buildList {
    add(timeFrame)
    personName?.let { add(it) }
    when (jobs.size) {
        0 -> {}
        1 -> add(jobs.single().ifBlank { "Unnamed job" })
        else -> add("${jobs.size} jobs")
    }
    when (typeNames.size) {
        0 -> {}
        1 -> add(typeNames.single())
        else -> add("${typeNames.size} types")
    }
}.joinToString(" · ")

/**
 * A heading that opens and closes what's under it when tapped, with an arrow showing which
 * way it goes. [detail] shows on the line below, such as what a closed panel holds.
 */
@Composable
fun CollapsibleHeader(
    title: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    detail: String? = null,
    // What the arrow says it hides or shows, for screen readers.
    label: String = title,
    titleStyle: TextStyle = MaterialTheme.typography.titleSmall
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = titleStyle)
            if (detail != null) {
                Text(
                    detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Icon(
            if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
            contentDescription = if (expanded) "Hide $label" else "Show $label"
        )
    }
}
