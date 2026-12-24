package com.tefilathaderech

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/**
 * Watches Waze's notifications to know when Waze is running.
 *
 * - Waze counts as running if it shows any notification that is ongoing, belongs to a
 *   foreground service, or is a navigation notification.
 * - Waze counts as closed only after its notification has been gone for [CLOSE_DEBOUNCE_MS],
 *   so a notification that briefly disappears (e.g. on a route change) does not
 *   start a new trip and cause a second alert in the same drive.
 * - Every Waze notification seen is recorded, so the app can show whether detection works.
 */
class WazeListener : NotificationListenerService() {

    companion object {
        const val WAZE = "com.waze"
        private const val CLOSE_DEBOUNCE_MS = 120_000L
    }

    private val main = Handler(Looper.getMainLooper())
    private var wazeActive = false

    private val closeCheck = Runnable {
        if (!wazeShowing()) {
            wazeActive = false
            Prefs.clearSessionAlerted(this)
            getSystemService(NotificationManager::class.java).cancel(TripService.NOTIF_TAP_TO_START)
            TripService.wazeClosed(this)
        }
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        wazeActive = wazeShowing()
        // If Android re-connected us in the middle of a drive, pick the drive up again.
        if (wazeActive) onWazeOpened() else Prefs.clearSessionAlerted(this)
    }

    override fun onListenerDisconnected() {
        main.removeCallbacks(closeCheck)
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null || sbn.packageName != WAZE) return
        val active = isRunningNotification(sbn)
        Prefs.setWazeSeen(this, describe(sbn, active))
        if (!active) return
        main.removeCallbacks(closeCheck)
        if (wazeActive) return
        wazeActive = true
        onWazeOpened()
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        if (sbn == null || sbn.packageName != WAZE) return
        if (!wazeShowing()) {
            main.removeCallbacks(closeCheck)
            main.postDelayed(closeCheck, CLOSE_DEBOUNCE_MS)
        }
    }

    private fun isRunningNotification(sbn: StatusBarNotification): Boolean {
        val n = sbn.notification ?: return sbn.isOngoing
        return sbn.isOngoing ||
            (n.flags and Notification.FLAG_FOREGROUND_SERVICE) != 0 ||
            n.category == Notification.CATEGORY_NAVIGATION
    }

    private fun describe(sbn: StatusBarNotification, active: Boolean): String {
        val title = sbn.notification?.extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: ""
        val kind = if (active) "התראה קבועה – זוהה כנסיעה" else "התראה רגילה – לא נחשבת"
        return if (title.isBlank()) kind else "$kind: $title"
    }

    private fun wazeShowing(): Boolean = try {
        activeNotifications?.any { it.packageName == WAZE && isRunningNotification(it) } == true
    } catch (_: Exception) {
        false
    }

    private fun onWazeOpened() {
        if (!Prefs.autoWaze(this)) return
        if (TripService.running) return
        if (Prefs.sessionAlerted(this)) return
        if (Prefs.oncePerDay(this) && Prefs.alertedToday(this)) return

        val error = TripService.start(this, fromWaze = true, inBackground = true) ?: return

        // Could not start on our own. Offer a notification: tapping it is a user action,
        // which Android allows to start location tracking even without "allow all the time".
        TripService.createChannels(this)
        val pi = PendingIntent.getForegroundService(
            this, 5,
            Intent(this, TripService::class.java)
                .setAction(TripService.ACTION_START)
                .putExtra(TripService.EXTRA_FROM_WAZE, true),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val text = "זוהתה נסיעה בוויז – הקש כדי להתחיל מעקב"
        val n = Notification.Builder(this, TripService.CH_ALERT)
            .setSmallIcon(R.drawable.ic_stat_road)
            .setContentTitle("תפילת הדרך")
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText("$text\n($error)"))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        try {
            getSystemService(NotificationManager::class.java).notify(TripService.NOTIF_TAP_TO_START, n)
        } catch (_: SecurityException) {}
        Prefs.setProblem(this, "המעקב האוטומטי לא התחיל: $error")
    }
}
