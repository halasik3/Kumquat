package com.nszconverter.nup

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * The game lists of Peanuts Native (Switch 1) and Banana Native (Switch 2): title id → the
 * versions each plays, from the tables in their READMEs. A copy of each ships in assets/; the
 * app fetches the current READMEs at most once a day (or on Update now) and keeps them in its
 * files. Nothing is sent: plain reads of public pages.
 */
object GameLists {
    val peanuts = GameList(
        key = "peanuts", label = "Peanuts Native", asset = "peanuts_games.tsv", minRows = 20,
        // from 0.2.3 the table left its README: the kits repository has the full list (with a Tested column), the app's docs the
        // release's own copy (its 4th column is Companion, not a status). Only the Supported games section: Coming next isn't offered yet.
        sources = listOf(
            GameList.Source("https://raw.githubusercontent.com/davdxpx/peanuts-kits/HEAD/README.md", section = "Supported games", hasStatus = true),
            GameList.Source("https://raw.githubusercontent.com/igawa6/peanuts-native/HEAD/peanuts-docs/players/supported-games.md", hasStatus = false),
        ),
    )
    val banana = GameList(
        key = "banana", label = "Banana Native", asset = "banana_games.tsv", minRows = 3,
        // newest first: its own repository (android branch), the copy Peanuts Native keeps, the FEFW fork
        sources = listOf(
            "https://git.eden-emu.dev/Wick3dPhant0m/BananaNative/raw/branch/android/README.md",
            // every game it has a profile for, with its build (no status): fills in games the front page doesn't list
            "https://git.eden-emu.dev/Wick3dPhant0m/BananaNative/raw/branch/android/dm/games/README.md",
            "https://raw.githubusercontent.com/igawa6/peanuts-native/HEAD/peanuts-docs/project/credits/banana-native-README.github.md",
            "https://raw.githubusercontent.com/halasik3/Banananative-FEFW/HEAD/.github/README.md",
        ).map { GameList.Source(it, hasStatus = true) },
        // Switch 2 games only: its Switch 1 profiles come from an older Peanuts Native; Peanuts Native's list decides Switch 1
        titlePrefix = "04",
    )
    val all = listOf(peanuts, banana)

    /** A list's status that means the game plays: Supported / Yes (Banana Native), Supported / Verified / Tested (Peanuts Native's kits). */
    fun plays(status: String) = status.trim().lowercase() in setOf("supported", "yes", "verified", "tested")

    /** Switch 2 titles (04…) are Banana Native's; Switch 1 titles are Peanuts Native's. */
    fun forTitle(titleId: String): GameList = if (titleId.trim().startsWith("04")) banana else peanuts

    /** Banana Native marks it verified: status "Supported" on its game list (its profile index has no status). */
    fun bananaVerified(ctx: Context, appId: String): Boolean =
        banana.load(ctx)[appId.trim().lowercase()]?.status?.let { plays(it) } == true

    /**
     * Supported — safe to build as .nup by default (any version): a Switch 1 game on Peanuts Native's list, or
     * a Switch 2 game Banana Native has verified. Everything else is asked about first: [experimental] games
     * (Switch 2, profile not verified) default to .nup, games with no profile to .nsz.
     */
    fun listed(ctx: Context, appId: String): Boolean {
        val id = appId.trim().lowercase()
        val main = if (id.startsWith("04")) bananaVerified(ctx, id) else id in peanuts.load(ctx)
        return main || ForkLists.enabled(ctx).any { it.plays(ctx, id) != null }
    }

