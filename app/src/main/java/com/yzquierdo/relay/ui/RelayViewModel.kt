package com.yzquierdo.relay.ui

import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import android.hardware.usb.UsbDevice
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.yzquierdo.relay.radio.Channel
import com.yzquierdo.relay.radio.ChirpCsv
import com.yzquierdo.relay.radio.RadioImage
import com.yzquierdo.relay.radio.RadioSettings
import com.yzquierdo.relay.radio.Uv5rCodec
import com.yzquierdo.relay.radio.Uv5rLayout
import com.yzquierdo.relay.radio.Uv5rProtocol
import com.yzquierdo.relay.repeater.Repeater
import com.yzquierdo.relay.repeater.RepeaterBook
import com.yzquierdo.relay.transport.BleSerialTransport
import com.yzquierdo.relay.transport.IdentMismatchException
import com.yzquierdo.relay.transport.RadioTransport
import com.yzquierdo.relay.transport.UsbSerialTransport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.resume

data class UiState(
    val image: RadioImage = RadioImage.blank(),
    val channels: List<Channel> = emptyList(),
    val settings: RadioSettings = RadioSettings(),
    val hasRadioData: Boolean = false,
    val dirty: Boolean = false,
    val connection: String? = null,
    val busy: Boolean = false,
    val progress: Float? = null,
    val status: String = "Not connected",
    val log: List<String> = emptyList(),
    val usbDevices: List<UsbDevice> = emptyList(),
    val bleDevices: List<BleSerialTransport.Found> = emptyList(),
    val scanningBle: Boolean = false,
    val repeaters: List<Repeater> = emptyList(),
    val repeaterStatus: String = "",
    val mismatch: IdentMismatchException? = null,
)

class RelayViewModel(app: Application) : AndroidViewModel(app) {
    private val ctx: Context get() = getApplication()
    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state

    private var transport: RadioTransport? = null
    private var bleScanJob: Job? = null

    init { refreshUsb() }

    // ---------- logging / helpers ----------
    private fun log(msg: String) {
        val t = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        _state.update { it.copy(status = msg, log = (listOf("$t  $msg") + it.log).take(100)) }
    }

    private fun setImage(img: RadioImage, dirty: Boolean, fromRadio: Boolean? = null) {
        _state.update {
            it.copy(
                image = img,
                channels = Uv5rCodec.decodeChannels(img.mem),
                settings = Uv5rCodec.decodeSettings(img.mem),
                dirty = dirty,
                hasRadioData = fromRadio ?: it.hasRadioData,
            )
        }
    }

    private fun edit(block: (ByteArray) -> Unit) {
        val img = _state.value.image.copy()
        block(img.mem)
        setImage(img, dirty = true)
    }

    private fun runIo(label: String, block: suspend () -> Unit) {
        if (_state.value.busy) return
        viewModelScope.launch {
            _state.update { it.copy(busy = true, progress = null) }
            try { block() } catch (e: IdentMismatchException) {
                _state.update { it.copy(mismatch = e) }
                log(e.message ?: "Ident mismatch")
            } catch (e: Exception) {
                log("$label failed: ${e.message ?: e.javaClass.simpleName}")
            } finally {
                _state.update { it.copy(busy = false, progress = null) }
            }
        }
    }

    // ---------- connections ----------
    fun refreshUsb() {
        _state.update { it.copy(usbDevices = UsbSerialTransport.findDevices(ctx)) }
    }

    fun connectUsb(device: UsbDevice) = runIo("USB connect") {
        disconnectQuietly()
        val t = UsbSerialTransport.open(ctx, device)
        transport = t
        _state.update { it.copy(connection = t.label) }
        log("Connected: ${t.label}")
    }

    fun startBleScan() {
        bleScanJob?.cancel()
        _state.update { it.copy(bleDevices = emptyList(), scanningBle = true) }
        bleScanJob = viewModelScope.launch {
            try {
                withTimeoutOrNull(8_000) {
                    BleSerialTransport.scan(ctx).collect { f ->
                        _state.update { s ->
                            if (s.bleDevices.any { it.device.address == f.device.address }) s
                            else s.copy(bleDevices = (s.bleDevices + f).sortedByDescending { it.rssi })
                        }
                    }
                }
            } catch (e: Exception) {
                log("Bluetooth scan: ${e.message}")
            } finally {
                _state.update { it.copy(scanningBle = false) }
            }
        }
    }

    fun connectBle(f: BleSerialTransport.Found) = runIo("Bluetooth connect") {
        bleScanJob?.cancel()
        disconnectQuietly()
        val t = withContext(Dispatchers.IO) { BleSerialTransport.open(ctx, f.device) }
        transport = t
        _state.update { it.copy(connection = t.label) }
        log("Connected: ${t.label}")
    }

    fun disconnect() {
        disconnectQuietly()
        log("Disconnected")
    }

    private fun disconnectQuietly() {
        transport?.close()
        transport = null
        _state.update { it.copy(connection = null) }
    }

    // ---------- clone ----------
    fun readRadio() = runIo("Read") {
        val t = transport ?: error("Connect a cable or Bluetooth adapter first")
        log("Reading radio…")
        val img = withContext(Dispatchers.IO) {
            Uv5rProtocol(t).download { p -> _state.update { it.copy(progress = p) } }
        }
        setImage(img, dirty = false, fromRadio = true)
        log("Read OK — ${_state.value.channels.size} channels (ident ${img.identHex})")
    }

