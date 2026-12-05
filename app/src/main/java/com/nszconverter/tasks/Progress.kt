package com.nszconverter.tasks

import com.chaquo.python.Python
import com.nszconverter.nup.NupNative
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * Real progress for the queue card: the running job's work reports how far it is (bytes or a fraction) while it runs,
 * and the card turns that into a bar, a percentage and the time left (TaskCards.rememberTimeLeft) — never just an
 * indeterminate bar while something measurable is going on.
 */
object Progress {
    private fun human(b: Long) = if (b >= 1L shl 30) "%.1f GB".format(b / (1L shl 30).toDouble()) else "%.0f MB".format(b / (1L shl 20).toDouble())

    /** Runs [block] while [read] is polled into the running job's progress every half second. */
    suspend fun <T> polling(read: () -> Pair<Float, String>?, block: suspend () -> T): T = coroutineScope {
        val p = launch {
            while (isActive) {
                runCatching { read() }.getOrNull()?.let { (f, label) -> TaskQueue.progress(f, label) }
                delay(500)
            }
        }
        try { block() } finally { p.cancel() }
    }

    /** The native importer / writer / checks: "step\tdone\ttotal" in bytes. */
    fun native(): Pair<Float, String>? {
        val p = NupNative.progress().split('\t')
        if (p.size != 3 || p[0].isEmpty()) return null
        val done = p[1].toLongOrNull() ?: 0; val total = p[2].toLongOrNull() ?: 0
        val step = p[0]
        val what = when {
            step.startsWith("unpack/") -> "Unpacking a solid NSZ"
            step.startsWith("check/") -> "Checking compressed data"
            step.startsWith("basemap/") -> "Reading the base"
            step.endsWith("/romfs") -> "Writing game data"
            step.endsWith("/exefs") -> "Writing code"
            step == "toc" -> "Finishing"
            step == "probe" -> "Reading files"
            else -> step
        }
        return (if (total > 0) done.toFloat() / total else 0f) to (if (total > 0) "$what · ${human(done)} of ${human(total)}" else what)
    }

    /** A Python module with get_progress() → {"phase", "fraction", "detail"?}; [labels] turns a phase into words. */
    fun python(module: String, labels: (String) -> String = { it }): Pair<Float, String>? {
        val o = JSONObject(Python.getInstance().getModule(module).callAttr("get_progress").toString().let { s ->
            // converter.get_progress returns a dict, not JSON
            if (s.trimStart().startsWith("{\"")) s else s.replace('\'', '"')
        })
        val ph = o.optString("phase")
        if (ph.isEmpty() || ph == "idle") return null
        val detail = o.optString("detail").substringAfterLast('/').take(60)
        return o.optDouble("fraction", 0.0).toFloat() to (labels(ph) + if (detail.isNotEmpty()) " · $detail" else "")
    }
}
