package com.nszconverter.nup

import android.content.Context
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Peanuts Native's game list (title id → the versions it plays), from the table in its README.
 * A copy ships in assets/peanuts_games.tsv; [refresh] fetches the current README from GitHub at
 * most once a day and keeps it in the app's files, so new games and versions show up without an
 * app update.
 */
object PeanutsSupport {
    data class Game(val name: String, val versions: List<String>)

    private const val README = "https://raw.githubusercontent.com/igawa6/peanuts-native/HEAD/README.md"
    private val row = Regex("""^\| (.+?) \| `([0-9A-Fa-f]{16})` \| ([^|]*?) \|""")
    @Volatile private var games: Map<String, Game>? = null

    private fun cache(ctx: Context) = File(ctx.filesDir, "peanuts_games.tsv")

    private fun parseTsv(text: String): Map<String, Game> = text.lineSequence()
        .filter { it.isNotBlank() && !it.startsWith("#") }
        .mapNotNull { l -> l.split('\t').takeIf { it.size >= 3 } }
        .associate { (id, name, v) -> id.lowercase() to Game(name, v.split(',').map { it.trim() }.filter { it.isNotEmpty() }) }

    fun load(ctx: Context): Map<String, Game> {
        games?.let { return it }
        val text = cache(ctx).takeIf { it.isFile }?.readText()
            ?: runCatching { ctx.assets.open("peanuts_games.tsv").bufferedReader().readText() }.getOrDefault("")
        return parseTsv(text).also { games = it }
    }

    /** Fetch the current list (network; call off the main thread). Quietly keeps the old list on any failure. */
    fun refresh(ctx: Context) {
        val f = cache(ctx)
        if (f.isFile && System.currentTimeMillis() - f.lastModified() < 24L * 3600 * 1000) return
        runCatching {
            val c = URL(README).openConnection() as HttpURLConnection
            c.connectTimeout = 8000; c.readTimeout = 8000
            val md = c.inputStream.bufferedReader().use { it.readText() }
            val rows = md.lineSequence().mapNotNull { row.find(it) }.map { m ->
                "${m.groupValues[2].lowercase()}\t${m.groupValues[1].trim()}\t${m.groupValues[3].trim()}"
            }.toList()
            if (rows.size > 20) {   // a real table, not an error page
                f.writeText("# Peanuts Native's game list, fetched from GitHub\n" + rows.joinToString("\n") + "\n")
                games = null
            }
        }
    }

    /**
     * A warning for a .nup of this game at this version, or null when Peanuts lists it.
     * [version] is the display version of the newest update (or of the base game without one).
     */
    fun warning(ctx: Context, appId: String, version: String?): String? {
        val g = load(ctx)[appId.lowercase()]
            ?: return "This game isn't in Peanuts Native's game list (yet) — it may not play there."
        val v = version?.trim().orEmpty()
        if (v.isEmpty() || g.versions.isEmpty()) return null
        if (g.versions.any { it.equals(v, true) }) return null
        return "Peanuts Native plays ${g.name} only at version ${g.versions.joinToString(" / ")} — this .nup would be $v. " +
            "Add the ${g.versions.last()} update, or the game will draw wrongly or not start."
    }
}
