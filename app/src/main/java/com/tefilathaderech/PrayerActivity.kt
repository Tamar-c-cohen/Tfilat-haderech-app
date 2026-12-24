package com.tefilathaderech

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Shows the text of Tefilat HaDerech in large, readable letters. */
class PrayerActivity : Activity() {

    companion object {
        const val PRAYER = "יהי רצון מלפניך ה' אלוהינו ואלוהי אבותינו, " +
            "שתוליכנו לשלום ותצעידנו לשלום ותדריכנו לשלום, ותסמכנו לשלום, " +
            "ותגיענו למחוז חפצנו לחיים ולשמחה ולשלום " +
            "(אם חוזר באותו היום אומר: ותחזירנו לשלום), " +
            "ותצילנו מכף כל אויב ואורב ולסטים וחיות רעות בדרך, " +
            "ומכל מיני פורענויות המתרגשות לבוא לעולם, " +
            "ותשלח ברכה בכל מעשה ידינו, " +
            "ותתננו לחן ולחסד ולרחמים בעיניך ובעיני כל רואינו, " +
            "ותגמלנו חסדים טובים, " +
            "ותשמע קול תחנונינו, כי אתה שומע תפילת כל פה.\n\n" +
            "ברוך אתה ה', שומע תפילה."
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dp = resources.displayMetrics.density

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding((22 * dp).toInt(), (36 * dp).toInt(), (22 * dp).toInt(), (28 * dp).toInt())
            setBackgroundColor(Color.parseColor("#FBF8F1"))
        }

        col.addView(TextView(this).apply {
            text = "תפילת הדרך"
            textSize = 30f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.parseColor("#1F3A6E"))
            gravity = Gravity.CENTER
        })

        col.addView(TextView(this).apply {
            text = PRAYER
            textSize = 23f
            setLineSpacing(0f, 1.45f)
            setTextColor(Color.parseColor("#222222"))
            textDirection = View.TEXT_DIRECTION_RTL
            gravity = Gravity.START
            setPadding(0, (22 * dp).toInt(), 0, (22 * dp).toInt())
        })

        col.addView(TextView(this).apply {
            text = "יש הבדלים קלים בין הנוסחאות – מי שרגיל בנוסח אחר יאמר כמנהגו."
            textSize = 16f
            setTextColor(Color.parseColor("#666666"))
        })

        col.addView(Button(this).apply {
            text = "סגור"
            setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = (24 * dp).toInt() })

        setContentView(ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#FBF8F1"))
            addView(col)
        })
    }
}
