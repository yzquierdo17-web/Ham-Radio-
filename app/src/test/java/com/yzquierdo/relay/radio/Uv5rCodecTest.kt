package com.yzquierdo.relay.radio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class Uv5rCodecTest {

    private fun blank() = ByteArray(Uv5rLayout.MAIN_SIZE) { 0xFF.toByte() }

    @Test fun dcsListHas105Codes() {
        assertEquals(105, Uv5rLayout.DCS_CODES.size)
        assertEquals(0x69, Uv5rLayout.DCS_CODES.size) // last normal index = 0x69, inverted starts at 0x6A
    }

    @Test fun bcdIsLittleEndian() {
        val b = ByteArray(4)
        Bcd.encodeLe(14_652_000L, b, 0, 4) // 146.520 MHz in 10 Hz units
        assertEquals(listOf(0x00, 0x20, 0x65, 0x14), b.map { it.toInt() and 0xFF })
        assertEquals(14_652_000L, Bcd.decodeLe(b, 0, 4))
    }

    @Test fun tonesRoundTrip() {
        val cases = listOf(Tone.None, Tone.Ctcss(100.0), Tone.Ctcss(67.0), Tone.Dcs(23), Tone.Dcs(754, true), Tone.Dcs(645))
        for (t in cases) assertEquals(t, Uv5rCodec.decodeTone(Uv5rCodec.encodeTone(t)))
        assertEquals(1000, Uv5rCodec.encodeTone(Tone.Ctcss(100.0)))
        assertEquals(1, Uv5rCodec.encodeTone(Tone.Dcs(23)))
        assertEquals(0x6A, Uv5rCodec.encodeTone(Tone.Dcs(23, true)))
    }

    @Test fun channelRoundTrip() {
        val mem = blank()
        val ch = Channel(
            index = 5, rxHz = 146_940_000L, txHz = 146_340_000L, name = "w1aw",
            txTone = Tone.Ctcss(100.0), rxTone = Tone.Dcs(131, true),
            wide = false, power = Power.LOW, scanAdd = false, busyLock = true,
        )
        Uv5rCodec.encodeChannel(mem, ch)
        assertEquals(ch.copy(name = "W1AW"), Uv5rCodec.decodeChannel(mem, 5))
        assertNull(Uv5rCodec.decodeChannel(mem, 4))
        assertEquals(0, Uv5rCodec.firstFreeChannel(mem))
        assertEquals(6, Uv5rCodec.firstFreeChannel(mem, from = 5))
    }

    @Test fun uhfFlagAndTxOff() {
        val mem = blank()
        Uv5rCodec.encodeChannel(mem, Channel(index = 0, rxHz = 462_562_500L, txHz = null))
        val back = Uv5rCodec.decodeChannel(mem, 0)!!
        assertNull(back.txHz)
        assertEquals(0x10, mem[12].toInt() and 0x10)
    }

    @Test fun eraseClearsNameToo() {
        val mem = blank()
        Uv5rCodec.encodeChannel(mem, Channel(index = 2, rxHz = 145_000_000L, name = "TEST"))
        Uv5rCodec.eraseChannel(mem, 2)
        assertNull(Uv5rCodec.decodeChannel(mem, 2))
        assertEquals(0xFF, mem[Uv5rLayout.NAME_BASE + 32].toInt() and 0xFF)
    }

    @Test fun settingsRoundTrip() {
        val mem = blank()
        val s = RadioSettings(squelch = 5, batterySave = 2, vox = 4, backlight = 3, dualWatch = false, beep = false, timeoutIndex = 11, voice = 0)
        Uv5rCodec.encodeSettings(mem, s)
        assertEquals(s, Uv5rCodec.decodeSettings(mem))
    }

    @Test fun csvRoundTrip() {
        val chans = listOf(
            Channel(0, 146_520_000L, name = "CALL"),
            Channel(1, 146_940_000L, 146_340_000L, "RPT", txTone = Tone.Ctcss(100.0)),
            Channel(2, 147_000_000L, 147_600_000L, "TSQ", txTone = Tone.Ctcss(88.5), rxTone = Tone.Ctcss(88.5), power = Power.LOW),
            Channel(3, 442_000_000L, 447_000_000L, "DCS", txTone = Tone.Dcs(23), rxTone = Tone.Dcs(23, true), wide = false),
            Channel(4, 446_000_000L, 446_000_000L, "X", txTone = Tone.Ctcss(100.0), rxTone = Tone.Dcs(71), scanAdd = false),
            Channel(5, 162_550_000L, null, "NOAA"),
        )
        val back = ChirpCsv.import(ChirpCsv.export(chans))
        assertEquals(chans, back)
    }
}
