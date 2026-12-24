package com.tefilathaderech

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.tan

/**
 * The "day" for the once-a-day rule starts at alot hashachar (dawn),
 * not at midnight – so a drive at 23:00 and another at 01:00 count as the same day.
 * Dawn is taken as 72 minutes before sunrise at the user's last known location.
 */
object HalachicDay {

    private const val DAWN_MINUTES_BEFORE_SUNRISE = 72

    /** Key like "2026-12-09" for the halachic day that [nowMs] belongs to. */
    fun key(nowMs: Long, lat: Double, lon: Double): String {
        val local = Calendar.getInstance().apply { timeInMillis = nowMs }
        val dawn = dawnMillis(local, lat, lon)
        if (dawn != null && nowMs < dawn) local.add(Calendar.DAY_OF_MONTH, -1)
        return SimpleDateFormat("yyyy-MM-dd", Locale.US).format(local.time)
    }

    /** Dawn (epoch ms) on the local calendar date of [day], or null in polar edge cases. */
    fun dawnMillis(day: Calendar, lat: Double, lon: Double): Long? {
        val year = day.get(Calendar.YEAR)
        val month = day.get(Calendar.MONTH)
        val dom = day.get(Calendar.DAY_OF_MONTH)
        val n = day.get(Calendar.DAY_OF_YEAR)
        val sunriseUtcHours = sunriseUtc(n, lat, lon) ?: return null

        val utc = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            clear()
            set(year, month, dom, 0, 0, 0)
        }
        val sunriseMs = utc.timeInMillis + (sunriseUtcHours * 3_600_000.0).toLong()
        return sunriseMs - DAWN_MINUTES_BEFORE_SUNRISE * 60_000L
    }

    private fun d2r(d: Double) = Math.toRadians(d)
    private fun r2d(r: Double) = Math.toDegrees(r)
    private fun norm(v: Double, max: Double): Double {
        var x = v % max
        if (x < 0) x += max
        return x
    }

    /** Standard sunrise algorithm (Almanac for Computers). Returns UTC hours. */
    private fun sunriseUtc(dayOfYear: Int, lat: Double, lon: Double): Double? {
        val zenith = 90.833
        val lngHour = lon / 15.0
        val t = dayOfYear + ((6.0 - lngHour) / 24.0)
        val m = 0.9856 * t - 3.289
        val l = norm(m + 1.916 * sin(d2r(m)) + 0.020 * sin(d2r(2 * m)) + 282.634, 360.0)
        var ra = norm(r2d(atan(0.91764 * tan(d2r(l)))), 360.0)
        val lQuadrant = floor(l / 90.0) * 90.0
        val raQuadrant = floor(ra / 90.0) * 90.0
        ra = (ra + (lQuadrant - raQuadrant)) / 15.0
        val sinDec = 0.39782 * sin(d2r(l))
        val cosDec = cos(asin(sinDec))
        val cosH = (cos(d2r(zenith)) - sinDec * sin(d2r(lat))) / (cosDec * cos(d2r(lat)))
        if (cosH > 1 || cosH < -1) return null
        val h = (360.0 - r2d(acos(cosH))) / 15.0
        val localT = h + ra - 0.06571 * t - 6.622
        return norm(localT - lngHour, 24.0)
    }
}
