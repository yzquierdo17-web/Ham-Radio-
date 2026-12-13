package com.yzquierdo.relay.radio

/**
 * Import/export in CHIRP's generic CSV format, so channel lists move between Relay, CHIRP and
 * RepeaterBook's "CHIRP" export.
 */
object ChirpCsv {
    private val HEADER = listOf(
        "Location", "Name", "Frequency", "Duplex", "Offset", "Tone", "rToneFreq", "cToneFreq",
        "DtcsCode", "DtcsPolarity", "RxDtcsCode", "CrossMode", "Mode", "TStep", "Skip", "Power",
        "Comment", "URCALL", "RPT1CALL", "RPT2CALL", "DVCODE",
    )

    fun export(channels: List<Channel>): String = buildString {
        appendLine(HEADER.joinToString(","))
        for (c in channels.sortedBy { it.index }) {
            val tx = c.txHz
            val (duplex, offset) = when {
                tx == null -> "off" to 0L
                tx == c.rxHz -> "" to 0L
                kotlin.math.abs(tx - c.rxHz) > 70_000_000L -> "split" to tx
                tx > c.rxHz -> "+" to (tx - c.rxHz)
                else -> "-" to (c.rxHz - tx)
            }
            val t = toneFields(c.txTone, c.rxTone)
            val row = listOf(
                c.index.toString(), c.name, mhz6(c.rxHz), duplex, mhz6(offset),
                t.mode, fmt("%.1f", t.rTone), fmt("%.1f", t.cTone),
                fmt("%03d", t.dtcs), t.polarity, fmt("%03d", t.rxDtcs), t.cross,
                if (c.wide) "FM" else "NFM", "5.00", if (c.scanAdd) "" else "S",
                if (c.power == Power.HIGH) "5.0W" else "1.0W", "", "", "", "", "",
            )
            appendLine(row.joinToString(",") { quote(it) })
        }
    }

    /** Parses CHIRP CSV. Channels keep their Location (clamped to 0..127); rows that can't be parsed are skipped. */
    fun import(text: String): List<Channel> {
        val lines = text.lineSequence().filter { it.isNotBlank() }.toList()
        if (lines.isEmpty()) return emptyList()
        val head = splitCsv(lines.first()).map { it.trim() }
        fun idx(name: String) = head.indexOf(name)
        val out = mutableListOf<Channel>()
        var autoIndex = 0
        for (line in lines.drop(1)) {
            val f = splitCsv(line)
            fun get(name: String) = idx(name).let { if (it in f.indices) f[it].trim() else "" }
            val rx = get("Frequency").toDoubleOrNull()?.let { (it * 1e6).toLong().roundTo(10) } ?: continue
            val loc = get("Location").toIntOrNull() ?: autoIndex
            autoIndex = loc + 1
            if (loc !in 0 until Uv5rLayout.CHANNELS) continue
            val off = get("Offset").toDoubleOrNull()?.let { (it * 1e6).toLong().roundTo(10) } ?: 0L
            val tx: Long? = when (get("Duplex")) {
                "+" -> rx + off
                "-" -> rx - off
                "split" -> off
                "off" -> null
                else -> rx
            }
            val (txTone, rxTone) = parseTones(
                get("Tone"), get("rToneFreq"), get("cToneFreq"), get("DtcsCode"),
                get("DtcsPolarity"), get("RxDtcsCode"), get("CrossMode"),
            )
            val power = get("Power").lowercase().let { p ->
                val w = p.removeSuffix("w").toDoubleOrNull()
                if (p.contains("low") || (w != null && w < 3.0)) Power.LOW else Power.HIGH
            }
            out += Channel(
                index = loc,
                rxHz = rx,
                txHz = tx,
                name = get("Name").take(Uv5rLayout.NAME_LEN),
                txTone = txTone,
                rxTone = rxTone,
                wide = get("Mode") != "NFM",
                power = power,
                scanAdd = get("Skip") != "S",
            )
        }
        return out
    }

