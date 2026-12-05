package com.nszconverter.nup

import android.content.Context
import com.chaquo.python.Python
import com.nszconverter.ui.nup.GameTitle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

/**
 * "Update found": for each .nup in the searched folders, a newer update or DLC it doesn't have yet in an NSP / NSZ /
 * XCI file in the same folders (Download included). Found on app start; offered on the Queue tab, and put into the
 * .nup with Edit. An offer the user dismissed isn't shown again for the same files.
 */
object UpdateFinder {
    data class Found(
        val nup: String,
        val game: String,
        val appId: String,
        /** The update the .nup holds now (0: none) and its display version, if known. */
        val haveVersion: Long,
        /** The newest update in a file, newer than the .nup's (null: none). */
        val update: GameTitle?,
        /** DLC in files that the .nup doesn't have, or has older. */
        val dlc: List<GameTitle>,
        /** The offered update is the one the native profile is made for (Peanuts Native / BananaNative). */
        val matchesProfile: Boolean,
    ) {
        /** Files to add, one per path. */
        val files get() = (listOfNotNull(update) + dlc).map { it.file }.distinct()
        val id get() = nup + "|" + files.sorted().joinToString("|") { f -> File(f).let { "${it.name}:${it.length()}" } }
    }

    private val _found = MutableStateFlow<List<Found>>(emptyList())
    val found = _found.asStateFlow()
    private val lock = Mutex()

    /** Set before opening Edit from an offer; Edit takes it once. */
    @Volatile var pending: Found? = null

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("update_finder", Context.MODE_PRIVATE)

    fun dismiss(ctx: Context, f: Found) {
        prefs(ctx).edit().putStringSet("dismissed", prefs(ctx).getStringSet("dismissed", emptySet()).orEmpty() + f.id).apply()
        _found.value = _found.value - f
    }

    /** Looks again (blocking work on IO). Quietly finds nothing without keys or All files access. */
    suspend fun scan(ctx: Context) = withContext(Dispatchers.IO) {
        if (!lock.tryLock()) return@withContext
        try {
            val keys = File(ctx.filesDir, "keys/prod.keys")
            if (!keys.isFile || !com.nszconverter.util.GlobalFolders.allFilesAccess()) return@withContext
            val nups = FileFinder.nups(ctx)
            if (nups.isEmpty()) { _found.value = emptyList(); return@withContext }
            val all = FileFinder.allTitles(ctx, keys.absolutePath)
            val tools = Python.getInstance().getModule("nup_tools")
            val dismissed = prefs(ctx).getStringSet("dismissed", emptySet()).orEmpty()
            val out = mutableListOf<Found>()
            for (n in nups) {
                val r = runCatching { JSONObject(tools.callAttr("nup_contents", n.absolutePath).toString()) }.getOrNull() ?: continue
                if (!r.optBoolean("ok") || r.optBoolean("unfinished")) continue
                val a = r.getJSONArray("packages")
                val pk = (0 until a.length()).map { a.getJSONObject(it) }.map { Triple(it.getInt("kind"), it.getString("title_id").lowercase(), it.getLong("version")) }
                val appTid = pk.firstOrNull { it.first == 0 }?.second ?: pk.firstOrNull { it.first == 1 }?.second?.let { appOf(it) } ?: continue
                val app = appOf(appTid)
                val have = pk.filter { it.first == 1 }.maxOfOrNull { it.third } ?: 0L
                val mine = all.filter { it.appId.equals(app, true) }
                val upd = mine.filter { it.kind == 1 && it.version > have }.maxByOrNull { it.version }
                val haveDlc = pk.filter { it.first == 2 }.associate { it.second to it.third }
                val dlc = mine.filter { it.kind == 2 }.groupBy { it.titleId.lowercase() }.mapNotNull { (id, l) ->
                    l.maxByOrNull { it.version }?.takeIf { d -> (haveDlc[id] ?: -1L) < d.version }
                }
                if (upd == null && dlc.isEmpty()) continue
                val name = mine.firstOrNull { it.name.isNotEmpty() }?.name ?: n.nameWithoutExtension
                val match = upd != null && GameLists.listed(ctx, app) && GameLists.mismatch(ctx, app, upd.version, upd.displayVersion.ifEmpty { null }) == null
                val f = Found(n.absolutePath, name, app, have, upd, dlc, match)
                if (f.id !in dismissed) out += f
            }
            _found.value = out
        } finally {
            lock.unlock()
        }
    }

    /** The application id of a base or update title id (an update is the application id + 0x800). */
    fun appOf(tid: String): String = (tid.toULong(16) and 0xFFFuL.inv()).toString(16).padStart(16, '0')
}