    /** Which native ports have a game profile for it, with the versions they list: "Peanuts Native (13.0.5) and Banana Native (13.0.5)". */
    fun profiles(ctx: Context, appId: String): String? {
        val id = appId.trim().lowercase()
        val parts = listOfNotNull(
            peanuts.load(ctx)[id]?.takeIf { !id.startsWith("04") }?.let { "Peanuts Native" + it.versions.takeIf { v -> v.isNotBlank() }?.let { v -> " ($v)" }.orEmpty() },
            banana.load(ctx)[id]?.let { g ->
                val how = when {
                    plays(g.status) -> "verified"
                    g.status.isNotBlank() -> g.status.lowercase()
                    else -> "not verified"
                }
                "Banana Native (" + listOfNotNull(g.versions.takeIf { it.isNotBlank() }, how).joinToString(", ") + ")"
            },
        )
        val forks = ForkLists.enabled(ctx).mapNotNull { f -> f.load(ctx)[id]?.let { g ->
            f.label + " (" + listOfNotNull(g.versions.takeIf { it.isNotBlank() }, g.status.takeIf { it.isNotBlank() }?.lowercase()).joinToString(", ").ifEmpty { "listed" } + ")" } }
        return (parts + forks).takeIf { it.isNotEmpty() }?.joinToString(" and ")
    }

    /** The game is supported or experimental, but its profile is for other versions than [display] / [ncmVersion]. */
    fun mismatch(ctx: Context, appId: String, ncmVersion: Long?, display: String?): String? {
        val id = appId.trim().lowercase()
        val main = forTitle(id)
        // every list that has it (the main one, and forks listing it as playable): fine when any of them has this version
        val cands = listOfNotNull(main.load(ctx)[id]?.let { main.label to it }) +
            ForkLists.enabled(ctx).mapNotNull { f -> f.plays(ctx, id)?.let { f.label to it } }
        if (cands.isEmpty()) return null
        val r = cands.map { (l, g) -> mismatchOf(l, g, ncmVersion, display) }
        return if (r.any { it == null }) null else r.first()
    }

    /** An enabled fork listing it as experimental (its label), when Banana Native doesn't have it. */
    fun experimentalFork(ctx: Context, appId: String): String? {
        val id = appId.trim().lowercase()
        if (id in banana.load(ctx)) return null
        return ForkLists.enabled(ctx).firstOrNull { it.load(ctx)[id]?.status == "Experimental" }?.label
    }

    /** Experimental: a Switch 2 game Banana Native has a game profile for but hasn't verified. */
    fun experimental(ctx: Context, appId: String): Boolean {
        val id = appId.trim().lowercase()
        return !listed(ctx, id) && (id in banana.load(ctx) || ForkLists.enabled(ctx).any { it.load(ctx)[id]?.status == "Experimental" })
    }

    fun refreshAll(ctx: Context, force: Boolean = false) { all.forEach { it.refresh(ctx, force) }; ForkLists.refreshAll(ctx, force) }

