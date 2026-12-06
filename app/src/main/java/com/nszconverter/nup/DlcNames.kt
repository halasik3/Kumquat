package com.nszconverter.nup

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * DLC have no name inside them (no control data, unlike games and updates), so their proper titles come from an open title
 * database, Nlib (api.nlib.cc), one DLC id at a time, and are kept on the phone (dlc-names.tsv) so each is asked for once.
 * Only the DLC's title id is sent. Off in Settings → "Look up DLC names online": DLC are then shown by number.
 */
object DlcNames {
    private val _names = MutableStateFlow<Map<String, String>>(emptyMap())
    /** title id (lowercase) → name. Composables collect this, so names appear as they arrive. */
    val names = _names.asStateFlow()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val asked = java.util.Collections.synchronizedSet(HashSet<String>())
    @Volatile private var loaded = false

    private fun file(ctx: Context) = File(ctx.filesDir, "dlc-names.tsv")
    fun enabled(ctx: Context) = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).getBoolean("dlc_names_online", true)
    fun setEnabled(ctx: Context, on: Boolean) = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putBoolean("dlc_names_online", on).apply()

    private fun load(ctx: Context) {
        if (loaded) return
        loaded = true
        val m = runCatching { file(ctx).readLines().mapNotNull { l -> l.split('\t').takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap() }.getOrDefault(emptyMap())
        _names.update { it + m }
    }

    /** Looks up the names of these DLC that aren't known yet, in the background. */
    fun request(ctx: Context, titleIds: Collection<String>) {
        val app = ctx.applicationContext
        scope.launch {
            load(app)
            if (!enabled(app)) return@launch
            val todo = titleIds.map { it.lowercase() }.distinct().filter { it !in _names.value && asked.add(it) }
            for (tid in todo) {
                val name = runCatching { fetch(tid) }.getOrNull()?.takeIf { it.isNotBlank() } ?: continue
                _names.update { it + (tid to name) }
                runCatching { file(app).appendText("$tid\t${name.replace('\t', ' ').replace('\n', ' ')}\n") }
            }
        }
    }

    private fun fetch(tid: String): String? {
        val c = URL("https://api.nlib.cc/nx/${tid.uppercase()}").openConnection() as HttpURLConnection
        c.connectTimeout = 8000; c.readTimeout = 8000
        c.setRequestProperty("User-Agent", "Kumquat (Android)")
        return try {
            if (c.responseCode != 200) null else JSONObject(c.inputStream.bufferedReader().use { it.readText() }).optString("name").trim()
        } finally { c.disconnect() }
    }

    /**
     * How to show a DLC: its name, shortened when it starts with the game's name ("Three Houses – Expansion Pass" → "Expansion Pass"),
     * or "DLC 3" (its number) until the name is known.
     */
    fun label(names: Map<String, String>, titleId: String, game: String = ""): String {
        val n = names[titleId.lowercase()] ?: return "DLC ${(titleId.takeLast(3).toIntOrNull(16) ?: 0)}"
        val g = game.trim()
        if (g.length > 3 && n.startsWith(g, ignoreCase = true)) {
            val rest = n.substring(g.length).trimStart(' ', '-', '–', '—', ':', '|').trim()
            if (rest.length >= 3) return rest
        }
        return n
    }
}
