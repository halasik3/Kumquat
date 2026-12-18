package com.nszconverter.util

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

fun Long.humanBytes(): String {
    if (this <= 0) return "0 B"
    val units = arrayOf("B", "KB", "MB", "GB", "TB")
    var size = this.toDouble()
    var idx = 0
    while (size >= 1024 && idx < units.lastIndex) {
        size /= 1024
        idx++
    }
    return if (idx == 0) "${this} B" else "%.1f %s".format(size, units[idx])
}

fun Int.humanSeconds(): String {
    if (this < 0) return "—"
    if (this < 60) return "${this}s"
    val m = this / 60
    val s = this % 60
    if (m < 60) return "${m}m ${s}s"
    val h = m / 60
    val mm = m % 60
    return "${h}h ${mm}m"
}

fun Long.formatTimestamp(pattern: String = "yyyy-MM-dd HH:mm"): String =
    SimpleDateFormat(pattern, Locale.getDefault()).format(Date(this))

/** "just now", "5 min ago", "2 h ago", or the time for older ones today; date and time for earlier days (Settings' style). */
fun Long.ago(now: Long = System.currentTimeMillis()): String {
    val d = (now - this) / 1000
    return when {
        d < 60 -> Tr.s(com.nszconverter.R.string.dt_just_now)
        d < 3600 -> Tr.s(com.nszconverter.R.string.dt_min_ago, (d / 60).toInt())
        d < 6 * 3600 -> Tr.s(com.nszconverter.R.string.dt_h_ago, (d / 3600).toInt())
        android.text.format.DateUtils.isToday(this) -> DateStyle.time(this)
        else -> DateStyle.dateTime(this)
    }
}

/** A day heading: "Today", "Yesterday", "3 Dec" (with the year when it isn't this one). */
fun Long.dayLabel(now: Long = System.currentTimeMillis()): String {
    val c = java.util.Calendar.getInstance().apply { timeInMillis = this@dayLabel }
    val n = java.util.Calendar.getInstance().apply { timeInMillis = now }
    val sameYear = c.get(java.util.Calendar.YEAR) == n.get(java.util.Calendar.YEAR)
    val dayDiff = if (sameYear) n.get(java.util.Calendar.DAY_OF_YEAR) - c.get(java.util.Calendar.DAY_OF_YEAR) else 999
    return when (dayDiff) { 0 -> com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_today); 1 -> com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_yesterday); else -> formatTimestamp("EEE") + ", " + DateStyle.date(this@dayLabel) }
}

/** A duration in plain words: "40 s", "3 min", "1 h 12 min". */
fun Long.durationText(): String {
    val s = this / 1000
    return when {
        s < 60 -> "$s s"
        s < 3600 -> "${s / 60} min"
        else -> "${s / 3600} h ${(s % 3600) / 60} min"
    }
}

/** [humanBytes] for callers that have a `human` of their own in scope. */
fun humanBytesOf(b: Long) = b.humanBytes()
