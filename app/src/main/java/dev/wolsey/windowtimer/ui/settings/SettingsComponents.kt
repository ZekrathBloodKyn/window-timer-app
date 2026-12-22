package dev.wolsey.windowtimer.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember

/**
 * A labelled slider for one setting. [value] is the saved setting: each move goes to
 * [onChange], which may round it, and the slider then shows the rounded value, so it
 * also follows changes made elsewhere, such as resetting to the defaults.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    onChange: (Float) -> Unit
) {
    val state = remember(steps, range) { SliderState(value, steps, range) }
    SideEffect { if (state.value != value) state.value = value }

    Column {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Slider(state = state, onValueChange = onChange)
    }
}