    /** A warning for a .nup of this game at this version (null: fine or can't tell). */
    fun warning(ctx: Context, appId: String, ncmVersion: Long?, display: String?): String? {
        if (forkCovering(ctx, appId, ncmVersion, display) != null) return null   // a fork plays it at this version
        if (appId.trim().startsWith("04")) return banana.warning(ctx, appId, ncmVersion, display)
            ?: if (experimental(ctx, appId)) com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_gl_experimental) else null
        // Switch 1: Peanuts Native's list only
        return peanuts.warning(ctx, appId, ncmVersion, display)
    }

    /**
     * Two version texts name the same version when their numbers agree, trailing zeros aside:
     * "1.17" = "1.17.0", "4.0.0a" = "4.0a"; "1.17.1" is another. Other text is compared as text.
     */
    /** [g] (on the list called [label]) at another version than this one: what to say; null when it matches or can't be compared. */
    fun mismatchOf(label: String, g: GameList.Game, ncmVersion: Long?, display: String?): String? {
        val ncm = g.ncm
        val disp = g.display
        val d = display?.trim().orEmpty()
        val hasN = ncmVersion != null && ncmVersion > 0
        val matches = when {
            hasN && ncmVersion in ncm -> true
            d.isNotEmpty() && disp.any { same(it, d) } -> true
            ncm.isEmpty() && disp.isEmpty() -> true      // the list names no version
            hasN && ncm.isNotEmpty() -> false
            d.isNotEmpty() && disp.isNotEmpty() -> false
            else -> true                                 // nothing comparable known: no warning
        }
        if (!matches) {
            val have = listOfNotNull(d.ifEmpty { null }, ncmVersion?.takeIf { it > 0 }?.let { "v$it" }).joinToString(" / ").ifEmpty { com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_gl_base_version) }
            return com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_gl_other_version, label, g.name, g.versions, have)
        }
        return null
    }

    // ---------------------------------------------------------------- forks (ForkLists): they add to what plays

    /** An enabled fork that lists this game as playable at this version (its name), when the main list doesn't already. */
    fun forkCovering(ctx: Context, appId: String, ncmVersion: Long?, display: String?): String? {
        val id = appId.trim().lowercase()
        val main = forTitle(id)
        val mainOk = main.load(ctx)[id]?.let { mismatchOf(main.label, it, ncmVersion, display) == null && (!id.startsWith("04") || bananaVerified(ctx, id)) } == true
        if (mainOk) return null
        return ForkLists.enabled(ctx).firstOrNull { f -> f.plays(ctx, id)?.let { mismatchOf(f.label, it, ncmVersion, display) == null } == true }?.label
    }

    /** The versions a fork lists for this game, when only a fork has it. */
    fun forkVersions(ctx: Context, appId: String): String? {
        val id = appId.trim().lowercase()
        return ForkLists.enabled(ctx).firstNotNullOfOrNull { f -> f.load(ctx)[id]?.versions?.takeIf { it.isNotBlank() } }
    }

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
}

