package com.yzquierdo.relay.repeater

import com.yzquierdo.relay.radio.Channel
import com.yzquierdo.relay.radio.Tone
import com.yzquierdo.relay.radio.Uv5rLayout
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

data class Repeater(
    val callsign: String,
    val outputHz: Long,
    val inputHz: Long,
    val toneHz: Double?,      // PL / CTCSS needed to open the repeater
    val tsqHz: Double?,       // tone the repeater sends back, if any
    val dcs: Int?,
    val city: String,
    val lat: Double,
    val lon: Double,
    val distanceKm: Double,
    val use: String,
    val operational: Boolean,
) {
    val distanceMi get() = distanceKm * 0.621371

    fun toChannel(index: Int): Channel = Channel(
        index = index,
        rxHz = outputHz,
        txHz = inputHz,
        name = callsign.take(Uv5rLayout.NAME_LEN),
        txTone = when {
            toneHz != null -> Tone.Ctcss(toneHz)
            dcs != null -> Tone.Dcs(dcs)
            else -> Tone.None
        },
        rxTone = when {
            tsqHz != null -> Tone.Ctcss(tsqHz)
            dcs != null -> Tone.Dcs(dcs)
            else -> Tone.None
        },
        wide = true,
    )
}

/**
 * RepeaterBook export API (North America). RepeaterBook asks every app to send a descriptive User-Agent
 * with a contact address, and may require an approved app token for heavy use — see repeaterbook.com.
 * If the API refuses, export a CHIRP CSV from the RepeaterBook site and import it in the Channels tab.
 */
object RepeaterBook {
    private const val ENDPOINT = "https://www.repeaterbook.com/api/export.php"

    fun fetchNear(
        state: String,
        lat: Double,
        lon: Double,
        radiusKm: Double,
        contactEmail: String,
    ): List<Repeater> {
        val url = URL("$ENDPOINT?state=${URLEncoder.encode(state, "UTF-8")}")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            setRequestProperty("User-Agent", "Relay/0.1 (Android Baofeng programmer; ${contactEmail.ifBlank { "no-contact" }})")
            setRequestProperty("Accept", "application/json")
        }
        try {
            val code = conn.responseCode
            val body = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.readText().orEmpty()
            if (code !in 200..299) throw IllegalStateException("RepeaterBook returned HTTP $code. ${body.take(200)}")
            return parse(body, lat, lon).filter { it.distanceKm <= radiusKm }.sortedBy { it.distanceKm }
        } finally {
            conn.disconnect()
        }
    }

    internal fun parse(json: String, lat: Double, lon: Double): List<Repeater> {
        val root = JSONObject(json)
        if (root.has("status") && root.optString("status") == "error") {
            throw IllegalStateException(root.optString("message", "RepeaterBook error"))
        }
        val arr = root.optJSONArray("results") ?: return emptyList()
        val out = ArrayList<Repeater>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val out1 = mhzToHz(o.optString("Frequency")) ?: continue
            val inp = mhzToHz(o.optString("Input Freq")) ?: out1
            if (!Uv5rLayout.inBand(out1) || !Uv5rLayout.inBand(inp)) continue
            if (o.optString("FM Analog", "Yes") != "Yes") continue
            val rLat = o.optString("Lat").toDoubleOrNull() ?: continue
            val rLon = o.optString("Long").toDoubleOrNull() ?: continue
            out += Repeater(
                callsign = o.optString("Callsign"),
                outputHz = out1,
                inputHz = inp,
                toneHz = toneOrNull(o.optString("PL")),
                tsqHz = toneOrNull(o.optString("TSQ")),
                dcs = o.optString("PL").takeIf { it.startsWith("D", ignoreCase = true) }
                    ?.drop(1)?.filter { it.isDigit() }?.toIntOrNull()
                    ?.takeIf { it in Uv5rLayout.DCS_CODES },
                city = o.optString("Nearest City"),
                lat = rLat, lon = rLon,
                distanceKm = haversineKm(lat, lon, rLat, rLon),
                use = o.optString("Use"),
                operational = o.optString("Operational Status", "On-air").contains("On", ignoreCase = true),
            )
        }
        return out
    }

    private fun mhzToHz(s: String) = s.trim().toDoubleOrNull()?.let { Math.round(it * 1e6 / 10) * 10 }
    private fun toneOrNull(s: String) = s.trim().toDoubleOrNull()?.takeIf { it in 60.0..260.0 }

    fun haversineKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6371.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2).pow(2) + cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
        return 2 * r * asin(sqrt(a))
    }
}
