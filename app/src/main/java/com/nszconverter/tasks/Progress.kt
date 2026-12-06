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
        // the writer's threads also report steps with no size (checks, file lists): those would blank the bytes and reset the bar
        // between two updates of the real step, so the card keeps the last measured line instead
        if (total <= 0) return null
        return done.toFloat() / total to "$what · ${human(done)} of ${human(total)}"
    }

    /** The .nup tools (nup_tools.get_progress): "step · detail". The same words for every reader of it, so the card never alternates. */
    fun nupTools(): Pair<Float, String>? {
        val o = JSONObject(Python.getInstance().getModule("nup_tools").callAttr("get_progress").toString())
        val ph = when (o.optString("phase")) {
            "scan" -> "Reading the folder"; "pack" -> "Packing"; "compress" -> "Compressing"; "finish" -> "Finishing"; "verify" -> "Checking"
            "shift" -> "Making room"; "append" -> "Adding packages"; "blocks" -> "Indexing the .nup"; "convert" -> "Building the .nsz"; "extract" -> "Extracting"; else -> ""
        }
        if (ph.isEmpty()) return null
        val d = o.optString("detail").substringAfterLast('/').take(60)
        return o.optDouble("fraction", 0.0).toFloat() to (ph + if (d.isNotEmpty()) " · $d" else "")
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
