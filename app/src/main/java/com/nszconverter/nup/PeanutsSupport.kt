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

    /** What the Repack menu shows about the list. */
    data class Status(
        val updating: Boolean = false,
        val games: Int = 0,
        val source: String = "built-in",   // built-in | downloaded
        val listDate: Long = 0,            // when the copy in use was made (downloaded, or the app's build)
        val checked: Long = 0,             // last successful check, 0 = never
        val failed: String? = null,        // why the last check failed
        val changes: String? = null,       // what the last update brought, for a pop-up (null = nothing new)
        val changeSerial: Int = 0,
    )

    private val _status = kotlinx.coroutines.flow.MutableStateFlow(Status())
    val status: kotlinx.coroutines.flow.StateFlow<Status> = _status

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("peanuts_list", Context.MODE_PRIVATE)

    private fun publish(ctx: Context, extra: (Status) -> Status = { it }) {
        val f = cache(ctx)
        val n = load(ctx).size
        _status.value = extra(_status.value.copy(
            games = n,
            source = if (f.isFile) "downloaded" else "built-in",
            listDate = if (f.isFile) f.lastModified() else runCatching {
                ctx.packageManager.getPackageInfo(ctx.packageName, 0).lastUpdateTime
            }.getOrDefault(0L),
            checked = prefs(ctx).getLong("checked", 0L),
        ))
    }

    /**
     * Fetch the current list (network; call off the main thread). At most once a day unless
     * [force]. Keeps the old list on any failure and says why in [status].
     */
    fun refresh(ctx: Context, force: Boolean = false) {
        val checked = prefs(ctx).getLong("checked", 0L)
        if (!force && System.currentTimeMillis() - checked < 24L * 3600 * 1000) { publish(ctx); return }
        if (_status.value.updating) return
        publish(ctx) { it.copy(updating = true, failed = null) }
        val before = load(ctx)
        val result = runCatching {
            val c = URL(README).openConnection() as HttpURLConnection
            c.connectTimeout = 8000; c.readTimeout = 8000
            val md = c.inputStream.bufferedReader().use { it.readText() }
            val rows = md.lineSequence().mapNotNull { row.find(it) }.map { m ->
                "${m.groupValues[2].lowercase()}\t${m.groupValues[1].trim()}\t${m.groupValues[3].trim()}"
            }.toList()
            if (rows.size <= 20) error("the page didn't hold the game table")   // not the real table
            val text = "# Peanuts Native's game list, fetched from GitHub\n" + rows.joinToString("\n") + "\n"
            val after = parseTsv(text)
            if (after != before || !cache(ctx).isFile) {
                cache(ctx).writeText(text)
                games = null
            }
            prefs(ctx).edit().putLong("checked", System.currentTimeMillis()).apply()
            val added = after.keys - before.keys
            val newer = after.filter { (id, g) -> id in before && g.versions.toSet() != before[id]?.versions?.toSet() }.size
            when {
                added.isEmpty() && newer == 0 -> null
                else -> listOfNotNull(
                    if (added.isNotEmpty()) "${added.size} new game${if (added.size == 1) "" else "s"}" + added.take(3).joinToString(", ", " (", if (added.size > 3) ", …)" else ")") { after[it]!!.name } else null,
                    if (newer > 0) "$newer game${if (newer == 1) "" else "s"} with other versions" else null,
                ).joinToString(" · ")
            }
        }
        result.onSuccess { ch ->
            publish(ctx) { it.copy(updating = false, failed = null, changes = ch, changeSerial = if (ch != null) it.changeSerial + 1 else it.changeSerial) }
        }.onFailure { e ->
            publish(ctx) { it.copy(updating = false, failed = e.message ?: e.javaClass.simpleName) }
        }
    }

    /**
     * Two version texts name the same version when their numbers agree, trailing zeros aside:
     * "1.17" = "1.17.0" = "1.17.00", "4.0.0a" = "4.0a"; "1.17.1" is another version. Text that
     * isn't dotted numbers (with an optional letter suffix) is compared as text.
     */
    fun same(a: String, b: String): Boolean {
        if (a.trim().equals(b.trim(), true)) return true
        val ka = key(a) ?: return false
        val kb = key(b) ?: return false
        return ka == kb
    }

    private val ver = Regex("""^v?(\d+(?:\.\d+)*)([a-z]*)$""", RegexOption.IGNORE_CASE)

    private fun key(s: String): Pair<List<Long>, String>? {
        val m = ver.matchEntire(s.trim()) ?: return null
        val nums = m.groupValues[1].split('.').map { it.toLongOrNull() ?: return null }.toMutableList()
        while (nums.size > 1 && nums.last() == 0L) nums.removeAt(nums.size - 1)
        return nums to m.groupValues[2].lowercase()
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
        if (g.versions.any { same(it, v) }) return null
        return "Peanuts Native plays ${g.name} only at version ${g.versions.joinToString(" / ")} — this .nup would be $v. " +
            "Add the ${g.versions.last()} update, or the game will draw wrongly or not start."
    }
}
