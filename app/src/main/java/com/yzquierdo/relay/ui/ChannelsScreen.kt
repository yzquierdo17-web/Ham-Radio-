package com.yzquierdo.relay.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.yzquierdo.relay.radio.Channel
import com.yzquierdo.relay.radio.Power
import com.yzquierdo.relay.radio.Tone
import com.yzquierdo.relay.radio.Uv5rLayout
import kotlin.math.abs

@Composable
fun ChannelsScreen(vm: RelayViewModel, s: UiState) {
    var editing by remember { mutableStateOf<Channel?>(null) }

    Box(Modifier.fillMaxSize()) {
        if (s.channels.isEmpty()) {
            Text(
                "No channels yet. Read your radio from the Radio tab, add repeaters, import a CSV, or tap Add.",
                modifier = Modifier.padding(24.dp),
            )
        }
        LazyColumn(Modifier.fillMaxSize()) {
            items(s.channels, key = { it.index }) { c ->
                ChannelRow(c) { editing = c }
                HorizontalDivider()
            }
        }
        ExtendedFloatingActionButton(
            onClick = {
                val slot = vm.nextFreeSlot()
                if (slot != null) editing = Channel(index = slot, rxHz = 146_520_000L)
            },
            icon = { Icon(Icons.Filled.Add, null) },
            text = { Text("Add") },
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
        )
    }

    editing?.let { c ->
        ChannelEditor(
            initial = c,
            isNew = s.channels.none { it.index == c.index },
            onSave = { vm.saveChannel(it); editing = null },
            onDelete = { vm.deleteChannel(c.index); editing = null },
            onDismiss = { editing = null },
        )
    }
}

@Composable
private fun ChannelRow(c: Channel, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("%03d".format(c.index), fontFamily = FontFamily.Monospace, modifier = Modifier.width(44.dp))
        Column(Modifier.weight(1f)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(Channel.mhz(c.rxHz), fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace)
                if (c.name.isNotBlank()) Text(c.name, color = MaterialTheme.colorScheme.primary)
            }
            val tones = buildList {
                if (c.txTone != Tone.None) add("TX ${c.txTone.label()}")
                if (c.rxTone != Tone.None) add("RX ${c.rxTone.label()}")
            }.joinToString("  ")
            Text(
                listOf(c.duplexLabel, tones).filter { it.isNotBlank() }.joinToString("  •  "),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Text(
            (if (c.power == Power.HIGH) "H" else "L") + (if (c.wide) " W" else " N") + (if (c.scanAdd) "" else " skip"),
            style = MaterialTheme.typography.labelMedium,
        )
    }
}

private enum class Duplex(val label: String) { SIMPLEX("Simplex"), PLUS("+ offset"), MINUS("- offset"), SPLIT("Split"), OFF("TX off") }
private enum class ToneKind(val label: String) { OFF("Off"), CTCSS("CTCSS"), DCS_N("DCS"), DCS_I("DCS inv") }

private fun kindOf(t: Tone) = when (t) {
    Tone.None -> ToneKind.OFF
    is Tone.Ctcss -> ToneKind.CTCSS
    is Tone.Dcs -> if (t.inverted) ToneKind.DCS_I else ToneKind.DCS_N
}

