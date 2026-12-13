package com.yzquierdo.relay.ui

import android.Manifest
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp

@Composable
fun RadioScreen(vm: RelayViewModel, s: UiState) {
    val ctx = LocalContext.current
    var confirmWrite by remember { mutableStateOf(false) }
    var csvReplace by remember { mutableStateOf(false) }
    var showCsvDialog by remember { mutableStateOf(false) }

    val blePerms = if (Build.VERSION.SDK_INT >= 31)
        arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    val blePermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        if (r.values.all { it }) vm.startBleScan()
        else Toast.makeText(ctx, "Bluetooth permission is needed to find adapters", Toast.LENGTH_LONG).show()
    }

    val saveImg = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        ctx.contentResolver.openOutputStream(uri)?.use { it.write(vm.backupBytes()) }
        Toast.makeText(ctx, "Backup saved", Toast.LENGTH_SHORT).show()
    }
    val openImg = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        ctx.contentResolver.openInputStream(uri)?.use { vm.loadBackup(it.readBytes()) }
    }
    val saveCsv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        ctx.contentResolver.openOutputStream(uri)?.use { it.write(vm.exportCsv().toByteArray()) }
        Toast.makeText(ctx, "CSV exported", Toast.LENGTH_SHORT).show()
    }
    val openCsv = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val replace = csvReplace
        uri ?: return@rememberLauncherForActivityResult
        ctx.contentResolver.openInputStream(uri)?.use { vm.importCsv(it.readBytes().decodeToString(), replace) }
    }

    Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
        SectionCard("Status") {
            Text(s.connection ?: "Not connected", style = MaterialTheme.typography.bodyLarge)
            if (s.image.ident.any { it != 0.toByte() }) {
                Text("Radio ident: ${s.image.identHex}", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
            }
            Text("${s.channels.size} / 128 channels" + if (s.dirty) " • unsaved changes" else "",
                color = if (s.dirty) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurface)
            Spacer(Modifier.height(8.dp))
            if (s.busy) LinearProgressIndicator(
                progress = { s.progress ?: 0f }, modifier = Modifier.fillMaxWidth(),
            )
            Text(s.status, style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = vm::readRadio, enabled = s.connection != null && !s.busy, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Filled.Download, null); Spacer(Modifier.width(6.dp)); Text("Read radio")
                }
                Button(onClick = { confirmWrite = true }, enabled = s.connection != null && !s.busy, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Filled.Upload, null); Spacer(Modifier.width(6.dp)); Text("Write radio")
                }
            }
            if (s.connection != null) TextButton(onClick = vm::disconnect) { Text("Disconnect") }
        }

        SectionCard("USB-OTG cable") {
            if (s.usbDevices.isEmpty()) Text("No cable detected. Plug the K-plug cable into your phone with an OTG adapter.")
            s.usbDevices.forEach { d ->
                FilledTonalButton(onClick = { vm.connectUsb(d) }, enabled = !s.busy, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Filled.Usb, null); Spacer(Modifier.width(6.dp))
                    Text("${d.productName ?: "Serial cable"}  (%04X:%04X)".format(d.vendorId, d.productId))
                }
            }
            OutlinedButton(onClick = vm::refreshUsb) { Icon(Icons.Filled.Refresh, null); Spacer(Modifier.width(6.dp)); Text("Rescan USB") }
        }

        SectionCard("Bluetooth (BT-A1D adapter or built-in)") {
            Text("Experimental: Baofeng hasn't published the adapter's Bluetooth layout. Relay tries the common BLE serial layouts.",
                style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(6.dp))
            OutlinedButton(onClick = { blePermLauncher.launch(blePerms) }, enabled = !s.scanningBle) {
                Icon(Icons.Filled.Bluetooth, null); Spacer(Modifier.width(6.dp))
                Text(if (s.scanningBle) "Scanning…" else "Scan for Bluetooth")
            }
            s.bleDevices.forEach { f ->
                FilledTonalButton(onClick = { vm.connectBle(f) }, enabled = !s.busy, modifier = Modifier.fillMaxWidth()) {
                    Text("${f.name}  ${f.rssi} dBm")
                }
            }
        }

        SectionCard("Backups and CSV") {
            Text("Save a backup straight after your first read. Backups use CHIRP's UV-5R .img layout.",
                style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { saveImg.launch("uv5r-backup.img") }, modifier = Modifier.weight(1f)) { Text("Save .img") }
                OutlinedButton(onClick = { openImg.launch(arrayOf("*/*")) }, modifier = Modifier.weight(1f)) { Text("Load .img") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { saveCsv.launch("channels.csv") }, modifier = Modifier.weight(1f)) { Text("Export CSV") }
                OutlinedButton(onClick = { showCsvDialog = true }, modifier = Modifier.weight(1f)) { Text("Import CSV") }
            }
        }

        SectionCard("Log") {
            if (s.log.isEmpty()) Text("Nothing yet", style = MaterialTheme.typography.bodySmall)
            s.log.take(30).forEach { Text(it, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) }
        }
    }

    if (confirmWrite) AlertDialog(
        onDismissRequest = { confirmWrite = false },
        title = { Text("Write to radio?") },
        text = { Text("This replaces every channel and the settings on the radio with what's in Relay. Keep the radio on and the cable still until it finishes.") },
        confirmButton = { TextButton(onClick = { confirmWrite = false; vm.writeRadio() }) { Text("Write") } },
        dismissButton = { TextButton(onClick = { confirmWrite = false }) { Text("Cancel") } },
    )

    s.mismatch?.let { m ->
        AlertDialog(
            onDismissRequest = vm::dismissMismatch,
            title = { Text("Different radio") },
            text = { Text("${m.message}\n\nOnly write anyway if you know both radios are the same model.") },
            confirmButton = { TextButton(onClick = { vm.writeRadio(force = true) }) { Text("Write anyway") } },
            dismissButton = { TextButton(onClick = vm::dismissMismatch) { Text("Cancel") } },
        )
    }

    if (showCsvDialog) AlertDialog(
        onDismissRequest = { showCsvDialog = false },
        title = { Text("Import CSV") },
        text = { Text("Replace all channels with the file, or merge it into free slots?") },
        confirmButton = { TextButton(onClick = { showCsvDialog = false; csvReplace = true; openCsv.launch(arrayOf("text/*", "*/*")) }) { Text("Replace") } },
        dismissButton = { TextButton(onClick = { showCsvDialog = false; csvReplace = false; openCsv.launch(arrayOf("text/*", "*/*")) }) { Text("Merge") } },
    )
}
