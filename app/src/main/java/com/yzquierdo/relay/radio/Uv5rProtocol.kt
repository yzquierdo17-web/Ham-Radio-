package com.yzquierdo.relay.radio

import com.yzquierdo.relay.transport.IdentMismatchException
import com.yzquierdo.relay.transport.RadioIoException
import com.yzquierdo.relay.transport.RadioTransport

/**
 * Clone protocol for the classic UV-5R family, ported from CHIRP's uv5r driver.
 *
 * Handshake: send a 7-byte "magic" one byte at a time → radio ACKs 0x06 → send 0x02 → radio returns an
 * ident ending in 0xDD → send 0x06 → radio ACKs. Then:
 *   read : 'S' addrHi addrLo len  → 'X' addrHi addrLo len + data, we ACK, radio ACKs
 *   write: 'X' addrHi addrLo len + data → radio ACKs
 *
 * Every download/upload is its own session (the radio needs a fresh handshake each time).
 */
class Uv5rProtocol(private val t: RadioTransport) {

    companion object {
        private const val ACK: Byte = 0x06
        private const val READ_BLOCK = 0x40
        private const val WRITE_BLOCK = 0x10

        /** Newer firmware first (most radios sold today), then the original BFB291 magic. */
        private val MAGICS = listOf(
            bytes(0x50, 0xBB, 0xFF, 0x01, 0x25, 0x98, 0x4D),
            bytes(0x50, 0xBB, 0xFF, 0x20, 0x12, 0x07, 0x25),
        )

        private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }
    }

    fun identify(): ByteArray {
        var lastError = "No response from radio. Check the cable is pushed fully into the radio and the radio is on."
        for (attempt in 0 until 2) {
            for (magic in MAGICS) {
                t.clearInput()
                for (b in magic) {
                    t.write(byteArrayOf(b))
                    Thread.sleep(10)
                }
                val ack = t.read(1, 1000)
                if (ack.isEmpty()) continue
                if (ack[0] != ACK) { lastError = "Radio refused handshake (got 0x%02X)".format(ack[0]); continue }

                t.write(byteArrayOf(0x02))
                val ident = ArrayList<Byte>()
                for (i in 0 until 12) {
                    val b = t.read(1, 1000)
                    if (b.isEmpty()) break
                    ident += b[0]
                    if (b[0] == 0xDD.toByte()) break
                }
                if (ident.size != 8 && ident.size != 12) {
                    lastError = "Unexpected ident length ${ident.size}. This may be a newer model (5RH / 5RH Pro / UV-17 family) that needs a different driver."
                    continue
                }
                t.write(byteArrayOf(ACK))
                val ack2 = t.read(1, 1000)
                if (ack2.isEmpty() || ack2[0] != ACK) { lastError = "Radio did not confirm ident"; continue }
                return ident.toByteArray().copyOf(8)
            }
            Thread.sleep(1000)
        }
        throw RadioIoException(lastError)
    }

    fun download(progress: (Float) -> Unit): RadioImage {
        val ident = identify()
        val mem = ByteArray(Uv5rLayout.MAIN_SIZE)
        var addr = 0
        while (addr < Uv5rLayout.MAIN_SIZE) {
            readBlock(addr, READ_BLOCK).copyInto(mem, addr)
            addr += READ_BLOCK
            progress(addr / Uv5rLayout.MAIN_SIZE.toFloat())
        }
        return RadioImage(ident, mem)
    }

    /** Writes only the main block (channels, names, settings). Calibration/aux memory is never touched. */
    fun upload(image: RadioImage, force: Boolean = false, progress: (Float) -> Unit) {
        val ident = identify()
        val imageHasIdent = image.ident.any { it != 0.toByte() }
        if (!force && imageHasIdent && !ident.contentEquals(image.ident)) {
            throw IdentMismatchException(hex(image.ident), hex(ident))
        }
        var addr = 0
        while (addr < Uv5rLayout.MAIN_SIZE) {
            writeBlock(addr, image.mem.copyOfRange(addr, addr + WRITE_BLOCK))
            addr += WRITE_BLOCK
            progress(addr / Uv5rLayout.MAIN_SIZE.toFloat())
        }
    }

    private fun readBlock(addr: Int, size: Int): ByteArray {
        val cmd = byteArrayOf('S'.code.toByte(), (addr shr 8).toByte(), addr.toByte(), size.toByte())
        t.write(cmd)
        val head = t.read(4, 2000)
        val expect = byteArrayOf('X'.code.toByte(), cmd[1], cmd[2], cmd[3])
        if (!head.contentEquals(expect)) throw RadioIoException("Bad block header at 0x%04X: %s".format(addr, hex(head)))
        val data = t.read(size, 3000)
        if (data.size != size) throw RadioIoException("Short read at 0x%04X (%d/%d bytes)".format(addr, data.size, size))
        t.write(byteArrayOf(ACK))
        Thread.sleep(5)
        val ack = t.read(1, 500)
        if (ack.isNotEmpty() && ack[0] != ACK) throw RadioIoException("No ACK after block 0x%04X".format(addr))
        return data
    }

    private fun writeBlock(addr: Int, data: ByteArray) {
        val cmd = byteArrayOf('X'.code.toByte(), (addr shr 8).toByte(), addr.toByte(), data.size.toByte()) + data
        t.write(cmd)
        val ack = t.read(1, 2000)
        if (ack.isEmpty() || ack[0] != ACK) throw RadioIoException("Radio rejected write at 0x%04X".format(addr))
    }

    private fun hex(b: ByteArray) = b.joinToString(" ") { "%02X".format(it) }
}
