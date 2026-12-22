package dev.wolsey.windowtimer.ui.timer

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.wolsey.windowtimer.data.db.Person
import dev.wolsey.windowtimer.data.db.SavedCrew
import dev.wolsey.windowtimer.ui.NameCheckedEditor
import dev.wolsey.windowtimer.ui.settings.CrewDialog

/**
 * The saved [crews] as chips; picking one sets the crew. When the picked people aren't
 * already a saved crew, a "Save crew" chip opens [crewEditor]'s dialog to name them.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SavedCrewChips(
    people: List<Person>,
    crews: List<SavedCrew>,
    crewEditor: NameCheckedEditor<SavedCrew>,
    selectedIds: List<Long>,
    onChange: (List<Long>) -> Unit,
    enabled: Boolean
) {
    val editing by crewEditor.state.collectAsStateWithLifecycle()

    // Anyone who has since been deleted drops out; a crew with no one left is hidden.
    val usable = crews.map { c -> c to c.ids.filter { id -> people.any { it.id == id } } }
        .filter { it.second.isNotEmpty() }
    val matching = usable.firstOrNull { it.second.toSet() == selectedIds.toSet() }?.first
    val canSave = matching == null && selectedIds.size > 1

    if (usable.isEmpty() && !canSave) return

    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        usable.forEach { (crew, ids) ->
            FilterChip(
                selected = crew == matching,
                enabled = enabled,
                onClick = { onChange(ids) },
                label = { Text(crew.name) }
            )
        }
        if (canSave) {
            AssistChip(
                enabled = enabled,
                onClick = { crewEditor.edit(SavedCrew("", SavedCrew.join(selectedIds))) },
                label = { Text("Save crew") }
            )
        }
    }

    editing?.initial?.let { crew ->
        CrewDialog(
            people = people,
            crew = crew,
            nameTaken = editing?.nameTaken == true,
            onNameChange = crewEditor::nameChanged,
            onSave = crewEditor::save,
            onDismiss = crewEditor::close
        )
    }
}