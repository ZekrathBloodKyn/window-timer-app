package dev.wolsey.windowtimer.ui.settings

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.wolsey.windowtimer.alerts.AlertConfig
import dev.wolsey.windowtimer.alerts.AlertSettings
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/**
 * One alert's settings: on or off, a sound file or generated beeps, and a test button.
 * [onUseFile] is given the file picked; [onTest] starts or stops playing it, and [testing]
 * says whether it's playing.
 */
@Composable
fun AlertEditor(
    index: Int,
    config: AlertConfig,
    onChange: (AlertConfig) -> Unit,
    onUseFile: (Uri) -> Unit,
    onUseBeeps: () -> Unit,
    testing: Boolean,
    onTest: () -> Unit
) {
    val title = listOf(
        "Early alerts", "Middle alerts", "Late alerts", "Final alert",
        "Part complete", "Stopwatch alert"
    )[index]
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onUseFile(uri)
    }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Switch(
                    checked = config.enabled,
                    onCheckedChange = { onChange(config.copy(enabled = it)) }
                )
            }

            if (config.enabled) {
                if (config.customName != null) {
                    // Custom sound file in use.
                    Text(
                        "Sound: ${config.customName}",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    OutlinedButton(
                        onClick = { picker.launch(arrayOf("audio/*")) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Choose different file")
                    }
                    OutlinedButton(
                        onClick = onUseBeeps,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Use beeps instead")
                    }
                } else {
                    // Generated beeps.
                    SettingSlider(
                        label = "Pitch: ${config.pitchHz} Hz",
                        value = config.pitchHz.toFloat(),
                        range = AlertSettings.PITCH_MIN.toFloat()..AlertSettings.PITCH_MAX.toFloat(),
                        steps = 0,
                        onChange = { onChange(config.copy(pitchHz = ((it / 10).roundToInt() * 10))) }
                    )
                    SettingSlider(
                        label = "Beeps: ${config.beeps}",
                        value = config.beeps.toFloat(),
                        range = AlertSettings.BEEPS_MIN.toFloat()..AlertSettings.BEEPS_MAX.toFloat(),
                        steps = AlertSettings.BEEPS_MAX - AlertSettings.BEEPS_MIN - 1,
                        onChange = { onChange(config.copy(beeps = it.roundToInt())) }
                    )
                    SettingSlider(
                        label = "Beep length: ${config.beepMs} ms",
                        value = config.beepMs.toFloat(),
                        range = AlertSettings.LENGTH_MIN.toFloat()..AlertSettings.LENGTH_MAX.toFloat(),
                        steps = 0,
                        onChange = { onChange(config.copy(beepMs = ((it / 50).roundToInt() * 50))) }
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Rising pitch")
                        Switch(
                            checked = config.rising,
                            onCheckedChange = { onChange(config.copy(rising = it)) }
                        )
                    }
                    OutlinedButton(
                        onClick = { picker.launch(arrayOf("audio/*")) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Choose sound file")
                    }
                }

                OutlinedButton(
                    onClick = onTest,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (testing) "Stop" else "Test")
                }
            }
        }
    }
}