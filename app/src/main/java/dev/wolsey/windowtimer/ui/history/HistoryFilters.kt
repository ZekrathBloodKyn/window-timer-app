package dev.wolsey.windowtimer.ui.history

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.OutlinedTextField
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

/**
 * Picks any number of jobs; none picked means all jobs. Typing narrows the list, and the
 * menu stays open so several can be ticked. The picked jobs show as chips underneath.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun JobFilter(names: List<String>, selected: List<String>, onChange: (List<String>) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    val matches = if (query.isBlank()) names
    else names.filter { it.ifBlank { "Unnamed job" }.contains(query.trim(), ignoreCase = true) }
    /** Whether [name] is picked, ignoring case. */
    fun isPicked(name: String) = selected.any { it.equals(name, ignoreCase = true) }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = {
            @Suppress("AssignedValueIsNeverRead")
            expanded = it
        }) {
            OutlinedTextField(
                value = query,
                onValueChange = {
                    query = it.take(40)
                    expanded = true
                },
                label = { Text("Jobs") },
                placeholder = {
                    Text(if (selected.isEmpty()) "All jobs" else "Search to add a job")
                },
                singleLine = true,
                trailingIcon = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (query.isNotEmpty()) {
                            IconButton(onClick = { query = "" }) {
                                Icon(Icons.Default.Close, contentDescription = "Clear search")
                            }
                        }
                        ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded)
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryEditable)
            )
            ExposedDropdownMenu(
                expanded = expanded,
                onDismissRequest = {
                    expanded = false
                    query = ""
                }
            ) {
                matches.forEach { name ->
                    val picked = isPicked(name)
                    DropdownMenuItem(
                        text = { Text(name.ifBlank { "Unnamed job" }) },
                        leadingIcon = { Checkbox(checked = picked, onCheckedChange = null) },
                        onClick = {
                            onChange(
                                if (picked) selected.filterNot { it.equals(name, ignoreCase = true) }
                                else selected + name
                            )
                        }
                    )
                }
                if (matches.isEmpty()) {
                    DropdownMenuItem(text = { Text("No matching jobs") }, onClick = {}, enabled = false)
                }
            }
        }

        if (selected.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                selected.forEach { name ->
                    val shown = name.ifBlank { "Unnamed job" }
                    InputChip(
                        selected = true,
                        onClick = { onChange(selected - name) },
                        label = { Text(shown) },
                        trailingIcon = {
                            Icon(
                                Icons.Default.Close,
                                contentDescription = "Remove $shown",
                                modifier = Modifier.size(InputChipDefaults.IconSize)
                            )
                        }
                    )
                }
                if (selected.size > 1) {
                    TextButton(onClick = { onChange(emptyList()) }) { Text("Clear") }
                }
            }
        }
    }
}

/** Picks any number of window types; the menu stays open so several can be ticked. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TypeFilter(
    options: List<Pair<String, String>>,
    selected: List<Pair<String, String>>,
    onChange: (Set<String>) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val selectedIds = selected.map { it.first }.toSet()
    val label = when {
        selected.isEmpty() -> "All types"
        selected.size <= 2 -> selected.joinToString(", ") { it.second }
        else -> "${selected.size} types"
    }

    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = {
            @Suppress("AssignedValueIsNeverRead")
            expanded = it
        }
    ) {
        OutlinedTextField(
            value = label,
            onValueChange = {},
            readOnly = true,
            singleLine = true,
            label = { Text("Window types") },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text("All types") },
                leadingIcon = { Checkbox(checked = selectedIds.isEmpty(), onCheckedChange = null) },
                onClick = { onChange(emptySet()) }
            )
            options.forEach { (id, name) ->
                DropdownMenuItem(
                    text = { Text(name) },
                    leadingIcon = { Checkbox(checked = id in selectedIds, onCheckedChange = null) },
                    onClick = {
                        onChange(if (id in selectedIds) selectedIds - id else selectedIds + id)
                    }
                )
            }
        }
    }
}

/** A dropdown that picks one of [options] (each a value and its label), showing [selectedLabel]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun <T> FilterDropdown(
    label: String,
    selectedLabel: String,
    options: List<Pair<T, String>>,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(false) }

    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = {
            @Suppress("AssignedValueIsNeverRead")
            expanded = it
        },
        modifier = modifier
    ) {
        OutlinedTextField(
            value = selectedLabel,
            onValueChange = {},
            readOnly = true,
            singleLine = true,
            label = { Text(label) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { (value, text) ->
                DropdownMenuItem(
                    text = { Text(text) },
                    onClick = { onSelect(value); expanded = false }
                )
            }
        }
    }
}
