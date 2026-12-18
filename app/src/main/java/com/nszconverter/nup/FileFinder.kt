package com.nszconverter.nup

import android.content.Context
import android.os.Environment
import com.nszconverter.ui.nup.GameTitle
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Finds a game's base / update / DLC files lying around: Download, the ROM folders set in
 * Clean up, and any extra folders added here. Only suggests — nothing is added until tapped.
 */
object FileFinder {
    private val exts = setOf("nsp", "nsz", "xci", "xcz")
    private val idRe = Regex("0[0-9a-fA-F]{15}")
    /** path|size|mtime → titles in it (probing reads only headers, but skip re-reading anyway) */
    private val cache = ConcurrentHashMap<String, List<GameTitle>>()

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("finder", Context.MODE_PRIVATE)
    /**
     * The extra folders searched for game files, besides the Switch 1 / Switch 2 folders and Download — one list for
     * every tool (Settings → Other folders to search, Clean up, the found-files box). Clean up's own list is merged in once.
     */
    fun extraFolders(ctx: Context): List<String> {
        val p = prefs(ctx)
        if (!p.getBoolean("merged_cleanup", false)) {
            val old = ctx.getSharedPreferences("cleanup", Context.MODE_PRIVATE).getStringSet("folders", emptySet()).orEmpty()
            p.edit().putStringSet("folders", p.getStringSet("folders", emptySet()).orEmpty() + old).putBoolean("merged_cleanup", true).apply()
        }
        return p.getStringSet("folders", emptySet()).orEmpty().sorted()
    }

    /** Always searched (it's where downloads land). */
    fun downloads(): String = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).absolutePath
    fun addFolder(ctx: Context, path: String) = prefs(ctx).edit().putStringSet("folders", (extraFolders(ctx) + path).toSet()).apply()
    fun removeFolder(ctx: Context, path: String) = prefs(ctx).edit().putStringSet("folders", (extraFolders(ctx) - path).toSet()).apply()

    fun folders(ctx: Context): List<File> {
        return (com.nszconverter.util.GlobalFolders.all(ctx) + listOf(downloads()) + extraFolders(ctx))
            .map { File(it) }.distinctBy { it.absolutePath }.filter { it.isDirectory }
    }

    /** Every .nup in the searched folders (same depth and skips as [walk]). Blocking. */
    fun nups(ctx: Context): List<File> {
        val out = mutableListOf<File>()
        fun go(d: File, depth: Int) {
            if (depth > 4) return
            (d.listFiles() ?: return).forEach { f ->
                if (f.name.startsWith(".") || f.name == "Kumquat trash") return@forEach
                if (f.isDirectory) { if (!(depth == 0 && f.name == "Android")) go(f, depth + 1) }
                else if (f.extension.equals("nup", true)) out += f
            }
        }
        folders(ctx).forEach { go(it, 0) }
        return out.distinctBy { it.absolutePath }
    }

    /** Short "Download, Switch, +2" for the card. */
    fun summary(ctx: Context): String = folders(ctx).map { it.name }.let { n -> if (n.size <= 3) n.joinToString(", ") else n.take(3).joinToString(", ") + " +${n.size - 3}" }

    private fun walk(d: File, depth: Int, out: MutableList<File>) {
        if (depth > 4) return
        (d.listFiles() ?: return).forEach { f ->
            if (f.name.startsWith(".") || f.name == "Kumquat trash") return@forEach
            if (f.isDirectory) { if (!(depth == 0 && f.name == "Android")) walk(f, depth + 1, out) }
            else if (f.extension.lowercase() in exts) out += f
        }
    }

    /** Every title in every NSP / NSZ / XCI / XCZ of the searched folders (probed once per file version, cached). Blocking. */
    fun allTitles(ctx: Context, keysPath: String): List<GameTitle> {
        val files = mutableListOf<File>()
        folders(ctx).forEach { walk(it, 0, files) }
        if (files.isEmpty() || NupNative.loadKeys(keysPath).isNotEmpty()) return emptyList()
        return files.distinctBy { it.absolutePath }.flatMap { f -> probeCached(f) }
            .also { l -> DlcNeeds.remember(ctx, l.filter { it.kind == 2 }.map { Triple(it.titleId, it.version, it.required) }) }
    }

    private fun probeCached(f: File): List<GameTitle> = probeCached0(f)

    /** What's in one file (probed once per file version; keys loaded first). Blocking. */
    fun titlesOf(path: String): List<GameTitle> = probeCached(File(path))

    private fun probeCached0(f: File): List<GameTitle> = cache.getOrPut("${f.absolutePath}|${f.length()}|${f.lastModified()}") {
        runCatching {
            val r = NupNative.probe(f.absolutePath)
            if (r.trimStart().startsWith("{")) emptyList()
            else JSONArray(r).let { a -> (0 until a.length()).map { i -> a.getJSONObject(i) }.map { o: JSONObject ->
                GameTitle(o.getString("title_id"), o.getString("app_id"), o.getInt("kind"), o.getLong("version"), o.optString("name"), o.optLong("size"), f.absolutePath, o.optString("display_version"), required = o.optLong("required"))
            } }
        }.getOrDefault(emptyList())
    }

    /** All titles of this game (base, updates, DLC) in the searched folders. Blocking — call off the main thread. */
    fun find(ctx: Context, keysPath: String, appId: String): List<GameTitle> {
        val app = appId.lowercase()
        val dlcPre = ((app.toULong(16) and 0xFFFuL.inv()) + 0x1000uL).toString(16).padStart(16, '0').take(12)
        val pre = setOf(app.take(12), dlcPre)
        val files = mutableListOf<File>()
        folders(ctx).forEach { walk(it, 0, files) }
        if (files.isEmpty()) return emptyList()
        if (NupNative.loadKeys(keysPath).isNotEmpty()) return emptyList()
        val out = mutableListOf<GameTitle>()
        for (f in files.distinctBy { it.absolutePath }) {
            // a title id in the name that isn't this game's → skip without opening
            val ids = idRe.findAll(f.name).map { it.value.lowercase() }.toList()
            if (ids.isNotEmpty() && ids.none { it.take(12) in pre }) continue
            val key = "${f.absolutePath}|${f.length()}|${f.lastModified()}"
            val titles = cache.getOrPut(key) {
                runCatching {
                    val r = NupNative.probe(f.absolutePath)
                    if (r.trimStart().startsWith("{")) emptyList()
                    else JSONArray(r).let { a -> (0 until a.length()).map { i -> a.getJSONObject(i) }.map { o: JSONObject ->
                        GameTitle(o.getString("title_id"), o.getString("app_id"), o.getInt("kind"), o.getLong("version"), o.optString("name"), o.optLong("size"), f.absolutePath, o.optString("display_version"), required = o.optLong("required"))
                    } }
                }.getOrDefault(emptyList())
            }
            out += titles.filter { it.appId.equals(app, true) }
        }
        return out
    }
}
