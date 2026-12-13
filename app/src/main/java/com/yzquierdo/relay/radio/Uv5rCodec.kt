package com.yzquierdo.relay.radio

/**
 * Memory layout of the classic Baofeng UV-5R family (UV-5R, UV-5RA, UV-5R+, UV-5RE, UV-82 and clones),
 * addressed exactly as the radio addresses it (no CHIRP ident prefix). Ported from CHIRP's uv5r driver.
 *
 *  0x0000  128 x 16-byte channel records
 *  0x0E20  settings block
 *  0x1000  128 x 16-byte name records (7 chars used)
 */
object Uv5rLayout {
    const val MAIN_SIZE = 0x1800
    const val CHANNELS = 128
    const val CH_BASE = 0x0000
    const val NAME_BASE = 0x1000
    const val SETTINGS_BASE = 0x0E20
    const val NAME_LEN = 7

    /** UV-5R DCS list = standard 104 codes + 645, stored as a 1-based index. */
    val DCS_CODES = intArrayOf(
        23, 25, 26, 31, 32, 36, 43, 47, 51, 53, 54, 65, 71, 72, 73, 74,
        114, 115, 116, 122, 125, 131, 132, 134, 143, 145, 152, 155, 156, 162, 165, 172, 174,
        205, 212, 223, 225, 226, 243, 244, 245, 246, 251, 252, 255, 261, 263, 265, 266, 271, 274,
        306, 311, 315, 325, 331, 332, 343, 346, 351, 356, 364, 365, 371,
        411, 412, 413, 423, 431, 432, 445, 446, 452, 454, 455, 462, 464, 465, 466,
        503, 506, 516, 523, 526, 532, 546, 565,
        606, 612, 624, 627, 631, 632, 645, 654, 662, 664,
        703, 712, 723, 731, 732, 734, 743, 754,
    )

    /** Bands the UV-5R can receive (and on stock firmware transmit) on. */
    fun inBand(hz: Long) = hz in 136_000_000L..174_000_000L || hz in 400_000_000L..520_000_000L
}

object Uv5rCodec {
    private const val INVERTED_BASE = 0x6A

    fun decodeChannels(mem: ByteArray): List<Channel> =
        (0 until Uv5rLayout.CHANNELS).mapNotNull { decodeChannel(mem, it) }

    fun decodeChannel(mem: ByteArray, i: Int): Channel? {
        val o = Uv5rLayout.CH_BASE + i * 16
        if ((0 until 4).all { mem.u8(o + it) == 0xFF }) return null
        val rx = Bcd.decodeLe(mem, o, 4) ?: return null
        val tx = if ((0 until 4).all { mem.u8(o + 4 + it) == 0xFF }) null else Bcd.decodeLe(mem, o + 4, 4)
        val b14 = mem.u8(o + 14)
        val b15 = mem.u8(o + 15)
        return Channel(
            index = i,
            rxHz = rx * 10,
            txHz = tx?.times(10),
            name = decodeName(mem, i),
            rxTone = decodeTone(mem.u16le(o + 8)),
            txTone = decodeTone(mem.u16le(o + 10)),
            power = if (b14 and 0x03 == 0) Power.HIGH else Power.LOW,
            wide = b15 and 0x40 != 0,
            busyLock = b15 and 0x08 != 0,
            scanAdd = b15 and 0x04 != 0,
        )
    }

    /** Writes [ch] into [mem] at its index, preserving bits we don't model. */
    fun encodeChannel(mem: ByteArray, ch: Channel) {
        require(ch.index in 0 until Uv5rLayout.CHANNELS) { "Channel index out of range" }
        val o = Uv5rLayout.CH_BASE + ch.index * 16
        val wasEmpty = (0 until 4).all { mem.u8(o + it) == 0xFF }
        if (wasEmpty) for (k in 0 until 16) mem[o + k] = 0

        Bcd.encodeLe(ch.rxHz / 10, mem, o, 4)
        if (ch.txHz == null) for (k in 4 until 8) mem[o + k] = 0xFF.toByte()
        else Bcd.encodeLe(ch.txHz / 10, mem, o + 4, 4)

        mem.putU16le(o + 8, encodeTone(ch.rxTone))
        mem.putU16le(o + 10, encodeTone(ch.txTone))

        // byte 12: unused:3 isuhf:1 scode:4
        var b12 = mem.u8(o + 12) and 0xEF
        if (ch.rxHz >= 400_000_000L) b12 = b12 or 0x10
        mem[o + 12] = b12.toByte()

        // byte 14: mailicon:3 unknown:3 lowpower:2
        mem[o + 14] = ((mem.u8(o + 14) and 0xFC) or (if (ch.power == Power.LOW) 1 else 0)).toByte()

        // byte 15: unknown:1 wide:1 unknown:2 bcl:1 scan:1 pttid:2
        var b15 = mem.u8(o + 15) and 0xB3
        if (ch.wide) b15 = b15 or 0x40
        if (ch.busyLock) b15 = b15 or 0x08
        if (ch.scanAdd) b15 = b15 or 0x04
        mem[o + 15] = b15.toByte()

        encodeName(mem, ch.index, ch.name)
    }

