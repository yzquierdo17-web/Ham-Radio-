package com.yzquierdo.relay.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.yzquierdo.relay.radio.Channel
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(vm: RelayViewModel, s: UiState) {
    val st = s.settings
    Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
        if (!s.hasRadioData) {
            Text(
                "Read your radio first. These values come from the radio's memory.",
                color = MaterialTheme.colorScheme.tertiary,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }

        SectionCard("Radio settings") {
            Text("Changes apply when you tap Write radio.", style = MaterialTheme.typography.bodySmall)
            IntSlider("Squelch", st.squelch, 0..9, { it.toString() }) { vm.updateSettings(st.copy(squelch = it)) }
            IntSlider("VOX", st.vox, 0..10, { if (it == 0) "Off" else it.toString() }) { vm.updateSettings(st.copy(vox = it)) }
            IntSlider("Backlight", st.backlight, 0..5, { if (it == 0) "Off" else "$it" }) { vm.updateSettings(st.copy(backlight = it)) }
            IntSlider("Battery save", st.batterySave, 0..4, { if (it == 0) "Off" else "1:$it" }) { vm.updateSettings(st.copy(batterySave = it)) }
            IntSlider("Transmit timeout", st.timeoutIndex, 0..39, { "${(it + 1) * 15} s" }) { vm.updateSettings(st.copy(timeoutIndex = it)) }
            Picker("Voice prompts", listOf(0, 1, 2), st.voice, { listOf("Off", "English", "Chinese")[it] }) {
                vm.updateSettings(st.copy(voice = it))
            }
            SwitchRow("Dual watch (TDR)", st.dualWatch) { vm.updateSettings(st.copy(dualWatch = it)) }
            SwitchRow("Key beep", st.beep) { vm.updateSettings(st.copy(beep = it)) }
        }

        SectionCard("Scan list") {
            Text(
                "Choose which channels the radio scans. The UV-5R scans on its own once programmed; " +
                    "it can't be remote-controlled over the programming port.",
                style = MaterialTheme.typography.bodySmall,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { vm.setAllScan(true) }) { Text("Scan all") }
                OutlinedButton(onClick = { vm.setAllScan(false) }) { Text("Scan none") }
            }
            if (s.channels.isEmpty()) Text("No channels yet.")
            s.channels.forEach { c ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("%03d  %s  %s".format(c.index, Channel.mhz(c.rxHz), c.name), fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f))
                    Switch(c.scanAdd, { vm.setScan(c, it) })
                }
            }
        }
    }
}

@Composable
private fun IntSlider(label: String, value: Int, range: IntRange, display: (Int) -> String, onChange: (Int) -> Unit) {
    Column(Modifier.padding(top = 8.dp)) {
        Text("$label: ${display(value)}")
        Slider(
            value = value.toFloat(),
            onValueChange = { v -> v.roundToInt().let { if (it != value) onChange(it) } },
            valueRange = range.first.toFloat()..range.last.toFloat(),
            steps = (range.last - range.first - 1).coerceAtLeast(0),
        )
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.weight(1f))
        Switch(checked, onChange)
    }
}
