package com.yzquierdo.relay.transport

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.Context
import android.os.Build
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Bluetooth LE serial bridge: the BT-A1D / BT-1AD style K-plug adapters and radios with built-in BLE
 * programming. These expose a transparent UART over GATT; we try the common UART service layouts and fall
 * back to "any service with one notify + one write characteristic".
 *
 * Note: the exact GATT layout of Baofeng's adapters isn't published, so treat this as experimental until
 * it's been tested with your adapter. The "Diagnostics" line in the Radio tab shows which UUIDs were used.
 */
@SuppressLint("MissingPermission")
@Suppress("DEPRECATION")
class BleSerialTransport private constructor(
    private val gatt: BluetoothGatt,
    private val writeChar: BluetoothGattCharacteristic,
    private val rx: LinkedBlockingQueue<Byte>,
    private val writeDone: java.util.concurrent.Semaphore,
    override val label: String,
) : RadioTransport {

    private val chunk = 20

    override fun write(data: ByteArray) {
        val noResp = writeChar.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0
        val type = if (noResp) BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE else BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        var i = 0
        while (i < data.size) {
            val part = data.copyOfRange(i, minOf(data.size, i + chunk))
            writeDone.drainPermits()
            val ok = if (Build.VERSION.SDK_INT >= 33) {
                gatt.writeCharacteristic(writeChar, part, type) == BluetoothGatt.GATT_SUCCESS
            } else {
                writeChar.writeType = type
                writeChar.value = part
                gatt.writeCharacteristic(writeChar)
            }
            if (!ok) throw RadioIoException("Bluetooth write failed")
            if (!writeDone.tryAcquire(2, TimeUnit.SECONDS)) throw RadioIoException("Bluetooth write timed out")
            i += chunk
        }
    }

    override fun read(n: Int, timeoutMs: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream(n)
        val deadline = System.currentTimeMillis() + timeoutMs
        while (out.size() < n) {
            val left = deadline - System.currentTimeMillis()
            if (left <= 0) break
            val b = rx.poll(left, TimeUnit.MILLISECONDS) ?: break
            out.write(b.toInt())
        }
        return out.toByteArray()
    }

    override fun clearInput() {
        Thread.sleep(50)
        rx.clear()
    }

    override fun close() {
        runCatching { gatt.disconnect() }
        runCatching { gatt.close() }
    }

    companion object {
        private val CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
        private fun u16(x: String) = UUID.fromString("0000$x-0000-1000-8000-00805f9b34fb")

        /** (service, notify char, write char) layouts used by common BLE-UART modules. */
        private val KNOWN = listOf(
            Triple(u16("ffe0"), u16("ffe1"), u16("ffe1")), // HM-10 / CC254x
            Triple(u16("ffe0"), u16("ffe1"), u16("ffe2")),
            Triple(u16("fff0"), u16("fff1"), u16("fff2")),
            Triple(
                UUID.fromString("6e400001-b5a3-f393-e0a9-e50e24dcca9e"),
                UUID.fromString("6e400003-b5a3-f393-e0a9-e50e24dcca9e"),
                UUID.fromString("6e400002-b5a3-f393-e0a9-e50e24dcca9e"),
            ), // Nordic UART
        )

        data class Found(val device: BluetoothDevice, val name: String, val rssi: Int)

        /** Emits nearby BLE devices that advertise a name. Collect for a few seconds, then cancel. */
        fun scan(context: Context): Flow<Found> = callbackFlow {
            val adapter = (context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
            val scanner = adapter?.bluetoothLeScanner ?: run { close(RadioIoException("Bluetooth is off")); return@callbackFlow }
            val cb = object : ScanCallback() {
                override fun onScanResult(callbackType: Int, result: ScanResult) {
                    val name = result.scanRecord?.deviceName ?: result.device.name ?: return
                    trySend(Found(result.device, name, result.rssi))
                }
                override fun onScanFailed(errorCode: Int) { close(RadioIoException("Bluetooth scan failed ($errorCode)")) }
            }
            scanner.startScan(cb)
            awaitClose { runCatching { scanner.stopScan(cb) } }
        }

        fun open(context: Context, device: BluetoothDevice): BleSerialTransport {
            val rx = LinkedBlockingQueue<Byte>()
            val connected = CountDownLatch(1)
            val discovered = CountDownLatch(1)
            val descWritten = CountDownLatch(1)
            val writeDone = java.util.concurrent.Semaphore(0)
            var failure: String? = null

            val cb = object : BluetoothGattCallback() {
                override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
                    if (newState == BluetoothProfile.STATE_CONNECTED) connected.countDown()
                    else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                        failure = failure ?: "Bluetooth disconnected (status $status)"
                        connected.countDown(); discovered.countDown(); descWritten.countDown()
                        writeDone.release()
                    }
                }
                override fun onServicesDiscovered(g: BluetoothGatt, status: Int) { discovered.countDown() }
                override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) { descWritten.countDown() }
                override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) { writeDone.release() }

                @Deprecated("pre-33")
                override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
                    c.value?.forEach { rx.offer(it) }
                }
                override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
                    value.forEach { rx.offer(it) }
                }
            }

            val gatt = device.connectGatt(context, false, cb, BluetoothDevice.TRANSPORT_LE)
            fun fail(msg: String): Nothing { runCatching { gatt.close() }; throw RadioIoException(msg) }

            if (!connected.await(10, TimeUnit.SECONDS) || failure != null) fail(failure ?: "Bluetooth connect timed out")
            gatt.discoverServices()
            if (!discovered.await(10, TimeUnit.SECONDS) || failure != null) fail(failure ?: "Service discovery timed out")

            var notify: BluetoothGattCharacteristic? = null
            var write: BluetoothGattCharacteristic? = null
            for ((s, n, w) in KNOWN) {
                val svc = gatt.getService(s) ?: continue
                val nc = svc.getCharacteristic(n); val wc = svc.getCharacteristic(w)
                if (nc != null && wc != null) { notify = nc; write = wc; break }
            }
            if (notify == null || write == null) {
                for (svc in gatt.services) {
                    val nc = svc.characteristics.firstOrNull { it.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0 }
                    val wc = svc.characteristics.firstOrNull {
                        it.properties and (BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0
                    }
                    if (nc != null && wc != null) { notify = nc; write = wc; break }
                }
            }
            if (notify == null || write == null) fail("No serial service found on this Bluetooth device")

            gatt.setCharacteristicNotification(notify, true)
            notify.getDescriptor(CCCD)?.let { d ->
                if (Build.VERSION.SDK_INT >= 33) {
                    gatt.writeDescriptor(d, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                } else {
                    d.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                    gatt.writeDescriptor(d)
                }
                descWritten.await(5, TimeUnit.SECONDS)
            }
            if (failure != null) fail(failure!!)

            val shortId = { u: UUID -> u.toString().substring(4, 8) }
            val name = device.name ?: device.address
            return BleSerialTransport(
                gatt, write, rx, writeDone,
                "BLE $name (svc ${shortId(notify.service.uuid)}, rx ${shortId(notify.uuid)}, tx ${shortId(write.uuid)})",
            )
        }
    }
}