    fun writeRadio(force: Boolean = false) = runIo("Write") {
        val t = transport ?: error("Connect a cable or Bluetooth adapter first")
        _state.update { it.copy(mismatch = null) }
        if (!_state.value.hasRadioData && !force) {
            error("Read the radio once before writing, so its settings block is preserved")
        }
        log("Writing radio…")
        val img = _state.value.image
        withContext(Dispatchers.IO) {
            Uv5rProtocol(t).upload(img, force) { p -> _state.update { it.copy(progress = p) } }
        }
        _state.update { it.copy(dirty = false) }
        log("Write OK. Radio will restart.")
    }

    fun dismissMismatch() = _state.update { it.copy(mismatch = null) }

    // ---------- editing ----------
    fun saveChannel(ch: Channel) = edit { Uv5rCodec.encodeChannel(it, ch) }
    fun deleteChannel(index: Int) = edit { Uv5rCodec.eraseChannel(it, index) }
    fun updateSettings(s: RadioSettings) = edit { Uv5rCodec.encodeSettings(it, s) }
    fun setScan(ch: Channel, on: Boolean) = saveChannel(ch.copy(scanAdd = on))
    fun setAllScan(on: Boolean) = edit { mem ->
        Uv5rCodec.decodeChannels(mem).forEach { Uv5rCodec.encodeChannel(mem, it.copy(scanAdd = on)) }
    }

    fun nextFreeSlot(): Int? = Uv5rCodec.firstFreeChannel(_state.value.image.mem)

    // ---------- files ----------
    fun backupBytes(): ByteArray = _state.value.image.toBackup()

    fun loadBackup(bytes: ByteArray) {
        try {
            setImage(RadioImage.fromBackup(bytes), dirty = true, fromRadio = true)
            log("Loaded image (${_state.value.channels.size} channels). Write to radio to apply.")
        } catch (e: Exception) { log("Load failed: ${e.message}") }
    }

    fun exportCsv(): String = ChirpCsv.export(_state.value.channels)

    /** [replace] wipes all channels first; otherwise imported channels fill free slots if their slot is taken. */
    fun importCsv(text: String, replace: Boolean) {
        val incoming = ChirpCsv.import(text)
        if (incoming.isEmpty()) { log("No channels found in CSV"); return }
        var skipped = 0
        edit { mem ->
            if (replace) (0 until Uv5rLayout.CHANNELS).forEach { Uv5rCodec.eraseChannel(mem, it) }
            for (c in incoming) {
                if (!Uv5rLayout.inBand(c.rxHz)) { skipped++; continue }
                val slot = if (replace || Uv5rCodec.decodeChannel(mem, c.index) == null) c.index
                else Uv5rCodec.firstFreeChannel(mem)
                if (slot == null) { skipped++; continue }
                Uv5rCodec.encodeChannel(mem, c.copy(index = slot))
            }
        }
        log("Imported ${incoming.size - skipped} channels" + if (skipped > 0) " ($skipped skipped: out of band or no free slots)" else "")
    }

    // ---------- repeaters ----------
    fun findRepeaters(radiusKm: Double, email: String) {
        viewModelScope.launch {
            _state.update { it.copy(repeaterStatus = "Getting your location…", repeaters = emptyList()) }
            try {
                val loc = currentLocation() ?: error("Couldn't get a location. Turn on location and try again.")
                val state = withContext(Dispatchers.IO) { stateFor(loc) } ?: error("Couldn't work out your state from your location")
                _state.update { it.copy(repeaterStatus = "Searching RepeaterBook in $state…") }
                val list = withContext(Dispatchers.IO) {
                    RepeaterBook.fetchNear(state, loc.latitude, loc.longitude, radiusKm, email)
                }
                _state.update {
                    it.copy(repeaters = list, repeaterStatus = "${list.size} analog repeaters within ${"%.0f".format(radiusKm * 0.621371)} mi")
                }
            } catch (e: Exception) {
                _state.update { it.copy(repeaterStatus = "Search failed: ${e.message}") }
            }
        }
    }

    fun addRepeaters(list: List<Repeater>) {
        var added = 0
        edit { mem ->
            for (r in list) {
                val slot = Uv5rCodec.firstFreeChannel(mem) ?: break
                Uv5rCodec.encodeChannel(mem, r.toChannel(slot))
                added++
            }
        }
        log("Added $added repeaters to channels" + if (added < list.size) " (memory full)" else "")
    }

    @SuppressLint("MissingPermission")
    private suspend fun currentLocation(): Location? {
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val providers = listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)
            .filter { runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) }
        if (Build.VERSION.SDK_INT >= 30) {
            for (p in providers) {
                val l = withTimeoutOrNull(15_000) {
                    suspendCancellableCoroutine<Location?> { cont ->
                        lm.getCurrentLocation(p, null, ctx.mainExecutor) { cont.resume(it) }
                    }
                }
                if (l != null) return l
            }
        }
        return providers.mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }.maxByOrNull { it.time }
    }

    @Suppress("DEPRECATION")
    private fun stateFor(loc: Location): String? = runCatching {
        Geocoder(ctx, Locale.US).getFromLocation(loc.latitude, loc.longitude, 1)?.firstOrNull()?.adminArea
    }.getOrNull()

    override fun onCleared() {
        transport?.close()
    }
}