@Composable
private fun ChannelEditor(
    initial: Channel,
    isNew: Boolean,
    onSave: (Channel) -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf(initial.name) }
    var rx by remember { mutableStateOf(Channel.mhz(initial.rxHz)) }
    var duplex by remember {
        mutableStateOf(
            when {
                initial.txHz == null -> Duplex.OFF
                initial.offsetHz == 0L -> Duplex.SIMPLEX
                abs(initial.offsetHz) > 70_000_000L -> Duplex.SPLIT
                initial.offsetHz > 0 -> Duplex.PLUS
                else -> Duplex.MINUS
            },
        )
    }
    var offset by remember {
        mutableStateOf(
            if (duplex == Duplex.SPLIT) Channel.mhz(initial.txHz ?: initial.rxHz)
            else if (initial.offsetHz != 0L) Channel.mhz(abs(initial.offsetHz)) else "0.6",
        )
    }
    var txKind by remember { mutableStateOf(kindOf(initial.txTone)) }
    var txCtcss by remember { mutableStateOf((initial.txTone as? Tone.Ctcss)?.hz ?: 100.0) }
    var txDcs by remember { mutableStateOf((initial.txTone as? Tone.Dcs)?.code ?: 23) }
    var rxKind by remember { mutableStateOf(kindOf(initial.rxTone)) }
    var rxCtcss by remember { mutableStateOf((initial.rxTone as? Tone.Ctcss)?.hz ?: 100.0) }
    var rxDcs by remember { mutableStateOf((initial.rxTone as? Tone.Dcs)?.code ?: 23) }
    var power by remember { mutableStateOf(initial.power) }
    var wide by remember { mutableStateOf(initial.wide) }
    var scan by remember { mutableStateOf(initial.scanAdd) }
    var bcl by remember { mutableStateOf(initial.busyLock) }
    var error by remember { mutableStateOf<String?>(null) }

    fun tone(kind: ToneKind, hz: Double, dcs: Int): Tone = when (kind) {
        ToneKind.OFF -> Tone.None
        ToneKind.CTCSS -> Tone.Ctcss(hz)
        ToneKind.DCS_N -> Tone.Dcs(dcs, false)
        ToneKind.DCS_I -> Tone.Dcs(dcs, true)
    }

    fun build(): Channel? {
        val rxHz = rx.trim().toDoubleOrNull()?.let { Math.round(it * 1e5) * 10 }
        if (rxHz == null || !Uv5rLayout.inBand(rxHz)) { error = "RX must be 136–174 or 400–520 MHz"; return null }
        val off = offset.trim().toDoubleOrNull()?.let { Math.round(it * 1e5) * 10 }
        val txHz: Long? = when (duplex) {
            Duplex.SIMPLEX -> rxHz
            Duplex.PLUS -> off?.let { rxHz + it }
            Duplex.MINUS -> off?.let { rxHz - it }
            Duplex.SPLIT -> off
            Duplex.OFF -> null
        }
        if (duplex != Duplex.OFF && (txHz == null || !Uv5rLayout.inBand(txHz))) { error = "TX frequency is out of band"; return null }
        return initial.copy(
            name = name.trim().uppercase().take(Uv5rLayout.NAME_LEN),
            rxHz = rxHz, txHz = txHz,
            txTone = tone(txKind, txCtcss, txDcs), rxTone = tone(rxKind, rxCtcss, rxDcs),
            power = power, wide = wide, scanAdd = scan, busyLock = bcl,
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Channel ${initial.index}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it.take(Uv5rLayout.NAME_LEN) }, label = { Text("Name (7 chars)") }, singleLine = true)
                OutlinedTextField(
                    rx, { rx = it }, label = { Text("RX frequency (MHz)") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
                Picker("Duplex", Duplex.entries, duplex, { it.label }) { duplex = it }
                if (duplex != Duplex.SIMPLEX && duplex != Duplex.OFF) OutlinedTextField(
                    offset, { offset = it },
                    label = { Text(if (duplex == Duplex.SPLIT) "TX frequency (MHz)" else "Offset (MHz)") },
                    singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
                ToneFields("TX tone (to open the repeater)", txKind, txCtcss, txDcs, { txKind = it }, { txCtcss = it }, { txDcs = it })
                ToneFields("RX tone (squelch)", rxKind, rxCtcss, rxDcs, { rxKind = it }, { rxCtcss = it }, { rxDcs = it })
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Picker("Power", Power.entries, power, { if (it == Power.HIGH) "High" else "Low" }, Modifier.weight(1f)) { power = it }
                    Picker("Bandwidth", listOf(true, false), wide, { if (it) "Wide" else "Narrow" }, Modifier.weight(1f)) { wide = it }
                }
                CheckRow("In scan list", scan) { scan = it }
                CheckRow("Busy channel lockout", bcl) { bcl = it }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { TextButton(onClick = { build()?.let(onSave) }) { Text("Save") } },
        dismissButton = {
            Row {
                if (!isNew) TextButton(onClick = onDelete) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}

@Composable
private fun ToneFields(
    label: String, kind: ToneKind, hz: Double, dcs: Int,
    onKind: (ToneKind) -> Unit, onHz: (Double) -> Unit, onDcs: (Int) -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Picker(label, ToneKind.entries, kind, { it.label }, Modifier.weight(1f), onKind)
        when (kind) {
            ToneKind.CTCSS -> Picker("Hz", Tone.CTCSS.toList(), hz, { "%.1f".format(it) }, Modifier.weight(1f), onHz)
            ToneKind.DCS_N, ToneKind.DCS_I ->
                Picker("Code", Uv5rLayout.DCS_CODES.toList(), dcs, { "D%03d".format(it) }, Modifier.weight(1f), onDcs)
            ToneKind.OFF -> {}
        }
    }
}

@Composable
fun CheckRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { onChange(!checked) }) {
        Checkbox(checked, onChange)
        Text(label)
    }
}
