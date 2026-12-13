package com.yzquierdo.relay.radio

/** A sub-audible tone used for TX encode or RX decode. */
sealed interface Tone {
    data object None : Tone
    data class Ctcss(val hz: Double) : Tone
    data class Dcs(val code: Int, val inverted: Boolean = false) : Tone

    fun label(): String = when (this) {
        None -> "Off"
        is Ctcss -> "%.1f Hz".format(hz)
        is Dcs -> "D%03d%s".format(code, if (inverted) "I" else "N")
    }

    companion object {
        val CTCSS = doubleArrayOf(
            67.0, 69.3, 71.9, 74.4, 77.0, 79.7, 82.5, 85.4, 88.5, 91.5, 94.8, 97.4,
            100.0, 103.5, 107.2, 110.9, 114.8, 118.8, 123.0, 127.3, 131.8, 136.5,
            141.3, 146.2, 151.4, 156.7, 159.8, 162.2, 165.5, 167.9, 171.3, 173.8,
            177.3, 179.9, 183.5, 186.2, 189.9, 192.8, 196.6, 199.5, 203.5, 206.5,
            210.7, 218.1, 225.7, 229.1, 233.6, 241.8, 250.3, 254.1,
        )
    }
}

enum class Power { HIGH, LOW }

/**
 * One memory channel.
 * [txHz] == null means transmit is inhibited on this channel.
 */
data class Channel(
    val index: Int,
    val rxHz: Long,
    val txHz: Long? = rxHz,
    val name: String = "",
    val txTone: Tone = Tone.None,
    val rxTone: Tone = Tone.None,
    val wide: Boolean = true,
    val power: Power = Power.HIGH,
    val scanAdd: Boolean = true,
    val busyLock: Boolean = false,
) {
    val offsetHz: Long get() = (txHz ?: rxHz) - rxHz

    val duplexLabel: String
        get() = when {
            txHz == null -> "TX off"
            offsetHz == 0L -> "Simplex"
            offsetHz > 0 -> "+%.3f".format(offsetHz / 1e6)
            else -> "-%.3f".format(-offsetHz / 1e6)
        }

    companion object {
        fun mhz(hz: Long) = String.format(java.util.Locale.ROOT, "%.5f", hz / 1e6).trimEnd('0').let { if (it.endsWith('.')) it + "0" else it }
    }
}

/** Global radio settings exposed in the UI (subset of the UV-5R settings block). */
data class RadioSettings(
    val squelch: Int = 3,        // 0..9
    val batterySave: Int = 3,    // 0 off, 1..4 = 1:1..1:4
    val vox: Int = 0,            // 0 off, 1..10
    val backlight: Int = 5,      // 0 off, 1..5 seconds-ish levels
    val dualWatch: Boolean = true,
    val beep: Boolean = true,
    val timeoutIndex: Int = 7,   // TOT: (index+1)*15 seconds
    val voice: Int = 1,          // 0 off, 1 English, 2 Chinese
)
