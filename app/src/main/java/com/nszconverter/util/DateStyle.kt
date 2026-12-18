package com.nszconverter.util

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * How dates and times are shown everywhere in the app (Settings › Appearance). "system" follows the phone's
 * region and its 24-hour switch, not Kumquat's language. Logs keep year-month-day so they sort.
 * The values are Compose state: screens showing dates redraw when the setting changes.
 */
object DateStyle {
    const val SYSTEM = "system"
    /** Day-month-year, month-day-year and year-month-day, with the separators used around the world. */
    val dates = listOf(SYSTEM, "dd.MM.yyyy", "dd/MM/yyyy", "dd-MM-yyyy", "MM/dd/yyyy", "yyyy-MM-dd", "yyyy/MM/dd", "yyyy.MM.dd")
    val times = listOf(SYSTEM, "24", "12")

    var date by mutableStateOf(SYSTEM); private set
    var time by mutableStateOf(SYSTEM); private set
    private var ctx: Context? = null

    fun load(c: Context) {
        ctx = c.applicationContext
        val p = c.getSharedPreferences("display", Context.MODE_PRIVATE)
        date = p.getString("date", SYSTEM)?.takeIf { it in dates } ?: SYSTEM
        time = p.getString("time", SYSTEM)?.takeIf { it in times } ?: SYSTEM
    }

    fun setDate(c: Context, v: String) { date = v; c.getSharedPreferences("display", Context.MODE_PRIVATE).edit().putString("date", v).apply() }
    fun setTime(c: Context, v: String) { time = v; c.getSharedPreferences("display", Context.MODE_PRIVATE).edit().putString("time", v).apply() }

    /** The phone's region (not the app language picked in Kumquat). */
    private fun region(): Locale = runCatching { android.content.res.Resources.getSystem().configuration.locales[0] }.getOrNull() ?: Locale.getDefault()

    fun datePattern(v: String = date): String =
        if (v != SYSTEM) v
        else runCatching { android.text.format.DateFormat.getBestDateTimePattern(region(), "yyyyMMdd") }.getOrNull() ?: "yyyy-MM-dd"

    fun timePattern(v: String = time): String = when (v) {
        "24" -> "HH:mm"
        "12" -> "h:mm a"
        else -> if (ctx?.let { android.text.format.DateFormat.is24HourFormat(it) } != false) "HH:mm" else "h:mm a"
    }

    fun date(ms: Long, v: String = date): String = SimpleDateFormat(datePattern(v), region()).format(Date(ms))
    fun time(ms: Long, v: String = time): String = SimpleDateFormat(timePattern(v), region()).format(Date(ms))
    fun dateTime(ms: Long): String = date(ms) + " " + time(ms)

    /** A date that can't be misread as either order (day 31), for the setting's labels. */
    val sample: Long = java.util.Calendar.getInstance().apply { set(2026, 11, 31, 13, 45, 0) }.timeInMillis
}