class GameList(
    val key: String,
    val label: String,
    private val asset: String,
    private val minRows: Int,
    private val sources: List<Source>,
    private val titlePrefix: String = "",
) {
    /** Where a list is read from: [section] keeps only that "## " section of the page; [hasStatus]: the column after the versions is a status. */
    class Source(val url: String, val section: String? = null, val hasStatus: Boolean)

    private fun sectionOf(text: String, name: String): String {
        val lines = text.lines()
        val at = lines.indexOfFirst { it.trim().startsWith("## ") && it.trim().removePrefix("## ").trim().equals(name, true) }
        if (at < 0) return text
        val end = (at + 1 until lines.size).firstOrNull { lines[it].trim().startsWith("## ") } ?: lines.size
        return lines.subList(at + 1, end).joinToString("\n")
    }

    /**
     * One table row → [id, name, versions, status], or null. Takes both layouts:
     * "| Name | `id` | versions | … |" (Peanuts Native) and "| Name (`id`) | versions | status | … |" (Banana Native).
     */
    private fun parseRow(line: String, hasStatus: Boolean): List<String>? {
        val t = line.trim()
        if (!t.startsWith("|")) return null
        val cells = t.trim('|').split('|').map { it.trim() }
        val idRx = Regex("""`([0-9A-Fa-f]{16})`""")
        val at = cells.indexOfFirst { idRx.containsMatchIn(it) }
        if (at < 0) return null
        val id = idRx.find(cells[at])!!.groupValues[1].lowercase()
        if (!id.startsWith(titlePrefix)) return null
        val alone = cells[at].replace(idRx, "").trim().isEmpty()
        val rawName = if (alone) cells.getOrNull(at - 1).orEmpty() else cells[at].replace(Regex("""\(?\s*`[0-9A-Fa-f]{16}`\s*\)?"""), "").trim()
        val name = rawName.replace(Regex("""\[([^\]]+)]\([^)]*\)"""), "$1").replace(Regex("""<!--.*?-->"""), "").trim()   // [Name](link) → Name
        val versions = cells.getOrNull(at + 1).orEmpty()
        // a status is a word (Supported, Experimental…); the profile index has the SDK version there instead
        val status = if (hasStatus) cells.getOrNull(at + 2).orEmpty().takeIf { it.firstOrNull()?.isLetter() == true }.orEmpty() else ""
        if (name.isEmpty() || name.length > 150 || '`' in name) return null   // other tables with hex ids (shader keys) aren't games
        return listOf(id, name.replace("\t", " "), versions.replace("\t", " "), status.replace("\t", " "))
    }

    /**
     * One listed game. [versions] as the README writes them: "4.0.0, 4.0.1" (Peanuts), or
     * "update 458752", "1.8.0", "update 327680 (1.1.1)" (Banana).
     */
    data class Game(val name: String, val versions: String, val status: String) {
        /** NCM version numbers ("update 458752", "v262144") and display versions ("1.8.0", "(1.1.1)") it names. */
        val ncm: Set<Long> get() = Regex("""(?:update\s+|\bv)(\d{5,})""", RegexOption.IGNORE_CASE).findAll(versions).mapNotNull { it.groupValues[1].toLongOrNull() }.toSet()
        val display: List<String> get() {
            val inParens = Regex("""\(([^)]*)\)""").findAll(versions).map { it.groupValues[1] }.toList()
            val plain = versions.replace(Regex("""\([^)]*\)"""), "").split(',', ';', '/')
                .map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("update", true) && !it.startsWith("program", true) }
            return (inParens + plain).map { it.removePrefix("Ver.").removePrefix("ver.").trim() }.filter { it.firstOrNull()?.isDigit() == true }
        }
    }

    data class Status(
        val updating: Boolean = false,
        val games: Int = 0,
        val source: String = "built-in",
        val listDate: Long = 0,
        val checked: Long = 0,
        val failed: String? = null,
        val changes: String? = null,
        val changeSerial: Int = 0,
    )

    private val _status = MutableStateFlow(Status())
    val status: StateFlow<Status> = _status
    @Volatile private var games: Map<String, Game>? = null

    private fun cache(ctx: Context) = File(ctx.filesDir, asset)
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("gamelist_$key", Context.MODE_PRIVATE)

    private fun parseTsv(text: String): Map<String, Game> = text.lineSequence()
        .filter { it.isNotBlank() && !it.startsWith("#") }
        .map { it.split('\t') }
        .filter { it.size >= 3 && it[0].lowercase().startsWith(titlePrefix) }
        .associate { c -> c[0].lowercase() to Game(c[1], c[2], c.getOrElse(3) { "" }) }.withProgramAliases()

    fun load(ctx: Context): Map<String, Game> {
        games?.let { return it }
        val text = cache(ctx).takeIf { it.isFile }?.readText()
            ?: runCatching { ctx.assets.open(asset).bufferedReader().readText() }.getOrDefault("")
        return parseTsv(text).also { games = it }
    }

    private fun publish(ctx: Context, extra: (Status) -> Status = { it }) {
        val f = cache(ctx)
        _status.value = extra(_status.value.copy(
            games = load(ctx).size,
            source = if (f.isFile) "downloaded" else "built-in",
            listDate = if (f.isFile) f.lastModified() else runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).lastUpdateTime }.getOrDefault(0L),
            checked = prefs(ctx).getLong("checked", 0L),
        ))
    }

    private fun fetch(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 8000; c.readTimeout = 8000
        if (c.responseCode !in 200..299) error("HTTP ${c.responseCode}")
        return c.inputStream.bufferedReader().use { it.readText() }
    }

    /** Fetch the current list (network; off the main thread). At most daily unless [force]; keeps the old list on failure. */
    fun refresh(ctx: Context, force: Boolean = false) {
        if (!force && System.currentTimeMillis() - prefs(ctx).getLong("checked", 0L) < 24L * 3600 * 1000) { publish(ctx); return }
        if (_status.value.updating) return
        publish(ctx) { it.copy(updating = true, failed = null) }
        val before = load(ctx)
        val merged = LinkedHashMap<String, List<String>>()
        val errors = mutableListOf<String>()
        for (src in sources) {
            runCatching {
                val text = fetch(src.url).let { t -> src.section?.let { sectionOf(t, it) } ?: t }
                val rows = text.lineSequence().mapNotNull { parseRow(it, src.hasStatus) }.toList()
                if (rows.size < minRows) error("no game table")
                rows.forEach { r -> merged.putIfAbsent(r[0].lowercase(), r) }   // an earlier (newer) source wins
            }.onFailure { errors += "${URL(src.url).host}: ${it.message}" }
        }
        if (merged.isEmpty()) {
            publish(ctx) { it.copy(updating = false, failed = errors.firstOrNull() ?: "no source answered") }
            return
        }
        val text = "# $label's game list, fetched\n" + merged.values.joinToString("\n") { it.joinToString("\t") } + "\n"
        val after = parseTsv(text)
        if (after != before || !cache(ctx).isFile) { cache(ctx).writeText(text); games = null }
        prefs(ctx).edit().putLong("checked", System.currentTimeMillis()).apply()
        val added = after.keys - before.keys
        val changed = after.count { (id, g) -> id in before && (g.versions != before[id]?.versions || g.status != before[id]?.status) }
        val ch = if (added.isEmpty() && changed == 0) null else listOfNotNull(
            if (added.isNotEmpty()) com.nszconverter.util.Tr.p(com.nszconverter.R.plurals.m_gl_new_games, added.size, added.size) +
                added.take(3).joinToString(", ", " (", if (added.size > 3) ", …)" else ")") { after.getValue(it).name } else null,
            if (changed > 0) com.nszconverter.util.Tr.p(com.nszconverter.R.plurals.m_gl_changed_games, changed, changed) else null,
        ).joinToString(" · ")
        publish(ctx) { it.copy(updating = false, failed = null, changes = ch, changeSerial = if (ch != null) it.changeSerial + 1 else it.changeSerial) }
    }

    /**
     * A warning for a .nup of this game: not listed, another version, or listed as experimental.
     * [ncmVersion]: the newest update's version number (0/null without one); [display]: its display
     * version. Null when it's listed at this version, or when the list gives nothing to compare with.
     */
    /** Listed, at this version (or with no version to compare)? */
    fun listsAt(ctx: Context, appId: String, ncmVersion: Long?, display: String?): Boolean {
        if (appId.lowercase() !in load(ctx)) return false
        val w = warning(ctx, appId, ncmVersion, display)
        return w == null || mismatch(ctx, appId, ncmVersion, display) == null   // listed; only a status note, not another version
    }

    fun warning(ctx: Context, appId: String, ncmVersion: Long?, display: String?): String? {
        val g = load(ctx)[appId.lowercase()] ?: return com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_gl_not_listed, label)
        mismatch(ctx, appId, ncmVersion, display)?.let { return it }
        if (g.status.isNotEmpty() && !GameLists.plays(g.status))
            return com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_gl_listed_as, label, g.name, g.status.lowercase())
        return null
    }

    /** Listed, but at other versions than this one: what to say; null when it matches or can't be compared. */
    fun mismatch(ctx: Context, appId: String, ncmVersion: Long?, display: String?): String? {
        val g = load(ctx)[appId.lowercase()] ?: return null
        return GameLists.mismatchOf(label, g, ncmVersion, display)
    }

}

/**
 * A list may name a game by one of its programs (a Switch 2 Edition's Switch 2 code: …8001) while Kumquat names
 * games by their application ID (…8000). Each such entry also answers to the application ID, unless the list has that one too.
 */
fun Map<String, GameList.Game>.withProgramAliases(): Map<String, GameList.Game> {
    val out = LinkedHashMap(this)
    for ((k, g) in this) {
        if (k.length != 16) continue
        val low = k.takeLast(3)
        if (low == "000" || !low.startsWith("00")) continue          // program index 1–F only (not DLC IDs)
        val app = k.dropLast(3) + "000"
        if (app !in out) out[app] = g
    }
    return out
}

