package com.tefilathaderech

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin

/**
 * Decides whether a point is still inside a built-up area, using OpenStreetMap
 * data through the public Overpass API.
 *
 * A point counts as "open road" only when ALL of these are zero:
 *  1. buildings within [NEAR_M] metres around you;
 *  2. buildings in a sector [AHEAD_M] metres AHEAD of you (±[AHEAD_HALF_ANGLE]°) –
 *     so a highway that crosses open land inside a city, with neighbourhoods ahead,
 *     does not count as having left the city;
 *  3. residential streets within [NEAR_M] metres (catches places where the
 *     buildings themselves were never mapped);
 *  4. residential / commercial / industrial land-use areas near or around you;
 *  5. a village / town / city / neighbourhood centre point within [PLACE_M] metres.
 *
 * Every check only ever makes the alert LATER, never earlier.
 * Results are cached on the phone so a familiar route still works without internet.
 */
class BuiltUpChecker(ctx: Context) {

    enum class Kind { BUILT_UP, OPEN, UNKNOWN }

    data class Result(val kind: Kind, val reason: String, val fromCache: Boolean = false)

    companion object {
        const val NEAR_M = 200
        const val AHEAD_M = 500
        const val AHEAD_HALF_ANGLE = 60
        const val PLACE_M = 600

        private const val CACHE_MAX = 4000

        private val ENDPOINTS = listOf(
            "https://overpass-api.de/api/interpreter",
            "https://overpass.private.coffee/api/interpreter",
            "https://overpass.kumi.systems/api/interpreter"
        )

        private val REASONS = listOf(
            "יש בניינים בקרבתך",
            "יש בניינים לפניך בכיוון הנסיעה",
            "יש רחובות מגורים בקרבתך",
            "אתה ליד אזור מגורים / מסחר / תעשייה",
            "אתה קרוב למרכז של יישוב",
            "אתה בתוך אזור מגורים / מסחר / תעשייה"
        )

        @Volatile private var preferredEndpoint = 0
    }

    private val cacheFile = File(ctx.applicationContext.filesDir, "builtup_cache.json")
    private var cache: JSONObject? = null

    /** [bearing] is the direction of travel in degrees (0 = north). */
    fun check(lat: Double, lon: Double, bearing: Float): Result {
        val key = cacheKey(lat, lon, bearing)
        val query = buildQuery(lat, lon, bearing)

        for (i in ENDPOINTS.indices) {
            val idx = (preferredEndpoint + i) % ENDPOINTS.size
            try {
                val res = runQuery(ENDPOINTS[idx], query) ?: continue
                preferredEndpoint = idx
                putCache(key, res.kind)
                return res
            } catch (_: Exception) {
                // try the next server
            }
        }

        // No server answered – fall back to what we learned on earlier drives.
        return when (getCache(key)) {
            Kind.OPEN -> Result(Kind.OPEN, "לפי נסיעה קודמת (אין אינטרנט)", fromCache = true)
            Kind.BUILT_UP -> Result(Kind.BUILT_UP, "לפי נסיעה קודמת (אין אינטרנט)", fromCache = true)
            else -> Result(Kind.UNKNOWN, "אין חיבור לשרת המפות")
        }
    }

    // ---------------- query ----------------

    private fun f(v: Double) = String.format(Locale.US, "%.6f", v)

    /** Fan-shaped polygon in front of the car, as "lat lon lat lon …" for Overpass. */
    private fun aheadPolygon(lat: Double, lon: Double, bearing: Float): String {
        val pts = ArrayList<String>()
        pts.add("${f(lat)} ${f(lon)}")
        val mPerDegLat = 111_320.0
        val mPerDegLon = 111_320.0 * cos(Math.toRadians(lat))
        var a = -AHEAD_HALF_ANGLE
        while (a <= AHEAD_HALF_ANGLE) {
            val b = Math.toRadians((bearing + a).toDouble())
            val pLat = lat + AHEAD_M * cos(b) / mPerDegLat
            val pLon = lon + AHEAD_M * sin(b) / mPerDegLon
            pts.add("${f(pLat)} ${f(pLon)}")
            a += 20
        }
        return pts.joinToString(" ")
    }

