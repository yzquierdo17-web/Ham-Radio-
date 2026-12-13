package com.yzquierdo.relay.transport

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.hoho.android.usbserial.driver.UsbSerialPort
import com.hoho.android.usbserial.driver.UsbSerialProber
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * K-plug programming cable over USB-OTG. Works with the usual cable chips: FTDI, Prolific PL2303
 * (genuine; some counterfeit chips refuse to work on any OS), CH340 and CP210x.
 */
class UsbSerialTransport private constructor(
    private val port: UsbSerialPort,
    override val label: String,
) : RadioTransport {

    override fun write(data: ByteArray) {
        try { port.write(data, 1000) } catch (e: Exception) { throw RadioIoException("USB write failed: ${e.message}") }
    }

    override fun read(n: Int, timeoutMs: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream(n)
        val buf = ByteArray(maxOf(64, port.readEndpoint?.maxPacketSize ?: 64))
        val deadline = System.currentTimeMillis() + timeoutMs
        while (out.size() < n) {
            val left = (deadline - System.currentTimeMillis()).toInt()
            if (left <= 0) break
            val got = try { port.read(buf, minOf(left, 200)) } catch (e: Exception) {
                throw RadioIoException("USB read failed: ${e.message}")
            }
            if (got > 0) pending.addAll(buf.copyOf(got).toList())
            while (out.size() < n && pending.isNotEmpty()) out.write(pending.removeFirst().toInt())
        }
        // Serve already-buffered bytes even if the loop above didn't run.
        while (out.size() < n && pending.isNotEmpty()) out.write(pending.removeFirst().toInt())
        return out.toByteArray()
    }

    /** Bytes the USB layer delivered beyond what the caller asked for. */
    private val pending = ArrayDeque<Byte>()

    override fun clearInput() {
        pending.clear()
        try { port.purgeHwBuffers(false, true) } catch (_: Exception) { }
        val buf = ByteArray(64)
        try { while (port.read(buf, 50) > 0) { /* drain */ } } catch (_: Exception) { }
    }

    override fun close() {
        try { port.close() } catch (_: Exception) { }
    }

    companion object {
        private const val ACTION_USB_PERMISSION = "com.yzquierdo.relay.USB_PERMISSION"

        fun findDevices(context: Context): List<UsbDevice> {
            val usb = context.getSystemService(Context.USB_SERVICE) as UsbManager
            return UsbSerialProber.getDefaultProber().findAllDrivers(usb).map { it.device }
        }

        suspend fun open(context: Context, device: UsbDevice): UsbSerialTransport {
            val usb = context.getSystemService(Context.USB_SERVICE) as UsbManager
            if (!usb.hasPermission(device) && !requestPermission(context, usb, device)) {
                throw RadioIoException("USB permission denied")
            }
            val driver = UsbSerialProber.getDefaultProber().probeDevice(device)
                ?: throw RadioIoException("Unsupported USB cable chip (VID %04X PID %04X)".format(device.vendorId, device.productId))
            val conn = usb.openDevice(device) ?: throw RadioIoException("Couldn't open USB device")
            val port = driver.ports.first()
            port.open(conn)
            port.setParameters(9600, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE)
            try { port.setDTR(true); port.setRTS(true) } catch (_: Exception) { }
            val name = driver.javaClass.simpleName.removeSuffix("SerialDriver")
            return UsbSerialTransport(port, "USB ($name)")
        }

        private suspend fun requestPermission(context: Context, usb: UsbManager, device: UsbDevice): Boolean =
            suspendCancellableCoroutine { cont ->
                val receiver = object : BroadcastReceiver() {
                    override fun onReceive(c: Context, intent: Intent) {
                        if (intent.action != ACTION_USB_PERMISSION) return
                        context.unregisterReceiver(this)
                        if (cont.isActive) cont.resume(intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false))
                    }
                }
                ContextCompat.registerReceiver(
                    context, receiver, IntentFilter(ACTION_USB_PERMISSION), ContextCompat.RECEIVER_NOT_EXPORTED,
                )
                val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
                val pi = PendingIntent.getBroadcast(
                    context, 0, Intent(ACTION_USB_PERMISSION).setPackage(context.packageName), flags,
                )
                usb.requestPermission(device, pi)
                cont.invokeOnCancellation { runCatching { context.unregisterReceiver(receiver) } }
            }
    }
}
