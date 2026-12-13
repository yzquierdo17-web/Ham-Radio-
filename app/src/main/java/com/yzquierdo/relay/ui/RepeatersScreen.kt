package com.yzquierdo.relay.ui

import android.Manifest
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.yzquierdo.relay.radio.Channel
import com.yzquierdo.relay.repeater.Repeater

@Composable
fun RepeatersScreen(vm: RelayViewModel, s: UiState) {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("relay", Context.MODE_PRIVATE) }
    var miles by rememberSaveable { mutableStateOf(prefs.getFloat("radiusMi", 30f)) }
    var email by rememberSaveable { mutableStateOf(prefs.getString("contact", "") ?: "") }
    var selected by remember(s.repeaters) { mutableStateOf(setOf<Repeater>()) }

    val locPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        if (r.values.any { it }) {
            prefs.edit().putFloat("radiusMi", miles).putString("contact", email).apply()
            vm.findRepeaters(miles / 0.621371, email)
        } else Toast.makeText(ctx, "Location permission is needed to find repeaters near you", Toast.LENGTH_LONG).show()
    }

    Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(16.dp)) {
            Text("Radius: ${miles.toInt()} mi", style = MaterialTheme.typography.labelLarge)
            Slider(value = miles, onValueChange = { miles = it }, valueRange = 5f..100f)
            OutlinedTextField(
                email, { email = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                label = { Text("Your email (RepeaterBook asks apps to identify themselves)") },
            )
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = {
                    locPerm.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                }) { Text("Find repeaters near me") }
                Spacer(Modifier.weight(1f))
                if (selected.isNotEmpty()) TextButton(onClick = {
                    vm.addRepeaters(selected.sortedBy { it.distanceKm })
                    Toast.makeText(ctx, "Added. Write to radio to apply.", Toast.LENGTH_SHORT).show()
                    selected = emptySet()
                }) { Text("Add ${selected.size}") }
            }
            if (s.repeaterStatus.isNotBlank()) Text(s.repeaterStatus, style = MaterialTheme.typography.bodySmall)
            Text(
                "Data: RepeaterBook.com. If the search is refused, export a CHIRP CSV from their site and use Import CSV.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
        HorizontalDivider()
        LazyColumn {
            items(s.repeaters) { r ->
                val on = r in selected
                Row(
                    Modifier.fillMaxWidth().clickable { selected = if (on) selected - r else selected + r }
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(on, { selected = if (on) selected - r else selected + r })
                    Column(Modifier.weight(1f)) {
                        Row {
                            Text(Channel.mhz(r.outputHz), fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace)
                            Text("  ${r.callsign}", color = MaterialTheme.colorScheme.primary)
                        }
                        val off = r.inputHz - r.outputHz
                        val tone = r.toneHz?.let { "PL %.1f".format(it) } ?: r.dcs?.let { "D%03d".format(it) } ?: "no tone"
                        Text(
                            "${r.city} • ${"%.1f".format(r.distanceMi)} mi • ${if (off >= 0) "+" else ""}${"%.3f".format(off / 1e6)} • $tone" +
                                if (!r.operational) " • off-air" else "",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        }
    }
}