    private data class ToneFields(
        val mode: String, val rTone: Double = 88.5, val cTone: Double = 88.5,
        val dtcs: Int = 23, val rxDtcs: Int = 23, val polarity: String = "NN", val cross: String = "Tone->Tone",
    )

    private fun toneFields(tx: Tone, rx: Tone): ToneFields {
        fun pol(t: Tone) = if (t is Tone.Dcs && t.inverted) "R" else "N"
        return when {
            tx == Tone.None && rx == Tone.None -> ToneFields("")
            tx is Tone.Ctcss && rx == Tone.None -> ToneFields("Tone", rTone = tx.hz)
            tx is Tone.Ctcss && rx is Tone.Ctcss && tx.hz == rx.hz -> ToneFields("TSQL", rTone = tx.hz, cTone = rx.hz)
            tx is Tone.Dcs && rx is Tone.Dcs && tx.code == rx.code ->
                ToneFields("DTCS", dtcs = tx.code, rxDtcs = rx.code, polarity = pol(tx) + pol(rx))
            else -> {
                val name = { t: Tone -> when (t) { is Tone.Ctcss -> "Tone"; is Tone.Dcs -> "DTCS"; Tone.None -> "" } }
                ToneFields(
                    "Cross",
                    rTone = (tx as? Tone.Ctcss)?.hz ?: 88.5,
                    cTone = (rx as? Tone.Ctcss)?.hz ?: 88.5,
                    dtcs = (tx as? Tone.Dcs)?.code ?: 23,
                    rxDtcs = (rx as? Tone.Dcs)?.code ?: 23,
                    polarity = pol(tx) + pol(rx),
                    cross = "${name(tx)}->${name(rx)}",
                )
            }
        }
    }

    private fun parseTones(
        mode: String, rTone: String, cTone: String, dtcs: String, pol: String, rxDtcs: String, cross: String,
    ): Pair<Tone, Tone> {
        val r = rTone.toDoubleOrNull() ?: 88.5
        val c = cTone.toDoubleOrNull() ?: 88.5
        val d = dtcs.toIntOrNull() ?: 23
        val rd = rxDtcs.toIntOrNull() ?: d
        val txInv = pol.getOrNull(0) == 'R'
        val rxInv = pol.getOrNull(1) == 'R'
        return when (mode) {
            "Tone" -> Tone.Ctcss(r) to Tone.None
            "TSQL" -> Tone.Ctcss(c) to Tone.Ctcss(c)
            "DTCS" -> Tone.Dcs(d, txInv) to Tone.Dcs(d, rxInv)
            "Cross" -> {
                val parts = cross.split("->")
                val txKind = parts.getOrElse(0) { "" }
                val rxKind = parts.getOrElse(1) { "" }
                val tx = when (txKind) { "Tone" -> Tone.Ctcss(r); "DTCS" -> Tone.Dcs(d, txInv); else -> Tone.None }
                val rx = when (rxKind) {
                    "Tone" -> Tone.Ctcss(c)
                    "DTCS" -> Tone.Dcs(rd, rxInv)
                    else -> Tone.None
                }
                tx to rx
            }
            else -> Tone.None to Tone.None
        }
    }

    private fun fmt(f: String, vararg a: Any) = String.format(java.util.Locale.ROOT, f, *a)
    private fun mhz6(hz: Long) = fmt("%.6f", hz / 1e6)
    private fun Long.roundTo(step: Long) = ((this + step / 2) / step) * step

    private fun quote(s: String) = if (s.any { it == ',' || it == '"' }) "\"" + s.replace("\"", "\"\"") + "\"" else s

    internal fun splitCsv(line: String): List<String> {
        val out = mutableListOf<String>()
        val cur = StringBuilder()
        var inQ = false
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            when {
                inQ && ch == '"' && i + 1 < line.length && line[i + 1] == '"' -> { cur.append('"'); i++ }
                ch == '"' -> inQ = !inQ
                ch == ',' && !inQ -> { out += cur.toString(); cur.clear() }
                else -> cur.append(ch)
            }
            i++
        }
        out += cur.toString()
        return out
    }
}
