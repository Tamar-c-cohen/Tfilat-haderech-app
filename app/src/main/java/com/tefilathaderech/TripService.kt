package com.tefilathaderech

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Foreground service that follows the GPS during a drive and alerts once
 * the car has clearly left the built-up area.
 */
class TripService : Service(), LocationListener {

    companion object {
        const val ACTION_START = "com.tefilathaderech.START"
        const val ACTION_STOP = "com.tefilathaderech.STOP"
        const val ACTION_WAZE_CLOSED = "com.tefilathaderech.WAZE_CLOSED"
        const val EXTRA_FROM_WAZE = "from_waze"

        const val CH_TRACK = "tracking"
        const val CH_ALERT = "alert"
        const val CH_PROBLEM = "problem"
        const val NOTIF_TRACK = 1
        const val NOTIF_ALERT = 2
        const val NOTIF_TAP_TO_START = 3
        const val NOTIF_PROBLEM = 4

        /** Distance the car must move between two map checks. */
        private const val CHECK_STEP_M = 150f
        /** Never check more often than this (protects the free map server). */
        private const val MIN_CHECK_GAP_MS = 6_000L
        /** Required stretch of open road, confirmed by at least 2 checks, before alerting. */
        const val CONFIRM_DISTANCE_M = 400f
        /** GPS fixes worse than this are ignored. */
        private const val MAX_ACCURACY_M = 40f

        @Volatile var running = false
            private set
        @Volatile var status: String = "לא פעיל"
            private set
        @Volatile var statusAt: Long = 0L
            private set

        /** Why tracking can't start right now, or null if it can. */
        fun missingRequirement(ctx: Context, inBackground: Boolean): String? {
            if (ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED)
                return "חסרה הרשאת מיקום"
            if (inBackground && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                ctx.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) != PackageManager.PERMISSION_GRANTED
            ) return "חסרה הרשאת מיקום \"כל הזמן\""
            return null
        }

        /** Starts tracking. Returns null on success, or a Hebrew reason on failure. */
        fun start(ctx: Context, fromWaze: Boolean, inBackground: Boolean): String? {
            missingRequirement(ctx, inBackground)?.let { return it }
            val i = Intent(ctx, TripService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_FROM_WAZE, fromWaze)
            return try {
                ctx.startForegroundService(i)
                null
            } catch (_: Exception) {
                "אנדרואיד חסם הפעלה ברקע (כנראה חיסכון סוללה פעיל)"
            }
        }

        fun stop(ctx: Context) = send(ctx, ACTION_STOP)
        fun wazeClosed(ctx: Context) = send(ctx, ACTION_WAZE_CLOSED)

        private fun send(ctx: Context, action: String) {
            if (!running) return
            try {
                ctx.startService(Intent(ctx, TripService::class.java).setAction(action))
            } catch (_: Exception) {}
        }