    private fun buildQuery(lat: Double, lon: Double, bearing: Float): String {
        val la = f(lat)
        val lo = f(lon)
        val poly = aheadPolygon(lat, lon, bearing)
        val landuse = "\"landuse\"~\"^(residential|commercial|retail|industrial)$\""
        return """
            [out:json][timeout:12];
            nwr(around:$NEAR_M,$la,$lo)["building"];
            out count;
            nwr(poly:"$poly")["building"];
            out count;
            way(around:$NEAR_M,$la,$lo)["highway"~"^(residential|living_street)$"];
            out count;
            nwr(around:$NEAR_M,$la,$lo)[$landuse];
            out count;
            node(around:$PLACE_M,$la,$lo)["place"~"^(city|town|village|hamlet|suburb|neighbourhood|quarter)$"];
            out count;
            is_in($la,$lo)->.a;
            area.a[$landuse];
            out count;
        """.trimIndent()
    }

    private fun runQuery(endpoint: String, query: String): Result? {
        val conn = URL(endpoint).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 6000
            conn.readTimeout = 14000
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
            conn.setRequestProperty("User-Agent", "TefilatHaderech-Android/1.1")
            val body = "data=" + URLEncoder.encode(query, "UTF-8")
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }

            if (conn.responseCode != 200) return null
            val text = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val elements = JSONObject(text).optJSONArray("elements") ?: return null

            val counts = ArrayList<Int>()
            for (i in 0 until elements.length()) {
                val el = elements.getJSONObject(i)
                if (el.optString("type") == "count") {
                    val tags = el.optJSONObject("tags") ?: continue
                    counts.add(tags.optString("total", "0").toIntOrNull() ?: 0)
                }
            }
            // A partial answer (e.g. the server timed out half way) is not trusted.
            if (counts.size < REASONS.size) return null

            val firstHit = counts.indexOfFirst { it > 0 }
            return if (firstHit >= 0) Result(Kind.BUILT_UP, REASONS[firstHit])
            else Result(Kind.OPEN, "אין בתים סביבך ולפניך")
        } finally {
            conn.disconnect()
        }
    }

    // ---------------- offline cache ----------------

    private fun cacheKey(lat: Double, lon: Double, bearing: Float): String {
        val bucket = (((bearing % 360f) + 360f) % 360f / 45f).toInt()
        return String.format(Locale.US, "%.3f,%.3f,%d", lat, lon, bucket)
    }

    @Synchronized
    private fun loadCache(): JSONObject {
        cache?.let { return it }
        val c = try {
            if (cacheFile.exists()) JSONObject(cacheFile.readText()) else JSONObject()
        } catch (_: Exception) {
            JSONObject()
        }
        cache = c
        return c
    }

    @Synchronized
    private fun getCache(key: String): Kind? {
        val v = loadCache().optJSONObject(key) ?: return null
        return when (v.optString("k")) {
            "O" -> Kind.OPEN
            "B" -> Kind.BUILT_UP
            else -> null
        }
    }

    @Synchronized
    private fun putCache(key: String, kind: Kind) {
        if (kind == Kind.UNKNOWN) return
        val c = loadCache()
        c.put(key, JSONObject().put("k", if (kind == Kind.OPEN) "O" else "B").put("t", System.currentTimeMillis()))
        if (c.length() > CACHE_MAX) {
            // Drop the oldest quarter.
            val entries = ArrayList<Pair<String, Long>>()
            val it = c.keys()
            while (it.hasNext()) {
                val k = it.next()
                entries.add(k to (c.optJSONObject(k)?.optLong("t") ?: 0L))
            }
            entries.sortBy { it.second }
            for (i in 0 until entries.size / 4) c.remove(entries[i].first)
        }
        try { cacheFile.writeText(c.toString()) } catch (_: Exception) {}
    }
}
