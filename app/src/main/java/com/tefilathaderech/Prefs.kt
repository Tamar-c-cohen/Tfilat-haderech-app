package com.tefilathaderech

import android.content.Context
import android.content.SharedPreferences

/** Small wrapper around the app settings and state that must survive a restart. */
object Prefs {
    const val ALERT_TEXT = "כעת ניתן להגיד תפילת הדרך, נסיעה טובה"

    // Jerusalem – used for the dawn calculation until the phone has a location.
    private const val DEFAULT_LAT = 31.778
    private const val DEFAULT_LON = 35.235

    private fun sp(ctx: Context): SharedPreferences =
        ctx.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    // ---------- settings ----------

    fun autoWaze(ctx: Context) = sp(ctx).getBoolean("auto_waze", true)
    fun setAutoWaze(ctx: Context, v: Boolean) = sp(ctx).edit().putBoolean("auto_waze", v).apply()

    fun speak(ctx: Context) = sp(ctx).getBoolean("speak", true)
    fun setSpeak(ctx: Context, v: Boolean) = sp(ctx).edit().putBoolean("speak", v).apply()

    fun oncePerDay(ctx: Context) = sp(ctx).getBoolean("once_per_day", true)
    fun setOncePerDay(ctx: Context, v: Boolean) = sp(ctx).edit().putBoolean("once_per_day", v).apply()

    // ---------- location (for the dawn calculation) ----------

    fun saveLocation(ctx: Context, lat: Double, lon: Double) =
        sp(ctx).edit().putFloat("lat", lat.toFloat()).putFloat("lon", lon.toFloat()).apply()

    private fun lat(ctx: Context) = sp(ctx).getFloat("lat", DEFAULT_LAT.toFloat()).toDouble()
    private fun lon(ctx: Context) = sp(ctx).getFloat("lon", DEFAULT_LON.toFloat()).toDouble()

    private fun dayKey(ctx: Context, ms: Long) = HalachicDay.key(ms, lat(ctx), lon(ctx))

    // ---------- alerts ----------

    fun markAlerted(ctx: Context) {
        val now = System.currentTimeMillis()
        sp(ctx).edit()
            .putLong("last_alert_at", now)
            .putString("last_alert_day", dayKey(ctx, now))
            .putBoolean("session_alerted", true)
            .apply()
    }

    fun lastAlertAt(ctx: Context) = sp(ctx).getLong("last_alert_at", 0L)

    fun alertedToday(ctx: Context) =
        sp(ctx).getString("last_alert_day", null) == dayKey(ctx, System.currentTimeMillis())

    /** True once we alerted during the current Waze session (until Waze is really closed). */
    // Expires after 5 hours as a safety net, in case Waze's close was never seen.
    fun sessionAlerted(ctx: Context) = sp(ctx).getBoolean("session_alerted", false) &&
        System.currentTimeMillis() - lastAlertAt(ctx) < 5 * 3_600_000L
    fun clearSessionAlerted(ctx: Context) = sp(ctx).edit().putBoolean("session_alerted", false).apply()

    // ---------- trip state (to resume if Android restarts the service) ----------

    fun setTrip(ctx: Context, active: Boolean, fromWaze: Boolean) =
        sp(ctx).edit().putBoolean("trip_active", active).putBoolean("trip_from_waze", fromWaze).apply()

    fun tripActive(ctx: Context) = sp(ctx).getBoolean("trip_active", false)
    fun tripFromWaze(ctx: Context) = sp(ctx).getBoolean("trip_from_waze", false)

    // ---------- Waze diagnostics ----------

    fun setWazeSeen(ctx: Context, text: String) =
        sp(ctx).edit().putLong("waze_seen_at", System.currentTimeMillis()).putString("waze_seen_text", text).apply()

    fun wazeSeenAt(ctx: Context) = sp(ctx).getLong("waze_seen_at", 0L)
    fun wazeSeenText(ctx: Context) = sp(ctx).getString("waze_seen_text", "") ?: ""

    // ---------- last service problem, shown in the app ----------

    fun setProblem(ctx: Context, text: String?) = sp(ctx).edit().putString("problem", text).apply()
    fun problem(ctx: Context): String? = sp(ctx).getString("problem", null)
}
