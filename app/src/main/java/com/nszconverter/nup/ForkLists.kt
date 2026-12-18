package com.nszconverter.nup

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Game lists of native forks (cherry-native built in; any other added in Settings › Game lists): read with [ListParser], however
 * the fork writes its list, and kept like Peanuts' and Banana's (fetched at most daily). A fork that's on adds to what counts as
 * playable: a game it lists (not as experimental or broken) at that version is playable as a .nup, and its badge names the fork.
 */
class ForkList(val key: String, val label: String, val url: String, val builtIn: Boolean) {
    data class Status(val updating: Boolean = false, val games: Int = 0, val checked: Long = 0, val failed: String? = null)

    private val _status = MutableStateFlow(Status())
    val status: StateFlow<Status> = _status
    @Volatile private var games: Map<String, GameList.Game>? = null

    private fun cache(ctx: Context) = File(ctx.filesDir, "fork_$key.tsv")
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("forklist_$key", Context.MODE_PRIVATE)

    fun enabled(ctx: Context) = prefs(ctx).getBoolean("enabled", true)
    fun setEnabled(ctx: Context, on: Boolean) { prefs(ctx).edit().putBoolean("enabled", on).apply() }

    fun load(ctx: Context): Map<String, GameList.Game> {
        games?.let { return it }
        val m = cache(ctx).takeIf { it.isFile }?.readLines().orEmpty().filter { it.isNotBlank() && !it.startsWith("#") }.map { it.split('\t') }
            .filter { it.size >= 3 }.associate { c -> c[0].lowercase() to GameList.Game(c[1], c[2], c.getOrElse(3) { "" }) }.withProgramAliases()
        games = m
        _status.value = _status.value.copy(games = m.size, checked = prefs(ctx).getLong("checked", 0))
        return m
    }

    /** At most daily unless [force]; keeps the old list when the fetch fails or finds nothing. Network: off the main thread. */
    fun refresh(ctx: Context, force: Boolean = false) {
        load(ctx)
        if (!force && System.currentTimeMillis() - prefs(ctx).getLong("checked", 0) < 24L * 3600 * 1000) return
        if (_status.value.updating) return
        _status.value = _status.value.copy(updating = true, failed = null)
        val r = runCatching { ForkLists.fetch(url) }.mapCatching { ListParser.parse(it).also { rows -> if (rows.isEmpty()) error("no game list found there") } }
        r.onSuccess { rows ->
            cache(ctx).writeText("# $label's game list, fetched from $url\n" + rows.joinToString("\n") { listOf(it.id, it.name, it.versions, it.status).joinToString("\t") } + "\n")
            games = null
            prefs(ctx).edit().putLong("checked", System.currentTimeMillis()).apply()
            load(ctx)
        }
        _status.value = _status.value.copy(updating = false, failed = r.exceptionOrNull()?.let { it.message ?: it.javaClass.simpleName })
    }

    /** Listed as playable here: not marked experimental or broken. */
    fun plays(ctx: Context, id: String): GameList.Game? = load(ctx)[id]?.takeIf { it.status != "Experimental" && it.status != "Broken" }
}

object ForkLists {
    private val builtIns = listOf(
        ForkList("cherry", "cherry-native", "https://raw.githubusercontent.com/skoghostz/cherry-native/HEAD/README.md", builtIn = true),
    )
    @Volatile private var custom: List<ForkList>? = null
    val changed = MutableStateFlow(0)

    private fun sp(ctx: Context) = ctx.getSharedPreferences("forklists", Context.MODE_PRIVATE)

    fun all(ctx: Context): List<ForkList> {
        val c = custom ?: runCatching { JSONArray(sp(ctx).getString("custom", "[]")) }.getOrDefault(JSONArray()).let { a ->
            (0 until a.length()).map { a.getJSONObject(it) }.map { ForkList(it.getString("key"), it.getString("label"), it.getString("url"), false) }
        }.also { custom = it }
        return builtIns + c
    }

    fun enabled(ctx: Context) = all(ctx).filter { it.enabled(ctx) }

    fun add(ctx: Context, label: String, url: String): ForkList {
        val key = "c" + Integer.toHexString((label + url).hashCode())
        val list = all(ctx).filter { !it.builtIn && it.key != key } + ForkList(key, label.trim().take(40), url.trim(), false)
        val a = JSONArray(); list.forEach { a.put(JSONObject().put("key", it.key).put("label", it.label).put("url", it.url)) }
        sp(ctx).edit().putString("custom", a.toString()).apply()
        custom = null; changed.value++
        return all(ctx).first { it.key == key }
    }

    fun remove(ctx: Context, key: String) {
        val list = all(ctx).filter { !it.builtIn && it.key != key }
        val a = JSONArray(); list.forEach { a.put(JSONObject().put("key", it.key).put("label", it.label).put("url", it.url)) }
        sp(ctx).edit().putString("custom", a.toString()).apply()
        File(ctx.filesDir, "fork_$key.tsv").delete()
        custom = null; changed.value++
    }

    fun refreshAll(ctx: Context, force: Boolean = false) = all(ctx).forEach { it.refresh(ctx, force) }

    /** A link as written (GitHub page links become their raw file); then the text. Network: off the main thread. */
    fun fetch(link: String): String {
        var u = link.trim()
        Regex("""^https?://github\.com/([^/]+)/([^/]+)/blob/(.+)$""").matchEntire(u)?.let { u = "https://raw.githubusercontent.com/${it.groupValues[1]}/${it.groupValues[2]}/${it.groupValues[3]}" }
        Regex("""^https?://github\.com/([^/]+)/([^/#?]+)/?$""").matchEntire(u)?.let { u = "https://raw.githubusercontent.com/${it.groupValues[1]}/${it.groupValues[2]}/HEAD/README.md" }
        val c = URL(u).openConnection() as HttpURLConnection
        c.connectTimeout = 8000; c.readTimeout = 10000
        if (c.responseCode !in 200..299) error("HTTP ${c.responseCode}")
        return c.inputStream.bufferedReader().use { it.readText() }
    }

    /** What [link] holds, for Settings' Check: the rows found. */
    fun check(link: String): List<ListParser.Row> = ListParser.parse(fetch(link))
}
