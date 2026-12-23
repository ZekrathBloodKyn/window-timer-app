package dev.wolsey.windowtimer.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.wolsey.windowtimer.data.db.Person
import dev.wolsey.windowtimer.data.db.SavedCrew
import dev.wolsey.windowtimer.ui.Editing
import dev.wolsey.windowtimer.ui.NameCheckedEditor

/** The saved crews, with buttons to add, edit and delete them. Adding needs at least two people. */
@Composable
fun CrewsSection(
    people: List<Person>,
    crews: List<SavedCrew>,
    editing: Editing<SavedCrew>?,
    editor: NameCheckedEditor<SavedCrew>,
    onDelete: (SavedCrew) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Crews", style = MaterialTheme.typography.titleMedium)
        Text(
            "Save a group of people to pick them together on the timer screen.",
            style = MaterialTheme.typography.bodySmall
        )

        crews.forEach { crew ->
            val names = crew.ids.mapNotNull { id -> people.firstOrNull { it.id == id }?.name }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(crew.name, style = MaterialTheme.typography.bodyLarge)
                    Text(
                        names.joinToString(", ").ifEmpty { "No one left in this crew" },
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                TextButton(onClick = { editor.edit(crew) }) { Text("Edit") }
                TextButton(onClick = { onDelete(crew) }) {
                    Text("Delete")
                }
            }
        }

        OutlinedButton(
            enabled = people.size > 1,
            onClick = { editor.edit(SavedCrew("", emptyList())) }
        ) { Text("Add crew") }
        if (people.size <= 1) {
            Text("Add another person above to make a crew.", style = MaterialTheme.typography.bodySmall)
        }
    }

    editing?.initial?.let {
        CrewDialog(
            people = people,
            crew = it,
            nameTaken = editing.nameTaken,
            onNameChange = editor::nameChanged,
            onSave = editor::save,
            onDismiss = editor::close
        )
    }
}