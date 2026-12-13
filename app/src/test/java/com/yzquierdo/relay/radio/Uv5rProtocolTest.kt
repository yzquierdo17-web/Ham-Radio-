package com.yzquierdo.relay.radio

import com.yzquierdo.relay.transport.IdentMismatchException
import com.yzquierdo.relay.transport.RadioTransport
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Simulates a UV-5R on the end of the cable, following the clone protocol byte by byte. */
private class FakeUv5r(val magic: ByteArray, val ident: ByteArray) : RadioTransport {
    val mem = ByteArray(0x2000) { (it * 7).toByte() }
    private val out = ArrayDeque<Byte>()
    private val inBuf = ArrayList<Byte>()
    private var stage = 0 // 0 magic, 1 wait 0x02, 2 wait ack, 3 commands

    override val label = "fake"
    override fun clearInput() { out.clear() }
    override fun close() {}
    override fun read(n: Int, timeoutMs: Int): ByteArray {
        val r = ArrayList<Byte>()
        while (r.size < n && out.isNotEmpty()) r += out.removeFirst()
        return r.toByteArray()
    }

    override fun write(data: ByteArray) {
        inBuf.addAll(data.toList())
        process()
    }

    private fun reply(vararg b: Byte) { b.forEach { out.addLast(it) } }

    private fun process() {
        while (true) {
            when (stage) {
                0 -> {
                    if (inBuf.size < magic.size) return
                    val got = inBuf.take(magic.size).toByteArray()
                    if (got.contentEquals(magic)) { inBuf.subList(0, magic.size).clear(); stage = 1; reply(0x06) }
                    else { inBuf.clear(); return } // wrong magic: stay silent
                }
                1 -> { if (inBuf.isEmpty()) return; inBuf.removeAt(0); ident.forEach { out.addLast(it) }; stage = 2 }
                2 -> { if (inBuf.isEmpty()) return; inBuf.removeAt(0); reply(0x06); stage = 3 }
                3 -> {
                    if (inBuf.isEmpty()) return
                    when (inBuf[0]) {
                        0x06.toByte() -> { inBuf.removeAt(0); reply(0x06) }
                        0x50.toByte() -> stage = 0 // new session (real radio drops out of clone mode between sessions)
                        'S'.code.toByte() -> {
                            if (inBuf.size < 4) return
                            val addr = ((inBuf[1].toInt() and 0xFF) shl 8) or (inBuf[2].toInt() and 0xFF)
                            val len = inBuf[3].toInt() and 0xFF
                            reply('X'.code.toByte(), inBuf[1], inBuf[2], inBuf[3])
                            for (i in 0 until len) out.addLast(mem[addr + i])
                            inBuf.subList(0, 4).clear()
                        }
                        'X'.code.toByte() -> {
                            if (inBuf.size < 4) return
                            val len = inBuf[3].toInt() and 0xFF
                            if (inBuf.size < 4 + len) return
                            val addr = ((inBuf[1].toInt() and 0xFF) shl 8) or (inBuf[2].toInt() and 0xFF)
                            for (i in 0 until len) mem[addr + i] = inBuf[4 + i]
                            inBuf.subList(0, 4 + len).clear()
                            reply(0x06)
                        }
                        else -> inBuf.removeAt(0)
                    }
                }
            }
        }
    }
}

class Uv5rProtocolTest {
    private val ident = byteArrayOf(0xAA.toByte(), 0x30, 0x76, 0x04, 0x00, 0x05, 0x20, 0xDD.toByte())
    private val newMagic = byteArrayOf(0x50, 0xBB.toByte(), 0xFF.toByte(), 0x01, 0x25, 0x98.toByte(), 0x4D)
    private val oldMagic = byteArrayOf(0x50, 0xBB.toByte(), 0xFF.toByte(), 0x20, 0x12, 0x07, 0x25)

    @Test fun downloadThenUpload() {
        val radio = FakeUv5r(newMagic, ident)
        var lastProgress = 0f
        val img = Uv5rProtocol(radio).download { lastProgress = it }
        assertEquals(1f, lastProgress)
        assertArrayEquals(ident, img.ident)
        assertArrayEquals(radio.mem.copyOf(Uv5rLayout.MAIN_SIZE), img.mem)

        val edited = img.copy()
        Uv5rCodec.encodeChannel(edited.mem, Channel(0, 146_520_000L, name = "CALL"))
        val aux = radio.mem.copyOfRange(0x1800, 0x2000)
        Uv5rProtocol(radio).upload(edited) {}
        assertArrayEquals(edited.mem, radio.mem.copyOf(Uv5rLayout.MAIN_SIZE))
        assertArrayEquals("aux/calibration memory must be untouched", aux, radio.mem.copyOfRange(0x1800, 0x2000))
    }

    @Test fun fallsBackToOldMagic() {
        val radio = FakeUv5r(oldMagic, ident)
        assertArrayEquals(ident, Uv5rProtocol(radio).identify())
    }

    @Test fun refusesImageFromOtherRadio() {
        val radio = FakeUv5r(newMagic, ident)
        val other = RadioImage(byteArrayOf(0xAA.toByte(), 1, 2, 3, 4, 5, 6, 0xDD.toByte()), ByteArray(Uv5rLayout.MAIN_SIZE))
        var threw = false
        try { Uv5rProtocol(radio).upload(other) {} } catch (e: IdentMismatchException) { threw = true }
        assertTrue(threw)
    }
}
