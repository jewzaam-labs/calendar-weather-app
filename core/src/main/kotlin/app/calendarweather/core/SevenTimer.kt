package app.calendarweather.core

import kotlinx.serialization.json.*
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** 7Timer astro product, 3-hourly. Only seeing and transparency are used. */
class SevenTimerProvider(private val http: HttpClient, private val base: String = "https://www.7timer.info") : AstroProvider {
    override fun fetch(lat: Double, lon: Double): List<AstroPoint> {
        val r = http.get("$base/bin/astro.php?lon=$lon&lat=$lat&ac=0&unit=metric&output=json&tzshift=0", mapOf("User-Agent" to USER_AGENT))
        if (r.code != 200) throw ProviderException("7Timer HTTP ${r.code}")
        return parse(r.body)
    }

    fun parse(body: String): List<AstroPoint> {
        try {
            val o = Json.parseToJsonElement(body).jsonObject
            val init = LocalDateTime.parse(o["init"]!!.jsonPrimitive.content, DateTimeFormatter.ofPattern("yyyyMMddHH")).toEpochSecond(ZoneOffset.UTC)
            // 7Timer uses -9999 for "no data"
            fun ok(e: JsonElement?) = e?.jsonPrimitive?.intOrNull?.takeIf { it > 0 }
            return o["dataseries"]!!.jsonArray.map {
                val d = it.jsonObject
                AstroPoint(init + d["timepoint"]!!.jsonPrimitive.long * 3600, ok(d["seeing"]), ok(d["transparency"]))
            }
        } catch (e: Exception) { throw ProviderException("7Timer parse", e) }
    }
}