    fun eraseChannel(mem: ByteArray, i: Int) {
        val o = Uv5rLayout.CH_BASE + i * 16
        for (k in 0 until 16) mem[o + k] = 0xFF.toByte()
        val n = Uv5rLayout.NAME_BASE + i * 16
        for (k in 0 until 16) mem[n + k] = 0xFF.toByte()
    }

    fun firstFreeChannel(mem: ByteArray, from: Int = 0): Int? =
        (from until Uv5rLayout.CHANNELS).firstOrNull { decodeChannel(mem, it) == null }

    fun decodeTone(v: Int): Tone {
        val codes = Uv5rLayout.DCS_CODES
        return when {
            v == 0 || v == 0xFFFF -> Tone.None
            v >= 0x0258 -> Tone.Ctcss(v / 10.0)
            v >= INVERTED_BASE -> codes.getOrNull(v - INVERTED_BASE)?.let { Tone.Dcs(it, true) } ?: Tone.None
            else -> codes.getOrNull(v - 1)?.let { Tone.Dcs(it, false) } ?: Tone.None
        }
    }

    fun encodeTone(t: Tone): Int = when (t) {
        Tone.None -> 0
        is Tone.Ctcss -> Math.round(t.hz * 10).toInt()
        is Tone.Dcs -> {
            val idx = Uv5rLayout.DCS_CODES.indexOf(t.code)
            require(idx >= 0) { "DCS code ${t.code} not supported by this radio" }
            if (t.inverted) idx + INVERTED_BASE else idx + 1
        }
    }

    private fun decodeName(mem: ByteArray, i: Int): String {
        val o = Uv5rLayout.NAME_BASE + i * 16
        val sb = StringBuilder()
        for (k in 0 until Uv5rLayout.NAME_LEN) {
            val c = mem.u8(o + k)
            if (c == 0xFF || c == 0x00) break
            sb.append(if (c in 0x20..0x7E) c.toChar() else ' ')
        }
        return sb.toString().trimEnd()
    }

    private fun encodeName(mem: ByteArray, i: Int, name: String) {
        val o = Uv5rLayout.NAME_BASE + i * 16
        val clean = name.uppercase().filter { it.code in 0x20..0x7E }.take(Uv5rLayout.NAME_LEN)
        for (k in 0 until Uv5rLayout.NAME_LEN) {
            mem[o + k] = if (k < clean.length) clean[k].code.toByte() else 0xFF.toByte()
        }
    }

    // ---- settings ----
    private object S {
        const val SQUELCH = 0; const val SAVE = 3; const val VOX = 4; const val ABR = 6
        const val TDR = 7; const val BEEP = 8; const val TIMEOUT = 9; const val VOICE = 14
    }

    fun decodeSettings(mem: ByteArray): RadioSettings {
        val b = Uv5rLayout.SETTINGS_BASE
        fun at(off: Int, max: Int, def: Int) = mem.u8(b + off).let { if (it in 0..max) it else def }
        return RadioSettings(
            squelch = at(S.SQUELCH, 9, 3),
            batterySave = at(S.SAVE, 4, 3),
            vox = at(S.VOX, 10, 0),
            backlight = at(S.ABR, 5, 5),
            dualWatch = mem.u8(b + S.TDR) == 1,
            beep = mem.u8(b + S.BEEP) == 1,
            timeoutIndex = at(S.TIMEOUT, 39, 7),
            voice = at(S.VOICE, 2, 1),
        )
    }

    fun encodeSettings(mem: ByteArray, s: RadioSettings) {
        val b = Uv5rLayout.SETTINGS_BASE
        mem[b + S.SQUELCH] = s.squelch.coerceIn(0, 9).toByte()
        mem[b + S.SAVE] = s.batterySave.coerceIn(0, 4).toByte()
        mem[b + S.VOX] = s.vox.coerceIn(0, 10).toByte()
        mem[b + S.ABR] = s.backlight.coerceIn(0, 5).toByte()
        mem[b + S.TDR] = (if (s.dualWatch) 1 else 0).toByte()
        mem[b + S.BEEP] = (if (s.beep) 1 else 0).toByte()
        mem[b + S.TIMEOUT] = s.timeoutIndex.coerceIn(0, 39).toByte()
        mem[b + S.VOICE] = s.voice.coerceIn(0, 2).toByte()
    }
}

object Bcd {
    /** Little-endian packed BCD → number, or null if any nibble is not a decimal digit. */
    fun decodeLe(b: ByteArray, off: Int, len: Int): Long? {
        var v = 0L
        for (k in len - 1 downTo 0) {
            val x = b.u8(off + k)
            val hi = x shr 4; val lo = x and 0x0F
            if (hi > 9 || lo > 9) return null
            v = v * 100 + hi * 10 + lo
        }
        return v
    }

    fun encodeLe(value: Long, b: ByteArray, off: Int, len: Int) {
        var v = value
        for (k in 0 until len) {
            val pair = (v % 100).toInt()
            b[off + k] = (((pair / 10) shl 4) or (pair % 10)).toByte()
            v /= 100
        }
    }
}

internal fun ByteArray.u8(i: Int) = this[i].toInt() and 0xFF
internal fun ByteArray.u16le(i: Int) = u8(i) or (u8(i + 1) shl 8)
internal fun ByteArray.putU16le(i: Int, v: Int) {
    this[i] = (v and 0xFF).toByte(); this[i + 1] = ((v shr 8) and 0xFF).toByte()
}
