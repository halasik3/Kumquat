package com.nszconverter.nup

import android.content.Context
import org.json.JSONObject
import java.io.File

/**
 * SteamGridDB (steamgriddb.com): community artwork, searched by game name. Optional: only used with the user's own
 * API key, and only for games with no artwork of their own that nlib doesn't have (Switch 2 games, mostly).
 * Square artwork first (grids 512×512 / 1024×1024), else icons.
 */
object SteamGrid {
    private const val BASE = "https://www.steamgriddb.com/api/v2"
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)

    fun key(ctx: Context): String = prefs(ctx).getString("sgdb_key", "").orEmpty().trim()
    fun setKey(ctx: Context, k: String) = prefs(ctx).edit().putString("sgdb_key", k.trim()).apply()
    fun enabled(ctx: Context) = key(ctx).isNotEmpty()

    data class Game(val id: Long, val name: String)
    data class Image(val url: String, val thumb: String)

    /** Names Kumquat knows for games (from the Library), so a lookup can search by name. */
    private fun namesFile(ctx: Context) = File(ctx.filesDir, "game-names.tsv")
    @Volatile private var names: MutableMap<String, String>? = null
    @Synchronized private fun nameMap(ctx: Context): MutableMap<String, String> = names ?: runCatching {
        namesFile(ctx).readLines().mapNotNull { l -> l.split('\t').takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap().toMutableMap()
    }.getOrDefault(mutableMapOf()).also { names = it }
    @Synchronized fun rememberName(ctx: Context, game: String, name: String) {
        val id = game.lowercase(); val n = name.trim()
        if (id.isEmpty() || n.isEmpty()) return
        val m = nameMap(ctx)
        if (m[id] == n) return
        m[id] = n
        runCatching { namesFile(ctx).writeText(m.entries.joinToString("\n") { "${it.key}\t${it.value}" }) }
    }
    fun nameOf(ctx: Context, game: String): String? = nameMap(ctx)[game.lowercase()]

    /**
     * A name as a search term: no [IDs], (notes), versions, "+ 3 DLC", edition tags or ™/®.
     * "Xenoblade Chronicles 2 – Nintendo Switch 2 Edition [0400…] (game + update 3.0.1)" → "Xenoblade Chronicles 2".
     */
    fun searchTerm(name: String): String = name
        .replace(Regex("""\[[^\]]*]"""), " ").replace(Regex("""\([^)]*\)"""), " ")
        .replace(Regex("""[™®©]"""), "")
        .replace(Regex("""(?i)[\s:–—-]*nintendo switch\s*2\s*edition"""), " ")
        .replace(Regex("""(?i)\+\s*\d+\s*dlcs?"""), " ")
        .replace(Regex("""(?i)\bv?\d+(\.\d+){1,3}\b"""), " ")
        .replace('_', ' ').replace(Regex("""\s+"""), " ").trim(' ', '-', '–', ':')

    private fun words(s: String) = s.lowercase().replace(Regex("""[^\p{L}\p{N}]+"""), " ").trim().split(' ').filter { it.isNotEmpty() }.toSet()

    /** How well a found name matches the searched one, 0–1 (shared words over all words). */
    fun match(a: String, b: String): Double {
        val x = words(a); val y = words(b)
        if (x.isEmpty() || y.isEmpty()) return 0.0
        return (x intersect y).size.toDouble() / (x union y).size
    }

    private fun get(ctx: Context, path: String): JSONObject? = runCatching {
        val c = java.net.URL(BASE + path).openConnection() as java.net.HttpURLConnection
        c.connectTimeout = 8000; c.readTimeout = 12000
        c.setRequestProperty("Authorization", "Bearer " + key(ctx))
        c.setRequestProperty("User-Agent", "Kumquat")
        try { if (c.responseCode == 200) JSONObject(c.inputStream.bufferedReader().readText()) else null } finally { c.disconnect() }
    }.getOrNull()

    /** Checks a key: null when it works, else what's wrong. Blocking. */
    fun test(ctx: Context): String? {
        if (!enabled(ctx)) return "no key"
        val c = runCatching {
            val u = java.net.URL("$BASE/search/autocomplete/zelda").openConnection() as java.net.HttpURLConnection
            u.connectTimeout = 8000; u.readTimeout = 12000
            u.setRequestProperty("Authorization", "Bearer " + key(ctx)); u.setRequestProperty("User-Agent", "Kumquat")
            try { u.responseCode } finally { u.disconnect() }
        }.getOrElse { return it.message ?: "no connection" }
        return when (c) { 200 -> null; 401, 403 -> "key not accepted"; else -> "HTTP $c" }
    }

    fun search(ctx: Context, term: String): List<Game> {
        if (term.isBlank()) return emptyList()
        val a = get(ctx, "/search/autocomplete/" + java.net.URLEncoder.encode(term, "UTF-8").replace("+", "%20"))?.optJSONArray("data") ?: return emptyList()
        return (0 until a.length()).map { a.getJSONObject(it) }.map { Game(it.optLong("id"), it.optString("name")) }.filter { it.id > 0 }
    }

    /** Square artwork for a game (best first): grids 512×512 / 1024×1024, then icons. */
    fun images(ctx: Context, gameId: Long): List<Image> {
        fun list(path: String) = get(ctx, path)?.optJSONArray("data")?.let { a ->
            (0 until a.length()).map { a.getJSONObject(it) }.filter { !it.optBoolean("nsfw") && !it.optBoolean("humor") }
                .map { Image(it.optString("url"), it.optString("thumb").ifEmpty { it.optString("url") }) }.filter { it.url.startsWith("https://") }
        }.orEmpty()
        return list("/grids/game/$gameId?dimensions=512x512,1024x1024&types=static") + list("/icons/game/$gameId?types=static")
    }

    fun download(url: String): ByteArray? = runCatching {
        val c = java.net.URL(url).openConnection() as java.net.HttpURLConnection
        c.connectTimeout = 8000; c.readTimeout = 15000; c.setRequestProperty("User-Agent", "Kumquat")
        try { if (c.responseCode == 200) c.inputStream.use { it.readBytes() } else null } finally { c.disconnect() }
    }.getOrNull()?.takeIf { it.size in 1..(8 shl 20) }

    /**
     * The automatic pick for a game Kumquat knows the name of: the search result whose name matches well enough
     * (most words shared; a loose match isn't used, so no wrong game's art), its best square artwork. Blocking.
     */
    fun autoPick(ctx: Context, name: String): ByteArray? {
        val term = searchTerm(name).takeIf { it.length >= 3 } ?: return null
        val g = search(ctx, term).map { it to match(term, searchTerm(it.name)) }.filter { it.second >= 0.6 }.maxByOrNull { it.second }?.first ?: return null
        val img = images(ctx, g.id).firstOrNull() ?: return null
        return download(img.url)
    }
}