        fun createChannels(ctx: Context) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(CH_TRACK, "מעקב נסיעה", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "מוצג בזמן שהאפליקציה עוקבת אחרי הנסיעה"
                    setShowBadge(false)
                }
            )
            nm.createNotificationChannel(
                NotificationChannel(CH_ALERT, "התראת תפילת הדרך", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "התראה כשמותר להגיד תפילת הדרך"
                    enableVibration(true)
                }
            )
            nm.createNotificationChannel(
                NotificationChannel(CH_PROBLEM, "בעיות במעקב", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "הודעה כשהמעקב לא הצליח להתחיל"
                }
            )
        }

        /** Shows a notification explaining why tracking did not start. */
        fun notifyProblem(ctx: Context, reason: String) {
            Prefs.setProblem(ctx, reason)
            createChannels(ctx)
            val open = PendingIntent.getActivity(
                ctx, 7, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val n = Notification.Builder(ctx, CH_PROBLEM)
                .setSmallIcon(R.drawable.ic_stat_road)
                .setContentTitle("תפילת הדרך – המעקב לא התחיל")
                .setContentText(reason)
                .setStyle(Notification.BigTextStyle().bigText("$reason\nהקש כדי לפתוח את האפליקציה ולתקן."))
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
            try {
                ctx.getSystemService(NotificationManager::class.java).notify(NOTIF_PROBLEM, n)
            } catch (_: SecurityException) {}
        }

        fun timeText(ms: Long): String = SimpleDateFormat("HH:mm", Locale.US).format(Date(ms))
    }

    private val main = Handler(Looper.getMainLooper())
    private lateinit var exec: ExecutorService
    private lateinit var checker: BuiltUpChecker
    private var lm: LocationManager? = null
    private var speaker: Speaker? = null

    private var fromWaze = false
    private var alerted = false
    private var checking = false
    private var lastCheckAt = 0L
    private var anchor: Location? = null        // where the previous check was made
    private var openStart: Location? = null     // first point of the current open-road stretch
    private var openChecks = 0
    private var unknownInRow = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        exec = Executors.newSingleThreadExecutor()
        checker = BuiltUpChecker(this)
        createChannels(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> { finishTrip("נעצר ידנית"); return START_NOT_STICKY }
            ACTION_WAZE_CLOSED -> {
                if (fromWaze) finishTrip("וויז נסגר")
                return if (running) START_STICKY else START_NOT_STICKY
            }
        }

        // intent == null means Android restarted us after killing the process.
        val restarted = intent == null
        if (restarted && !Prefs.tripActive(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        val wantsFromWaze = if (restarted) Prefs.tripFromWaze(this)
        else intent?.getBooleanExtra(EXTRA_FROM_WAZE, false) ?: false

        val fgError = goForeground()
        if (fgError != null) {
            notifyProblem(this, fgError)
            Prefs.setTrip(this, false, false)
            stopSelf()
            return START_NOT_STICKY
        }

        if (running) {
            if (!wantsFromWaze) fromWaze = false // a manual start overrides the Waze link
            return START_STICKY
        }

        fromWaze = wantsFromWaze
        running = true
        alerted = false
        resetTracking()
        Prefs.setProblem(this, null)
        Prefs.setTrip(this, true, fromWaze)
        if (Prefs.speak(this)) speaker = Speaker(this, onDone = { scheduleStop() })
        setStatus(if (restarted) "המעקב חודש אחרי הפסקה – מחכה ל-GPS…" else "מחכה למיקום GPS…")

        if (!startLocation()) {
            notifyProblem(this, "אין גישה ל-GPS. בדוק שהמיקום בטלפון דולק ושיש הרשאת מיקום.")
            finishTrip("אין גישה ל-GPS")
        }
        return START_STICKY
    }

    /**
     * Enters foreground mode. Always calls startForeground (when Android allows it at all)
     * before any stop, so Android 8–11 never crash with
     * "startForegroundService() did not then call startForeground()".
     * Returns null on success, or a reason.
     */
    private fun goForeground(): String? {
        val n = trackingNotification(status)
        val hasLoc = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIF_TRACK, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
            } else {
                startForeground(NOTIF_TRACK, n)
            }
            return if (hasLoc) null else "חסרה הרשאת מיקום"
        } catch (e: Exception) {
            // Android 8–13: satisfy the startForeground contract without a type, then report.
            if (Build.VERSION.SDK_INT < 34) {
                try { startForeground(NOTIF_TRACK, n) } catch (_: Exception) {}
            }
            return if (!hasLoc) "חסרה הרשאת מיקום"
            else "אנדרואיד לא אישר מעקב מיקום ברקע – אשר מיקום \"כל הזמן\" ובטל חיסכון סוללה"
        }
    }

    private fun startLocation(): Boolean {
        val manager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        lm = manager
        return try {
            manager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1500L, 0f, this, Looper.getMainLooper())
            true
        } catch (_: SecurityException) {
            false
        } catch (_: IllegalArgumentException) {
            false
        }
    }

    private fun resetTracking() {
        checking = false
        lastCheckAt = 0L
        anchor = null
        openStart = null
        openChecks = 0
        unknownInRow = 0
    }

    // ---------------- location ----------------

    override fun onLocationChanged(loc: Location) {
        if (alerted || !running) return
        if (loc.hasAccuracy() && loc.accuracy > MAX_ACCURACY_M) {
            if (!checking) setStatus("ממתין לקליטת GPS מדויקת…")
            return
        }

        val prev = anchor
        if (prev == null) {
            anchor = loc
            Prefs.saveLocation(this, loc.latitude, loc.longitude)
            setStatus("ממתין לתחילת הנסיעה…")
            return
        }

        // Checks are driven by distance travelled, not speed, so slow traffic jams still work.
        if (prev.distanceTo(loc) < CHECK_STEP_M) return
        val now = SystemClock.elapsedRealtime()
        if (checking || now - lastCheckAt < MIN_CHECK_GAP_MS) return

        val bearing = prev.bearingTo(loc)   // direction over the last ~150 m
        anchor = loc
        lastCheckAt = now
        checking = true
        Prefs.saveLocation(this, loc.latitude, loc.longitude)
        val checkLoc = Location(loc)
        exec.execute {
            val r = checker.check(checkLoc.latitude, checkLoc.longitude, bearing)
            main.post {
                checking = false
                handleResult(r, checkLoc)
            }
        }
    }

    private fun handleResult(r: BuiltUpChecker.Result, at: Location) {
        if (alerted || !running) return
        when (r.kind) {
            BuiltUpChecker.Kind.BUILT_UP -> {
                unknownInRow = 0
                openStart = null
                openChecks = 0
                setStatus("עדיין בתוך השטח הבנוי: ${r.reason}")
            }
            BuiltUpChecker.Kind.OPEN -> {
                unknownInRow = 0
                val start = openStart ?: at.also { openStart = it }
                openChecks++
                val travelled = start.distanceTo(at)
                if (openChecks >= 2 && travelled >= CONFIRM_DISTANCE_M) {
                    triggerAlert()
                } else {
                    setStatus("נראה שיצאת מהעיר – מוודא (${travelled.toInt()} מתוך ${CONFIRM_DISTANCE_M.toInt()} מ')…")
                }
            }
            BuiltUpChecker.Kind.UNKNOWN -> {
                // Conservative: an unchecked stretch breaks the open-road streak.
                openStart = null
                openChecks = 0
                unknownInRow++
                setStatus(
                    if (unknownInRow >= 3) "אין אינטרנט – אי אפשר לבדוק את המפה כרגע. ממשיך לנסות…"
                    else "אין חיבור לשרת המפות – מנסה שוב…"
                )
            }
        }
    }

    private fun triggerAlert() {
        alerted = true
        Prefs.markAlerted(this)
        Prefs.setTrip(this, false, false)
        try { lm?.removeUpdates(this) } catch (_: Exception) {}
        setStatus("יצאת מהעיר – אפשר להגיד תפילת הדרך")

        val openPrayer = PendingIntent.getActivity(
            this, 1, Intent(this, PrayerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = Notification.Builder(this, CH_ALERT)
            .setSmallIcon(R.drawable.ic_stat_road)
            .setContentTitle("תפילת הדרך")
            .setContentText(Prefs.ALERT_TEXT)
            .setStyle(Notification.BigTextStyle().bigText(Prefs.ALERT_TEXT + "\nלחץ להצגת נוסח התפילה"))
            .setContentIntent(openPrayer)
            .setCategory(Notification.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .build()
        try {
            getSystemService(NotificationManager::class.java).notify(NOTIF_ALERT, n)
        } catch (_: SecurityException) {}

        val s = speaker
        if (s != null) {
            s.speak(Prefs.ALERT_TEXT)
            main.postDelayed({ finishTrip(null) }, 30_000) // safety net
        } else {
            scheduleStop()
        }
    }

    private fun scheduleStop() {
        main.postDelayed({ finishTrip(null) }, 2000)
    }

    /** Ends the trip. [why] is shown as the final status (null keeps the current one). */
    private fun finishTrip(why: String?) {
        if (alerted) {
            status = "הותרע בשעה ${timeText(Prefs.lastAlertAt(this))} – נסיעה טובה"
            statusAt = System.currentTimeMillis()
        } else if (why != null) {
            status = "לא פעיל ($why)"
            statusAt = System.currentTimeMillis()
        }
        running = false
        Prefs.setTrip(this, false, false)
        try { lm?.removeUpdates(this) } catch (_: Exception) {}
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        running = false
        main.removeCallbacksAndMessages(null)
        try { lm?.removeUpdates(this) } catch (_: Exception) {}
        speaker?.shutdown()
        speaker = null
        exec.shutdownNow()
        super.onDestroy()
    }

    // Needed on Android 8–10, where these are not default methods.
    override fun onProviderEnabled(provider: String) {
        if (running && !alerted) setStatus("ה-GPS הודלק – ממשיך במעקב")
    }
    override fun onProviderDisabled(provider: String) {
        if (running && !alerted) setStatus("ה-GPS כבוי – הדלק מיקום")
    }
    @Deprecated("Deprecated in Java")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}

    // ---------------- notifications ----------------

    private fun setStatus(s: String) {
        status = s
        statusAt = System.currentTimeMillis()
        if (!running) return
        try {
            getSystemService(NotificationManager::class.java).notify(NOTIF_TRACK, trackingNotification(s))
        } catch (_: SecurityException) {}
    }

    private fun trackingNotification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stop = PendingIntent.getService(
            this, 2, Intent(this, TripService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return Notification.Builder(this, CH_TRACK)
            .setSmallIcon(R.drawable.ic_stat_road)
            .setContentTitle("תפילת הדרך – עוקב אחרי הנסיעה")
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(null, "עצור", stop).build())
            .build()
    }
}
