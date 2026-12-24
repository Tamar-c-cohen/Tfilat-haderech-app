package com.tefilathaderech

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private val main = Handler(Looper.getMainLooper())
    private lateinit var statusView: TextView
    private lateinit var infoView: TextView
    private val permRows = ArrayList<Pair<TextView, () -> Boolean>>()
    private var testSpeaker: Speaker? = null
    private var dp = 1f

    private val navy = Color.parseColor("#1F3A6E")
    private val gold = Color.parseColor("#F5C451")
    private val light = Color.parseColor("#E6EBF5")

    private val ticker = object : Runnable {
        override fun run() {
            refresh()
            main.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        dp = resources.displayMetrics.density
        TripService.createChannels(this)
        setContentView(buildUi())
    }

    override fun onResume() {
        super.onResume()
        main.post(ticker)
    }

    override fun onPause() {
        super.onPause()
        main.removeCallbacks(ticker)
    }

    override fun onDestroy() {
        testSpeaker?.shutdown()
        super.onDestroy()
    }

    // ---------------- UI ----------------

    private fun px(v: Int) = (v * dp).toInt()

    @SuppressLint("UseSwitchCompatOrMaterialCode")
    private fun buildUi(): View {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(px(18), px(28), px(18), px(28))
        }

        col.addView(TextView(this).apply {
            text = "תפילת הדרך"
            textSize = 30f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(navy)
            gravity = Gravity.CENTER
        })
        col.addView(TextView(this).apply {
            text = "התראה כשיוצאים מהעיר ומותר להגיד תפילת הדרך"
            textSize = 15f
            setTextColor(Color.DKGRAY)
            gravity = Gravity.CENTER
            setPadding(0, px(4), 0, px(16))
        })

        statusView = TextView(this).apply {
            textSize = 17f
            setTextColor(Color.WHITE)
            setPadding(px(16), px(14), px(16), px(14))
            background = GradientDrawable().apply {
                cornerRadius = 14 * dp
                setColor(navy)
            }
        }
        col.addView(statusView, lp())

        infoView = TextView(this).apply {
            textSize = 14f
            setTextColor(Color.DKGRAY)
            setLineSpacing(0f, 1.2f)
            setPadding(px(4), px(8), px(4), 0)
        }
        col.addView(infoView, lp())

        col.addView(bigButton("התחל נסיעה ופתח את וויז", gold, navy) { startTrip(openWaze = true) }, lp(14))
        col.addView(bigButton("התחל מעקב בלי לפתוח וויז", light, navy) { startTrip(openWaze = false) }, lp(8))
        col.addView(bigButton("עצור מעקב", Color.parseColor("#EEEEEE"), Color.DKGRAY) {
            TripService.stop(this)
        }, lp(8))

        col.addView(section("הגדרות"))
        col.addView(switchRow("להתחיל לעקוב אוטומטית כשוויז נפתח", Prefs.autoWaze(this)) { Prefs.setAutoWaze(this, it) })
        col.addView(switchRow("להקריא את ההתראה בקול", Prefs.speak(this)) { Prefs.setSpeak(this, it) })
        col.addView(switchRow("להתריע רק פעם אחת ביום (היום מתחיל בעלות השחר)", Prefs.oncePerDay(this)) {
            Prefs.setOncePerDay(this, it)
        })

        col.addView(section("הרשאות נדרשות (הקש על שורה אדומה כדי לאשר)"))
        addPerm(col, "מיקום מדויק", ::hasFineLocation) { requestFineLocation() }
        addPerm(col, "מיקום ברקע – \"לאפשר כל הזמן\"", ::hasBackgroundLocation) { requestBackgroundLocation() }
        addPerm(col, "הצגת התראות", ::hasNotifications) { requestNotifications() }
        addPerm(col, "גישה להתראות (לזיהוי וויז)", ::hasListenerAccess) { openListenerSettings() }
        addPerm(col, "ביטול חיסכון סוללה לאפליקציה", ::ignoresBattery) { requestBatteryExemption() }

        col.addView(bigButton("הפעלה אוטומטית ברקע (שיאומי, הואוואי, אופו, ויוו…)", light, navy) {
            openAutostartSettings()
        }, lp(8))

        col.addView(section("עוד"))
        col.addView(bigButton("הצג את נוסח תפילת הדרך", light, navy) {
            startActivity(Intent(this, PrayerActivity::class.java))
        }, lp(4))
        col.addView(bigButton("בדיקת השמעה", light, navy) { testSpeech() }, lp(8))

        col.addView(TextView(this).apply {
            textSize = 14f
            setTextColor(Color.DKGRAY)
            setLineSpacing(0f, 1.25f)
            setPadding(0, px(18), 0, 0)
            text = "איך זה עובד: וויז לא משתף את המיקום שלו עם אפליקציות אחרות, ולכן האפליקציה " +
                "מזהה שוויז פועל ומשתמשת ב-GPS של הטלפון במקביל. כל 150 מטר נסיעה היא בודקת במפת " +
                "OpenStreetMap: אם יש בניינים או רחובות מגורים עד ${BuiltUpChecker.NEAR_M} מ' ממך, " +
                "בניינים עד ${BuiltUpChecker.AHEAD_M} מ' לפניך בכיוון הנסיעה, אזור מגורים, או מרכז יישוב " +
                "עד ${BuiltUpChecker.PLACE_M} מ'. רק אחרי ${TripService.CONFIRM_DISTANCE_M.toInt()} מ' רצופים " +
                "בלי אף אחד מאלה תשמע: \"${Prefs.ALERT_TEXT}\".\n" +
                "בלי אינטרנט האפליקציה משתמשת בתוצאות מנסיעות קודמות באותו מסלול.\n\n" +
                "לתשומת לבך: המפה יכולה להיות חסרה, במיוחד ביישובים חדשים. אומרים תפילת הדרך כשהנסיעה " +
                "מחוץ לעיר היא לפחות פרסה (כ-4 ק\"מ), והאפליקציה לא יודעת לאן אתה נוסע. " +
                "בכל שאלה הלכתית יש לשאול רב."
        })

        return ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#FBF8F1"))
            addView(col)
        }
    }

    private fun lp(top: Int = 0) = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
    ).apply { topMargin = px(top) }

    private fun bigButton(label: String, bg: Int, fg: Int, onClick: () -> Unit) = Button(this).apply {
        text = label
        textSize = 17f
        isAllCaps = false
        setTextColor(fg)
        background = GradientDrawable().apply {
            cornerRadius = 12 * dp
            setColor(bg)
        }
        setPadding(px(12), px(14), px(12), px(14))
        setOnClickListener { onClick() }
    }

    private fun section(title: String) = TextView(this).apply {
        text = title
        textSize = 18f
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(navy)
        setPadding(0, px(22), 0, px(6))
    }

    @SuppressLint("UseSwitchCompatOrMaterialCode")
    private fun switchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) = Switch(this).apply {
        text = label
        textSize = 16f
        isChecked = checked
        setPadding(0, px(8), 0, px(8))
        setOnCheckedChangeListener { _, v -> onChange(v) }
    }

    private fun addPerm(col: LinearLayout, label: String, check: () -> Boolean, fix: () -> Unit) {
        val tv = TextView(this).apply {
            textSize = 16f
            setPadding(px(12), px(10), px(12), px(10))
            tag = label
            setOnClickListener { if (!check()) fix() }
        }
        col.addView(tv, lp(4))
        permRows.add(tv to check)
    }

    private fun ago(ms: Long): String {
        val min = ((System.currentTimeMillis() - ms) / 60_000L).toInt()
        return when {
            min < 1 -> "עכשיו"
            min < 60 -> "לפני $min דק'"
            else -> "בשעה ${TripService.timeText(ms)}"
        }
    }

    private fun refresh() {
        val head = if (TripService.running) "● מעקב פעיל" else "○ לא עוקב כרגע"
        val st = TripService.status
        val stAt = TripService.statusAt
        statusView.text = if (stAt > 0) "$head\n$st (${ago(stAt)})" else head

        val lines = ArrayList<String>()
        Prefs.problem(this)?.let { lines.add("⚠ $it") }
        val lastAlert = Prefs.lastAlertAt(this)
        if (lastAlert > 0) lines.add("התראה אחרונה: ${ago(lastAlert)}")
        if (!TripService.running && Prefs.oncePerDay(this) && Prefs.alertedToday(this))
            lines.add("כבר התרענו היום – המעקב האוטומטי יחזור אחרי עלות השחר")
        val wazeAt = Prefs.wazeSeenAt(this)
        lines.add(
            if (wazeAt > 0) "וויז זוהה לאחרונה ${ago(wazeAt)} (${Prefs.wazeSeenText(this)})"
            else "וויז עדיין לא זוהה. אחרי שתאשר גישה להתראות, פתח את וויז ובדוק שכאן מופיע \"זוהה כנסיעה\"."
        )
        infoView.text = lines.joinToString("\n")

        for ((tv, check) in permRows) {
            val ok = check()
            tv.text = (if (ok) "✓  " else "✗  ") + tv.tag
            tv.setTextColor(if (ok) Color.parseColor("#2E7D32") else Color.parseColor("#C62828"))
            tv.background = GradientDrawable().apply {
                cornerRadius = 10 * dp
                setColor(if (ok) Color.parseColor("#EAF5EA") else Color.parseColor("#FDECEC"))
            }
        }
    }

    // ---------------- actions ----------------

    private fun startTrip(openWaze: Boolean) {
        if (!hasFineLocation()) {
            requestFineLocation()
            Toast.makeText(this, "צריך לאשר גישה למיקום", Toast.LENGTH_LONG).show()
            return
        }
        if (!hasNotifications()) requestNotifications()

        // When opened together with Waze, closing Waze also ends the tracking.
        val error = TripService.start(this, fromWaze = openWaze && hasListenerAccess(), inBackground = false)
        if (error != null) {
            Toast.makeText(this, "לא הצלחתי להפעיל מעקב: $error", Toast.LENGTH_LONG).show()
            return
        }
        if (openWaze) {
            val waze = packageManager.getLaunchIntentForPackage(WazeListener.WAZE)
            if (waze != null) {
                main.postDelayed({ startActivity(waze) }, 400)
            } else {
                Toast.makeText(this, "וויז לא מותקן – המעקב פועל בכל זאת", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun testSpeech() {
        testSpeaker?.shutdown()
        Toast.makeText(this, "בודק…", Toast.LENGTH_SHORT).show()
        val s = Speaker(this, onReady = { hebrewOk ->
            if (!hebrewOk) {
                Toast.makeText(
                    this,
                    "לא נמצא קול בעברית. התקן את \"Speech Services by Google\" מחנות Play והורד בו את השפה עברית.",
                    Toast.LENGTH_LONG
                ).show()
            }
        })
        testSpeaker = s
        s.speak(Prefs.ALERT_TEXT)
    }

    // ---------------- permissions ----------------

    private fun granted(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    private fun hasFineLocation() = granted(Manifest.permission.ACCESS_FINE_LOCATION)

    private fun hasBackgroundLocation() =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION)

    private fun hasNotifications() =
        Build.VERSION.SDK_INT < 33 || granted(Manifest.permission.POST_NOTIFICATIONS)

    private fun hasListenerAccess(): Boolean {
        val enabled = Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: return false
        return enabled.contains(packageName)
    }

    private fun ignoresBattery(): Boolean =
        (getSystemService(POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(packageName)

    private fun requestFineLocation() {
        requestPermissions(
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), 1
        )
    }

    private fun requestBackgroundLocation() {
        if (!hasFineLocation()) {
            Toast.makeText(this, "קודם אשר מיקום מדויק", Toast.LENGTH_SHORT).show()
            requestFineLocation()
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            Toast.makeText(this, "בחר \"לאפשר כל הזמן\"", Toast.LENGTH_LONG).show()
            requestPermissions(arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION), 2)
        }
    }

    private fun requestNotifications() {
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 3)
        }
    }

    private fun openListenerSettings() {
        if (Build.VERSION.SDK_INT >= 33) {
            Toast.makeText(
                this,
                "אם האפשרות אפורה: הגדרות ← אפליקציות ← תפילת הדרך ← ⋮ ← \"לאפשר הגדרות מוגבלות\"",
                Toast.LENGTH_LONG
            ).show()
        }
        try {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        } catch (_: Exception) {
            openAppDetails()
        }
    }

    @SuppressLint("BatteryLife")
    private fun requestBatteryExemption() {
        try {
            startActivity(
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
            )
        } catch (_: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (_: Exception) {
                openAppDetails()
            }
        }
    }

    /** Phone makers that kill background apps have their own "autostart" screens. */
    private fun openAutostartSettings() {
        val candidates = listOf(
            ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
            ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
            ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.optimize.process.ProtectActivity"),
            ComponentName("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
            ComponentName("com.oppo.safe", "com.oppo.safe.permission.startup.StartupAppListActivity"),
            ComponentName("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"),
            ComponentName("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity"),
            ComponentName("com.oneplus.security", "com.oneplus.security.chainlaunch.view.ChainLaunchAppListActivity"),
            ComponentName("com.samsung.android.lool", "com.samsung.android.sm.ui.battery.BatteryActivity")
        )
        for (c in candidates) {
            try {
                startActivity(Intent().setComponent(c).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                Toast.makeText(this, "סמן את \"תפילת הדרך\" כמורשית לפעול ברקע", Toast.LENGTH_LONG).show()
                return
            } catch (_: Exception) {
                // not this manufacturer
            }
        }
        Toast.makeText(this, "בחר סוללה ← ללא הגבלה / לאפשר פעילות ברקע", Toast.LENGTH_LONG).show()
        openAppDetails()
    }

    private fun openAppDetails() {
        try {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        } catch (_: Exception) {}
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 2 && !hasBackgroundLocation()) {
            // Some phones won't show the dialog – open the app's settings instead.
            openAppDetails()
        }
        if (hasFineLocation() && hasBackgroundLocation()) Prefs.setProblem(this, null)
        refresh()
    }
}
