package com.nszconverter.nup

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.launch
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * DLC have no name inside them (no control data, unlike games and updates), so their titles come from a list: the names of
 * all Switch DLC, made weekly from titledb by the repo's "DLC names" job (dlc-names.tsv.gz on the data branch, ~200 KB).
 * Kumquat downloads it once, refreshes it after a week, and looks names up on the phone; no title ids are sent anywhere.
 * Off in Settings → "Download DLC names": DLC are then shown by number.
 */
object DlcNames {
    private const val URL_LIST = "https://raw.githubusercontent.com/halasik3/Kumquat/data/dlc-names.tsv.gz"
    private const val WEEK = 7L * 24 * 3600 * 1000
    private val _names = MutableStateFlow<Map<String, String>>(emptyMap())
    /** title id (lowercase) → name. Composables collect this, so names appear once the list is in. */
    val names = _names.asStateFlow()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = kotlinx.coroutines.sync.Mutex()
    /** Why the last download failed (shown in Settings), or null. */
    val lastError = MutableStateFlow<String?>(null)
    @Volatile private var loaded = false
    @Volatile private var tried = 0L

    private fun file(ctx: Context) = File(ctx.filesDir, "dlc-list.tsv")
    fun enabled(ctx: Context) = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).getBoolean("dlc_names_online", true)
    fun setEnabled(ctx: Context, on: Boolean) {
        ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putBoolean("dlc_names_online", on).apply()
        if (on) request(ctx, emptyList())
    }

    private fun load(f: File) {
        val m = HashMap<String, String>()
        runCatching { f.forEachLine { l -> val t = l.indexOf('\t'); if (t == 16) m[l.substring(0, 16)] = l.substring(17) } }
        if (m.isNotEmpty()) _names.value = m
    }

    /** Makes sure the list is on the phone (downloaded, or refreshed when a week old) and loaded. */
    fun request(ctx: Context, @Suppress("UNUSED_PARAMETER") titleIds: Collection<String>) {
        val app = ctx.applicationContext
        scope.launch {
            lock.withLock {
                val f = file(app)
                if (!loaded) { loaded = true; File(app.filesDir, "dlc-names.tsv").delete(); if (f.isFile) load(f) }   // (the old per-DLC cache)
                if (!enabled(app)) return@withLock
                val old = !f.isFile || System.currentTimeMillis() - f.lastModified() > WEEK
                if (!old || System.currentTimeMillis() - tried < 10 * 60_000) return@withLock   // a failed try: again in 10 minutes
                tried = System.currentTimeMillis()
                runCatching { download(f) }
                    .onSuccess { lastError.value = null; load(f) }
                    .onFailure { e -> lastError.value = e.message ?: e.javaClass.simpleName; android.util.Log.w("DlcNames", "list: ${e.message}") }
            }
        }
    }

    private fun download(f: File) {
        val c = URL(URL_LIST).openConnection() as HttpURLConnection
        c.connectTimeout = 10000; c.readTimeout = 20000
        c.setRequestProperty("User-Agent", "Kumquat/${com.nszconverter.BuildConfig.VERSION_NAME} (Android)")
        try {
            if (c.responseCode != 200) throw java.io.IOException("HTTP ${c.responseCode}")
            val tmp = File(f.parentFile, f.name + ".part")
            java.util.zip.GZIPInputStream(c.inputStream).use { i -> tmp.outputStream().use { i.copyTo(it) } }
            if (tmp.length() < 1000) { tmp.delete(); throw java.io.IOException("the list came back empty") }
            if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
        } finally { c.disconnect() }
    }

    /**
     * How to show a DLC: its name, shortened when it starts with the game's name ("Three Houses – Expansion Pass" → "Expansion Pass"),
     * or "DLC 3" (its number) until the name is known.
     */
    fun label(names: Map<String, String>, titleId: String, game: String = ""): String {
        val n = names[titleId.lowercase()] ?: return com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_dlc_n, (titleId.takeLast(3).toIntOrNull(16) ?: 0))
        val g = game.trim()
        if (g.length > 3 && n.startsWith(g, ignoreCase = true)) {
            val rest = n.substring(g.length).trimStart(' ', '-', '–', '—', ':', '|').trim()
            if (rest.length >= 3) return rest
        }
        return n
    }
}
