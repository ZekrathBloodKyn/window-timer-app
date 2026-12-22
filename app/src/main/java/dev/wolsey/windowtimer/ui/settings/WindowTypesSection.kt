package dev.wolsey.windowtimer.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.wolsey.windowtimer.data.db.WindowType
import dev.wolsey.windowtimer.ui.Editing
import dev.wolsey.windowtimer.ui.NameCheckedEditor

/** Lists the window types, each with its own interior and exterior pace. */
@Composable
fun WindowTypesSection(
    types: List<WindowType>,
    editing: Editing<WindowType>?,
    editor: NameCheckedEditor<WindowType>,
    onDelete: (WindowType) -> Unit,
    /** False when signed in without admin rights: only an admin sets the types' paces. */
    canEditPaces: Boolean = true
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Window types", style = MaterialTheme.typography.titleMedium)
        Text(
            "Each type has its own pace in windows per hour.",
            style = MaterialTheme.typography.bodySmall
        )

        types.forEach { type ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(type.name, style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "${type.interiorPace}/hr interior · ${type.exteriorPace}/hr exterior" +
                                if (type.isStandard) " · reference pace" else "",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                IconButton(onClick = { editor.edit(type) }) {
                    Icon(Icons.Default.Edit, contentDescription = "Edit ${type.name}")
                }
                if (!type.isStandard) {
                    IconButton(onClick = { onDelete(type) }) {
                        Icon(Icons.Default.Delete, contentDescription = "Delete ${type.name}")
                    }
                }
            }
        }

        OutlinedButton(onClick = editor::add, modifier = Modifier.fillMaxWidth()) {
            Text("Add type")
        }
    }

    editing?.let {
        EditTypeDialog(
            initial = it.initial,
            pacesLocked = it.initial != null && !canEditPaces,
            nameTaken = it.nameTaken,
            onNameChange = editor::nameChanged,
            onSave = editor::save,
            onDismiss = editor::close
        )
    }
}

@Composable
private fun EditTypeDialog(
    initial: WindowType?,
    pacesLocked: Boolean,
    nameTaken: Boolean,
    onNameChange: () -> Unit,
    onSave: (WindowType) -> Unit,
    onDismiss: () -> Unit
) {
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var interior by remember { mutableStateOf((initial?.interiorPace ?: 24).toString()) }
    var exterior by remember { mutableStateOf((initial?.exteriorPace ?: 22).toString()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "Add window type" else "Edit window type") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(30); onNameChange() },
                    label = { Text("Name") },
                    singleLine = true,
                    isError = nameTaken,
                    supportingText = if (nameTaken) {
                        { Text("A type with that name already exists") }
                    } else null,
                    modifier = Modifier.fillMaxWidth()
                )
                if (pacesLocked) {
                    Text("Only an admin can change a window type's paces.", style = MaterialTheme.typography.bodySmall)
                }
                OutlinedTextField(
                    value = interior,
                    onValueChange = { interior = it.filter(Char::isDigit).take(2) },
                    label = { Text("Interior windows per hour") },
                    enabled = !pacesLocked,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = exterior,
                    onValueChange = { exterior = it.filter(Char::isDigit).take(2) },
                    label = { Text("Exterior windows per hour") },
                    enabled = !pacesLocked,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank(),
                onClick = {
                    // An empty or out-of-range box is clamped rather than rejected.
                    val interiorPace = (interior.toIntOrNull() ?: initial?.interiorPace ?: 24)
                        .coerceIn(WindowType.MIN_PACE, WindowType.MAX_PACE)
                    val exteriorPace = (exterior.toIntOrNull() ?: initial?.exteriorPace ?: 22)
                        .coerceIn(WindowType.MIN_PACE, WindowType.MAX_PACE)
                    if (pacesLocked && initial != null) {
                        onSave(initial.copy(name = name.trim()))
                        return@TextButton
                    }
                    val type = (initial ?: WindowType("", 0, 0)).copy(
                        name = name.trim(),
                        interiorPace = interiorPace,
                        exteriorPace = exteriorPace
                    )
                    onSave(type)
                }
            ) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}