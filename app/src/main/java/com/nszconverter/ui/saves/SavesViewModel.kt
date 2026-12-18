package com.nszconverter.ui.saves

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.chaquo.python.Python
import com.nszconverter.R
import com.nszconverter.data.eden.EdenProvider
import com.nszconverter.data.eden.EdenSource
import com.nszconverter.util.FileManager
import com.nszconverter.util.Tr
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import javax.inject.Inject

/** One side of a game's save: its fingerprint, size and newest file time, and where it is. */
data class SaveSide(val fp: String, val files: Int, val bytes: Long, val mtime: Long, val where: String)

/**
 * A game's save in Eden and in the native player. [edenId] is Eden's title ID, [nativeId] the native folder's (a Switch 2
 * Edition's 04… program, or the game's 01… ID). [nativeBackup]: the native side is a backup (Back up saves), not the saves folder.
 */
data class SaveRow(
    val key: String,
    val name: String,
    val edenId: String,
    val nativeId: String?,
    val eden: SaveSide?,
    val native: SaveSide?,
    val nativeBackup: String? = null,
    val decision: String,
    val busy: String? = null,
    val note: String? = null,
)

data class SavesUiState(
    val providers: List<EdenProvider> = emptyList(),
    val edenUri: String? = null,
    val edenWhere: String? = null,
    val edenMissing: Boolean = false,
    val users: List<EdenSource.EdenUser> = emptyList(),
    val user: String? = null,
    val nativeRoot: String? = null,
    val rows: List<SaveRow> = emptyList(),
    val busy: Boolean = false,
    val status: String = "",
    val log: List<String> = emptyList(),
)

/**
 * Saves between Eden and the native players (Peanuts / cherry-native's saves folder; Banana and anything else through their
 * Back up saves / Import save…). The rule (python saves.decide): the first sync of a game is always chosen by hand; after that,
 * when only one side changed, it goes by itself — but only while this screen is open, never in the background, and a save that
 * disappeared is never passed on. Every replaced save is backed up first (Documents/Kumquat/save-backups).
 */
@HiltViewModel
class SavesViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val eden: EdenSource,
    private val fileManager: FileManager,
) : ViewModel() {

    private val sp = context.getSharedPreferences("saves", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(SavesUiState())
    val state = _state.asStateFlow()
    private val py get() = Python.getInstance().getModule("saves")
    private val staging get() = File(context.cacheDir, "saves-staging")

    init {
        _state.update { it.copy(edenUri = sp.getString("eden", null), user = sp.getString("user", null), nativeRoot = com.nszconverter.util.GlobalFolders.nativeSaves(context)) }
        viewModelScope.launch { _state.update { it.copy(providers = withContext(Dispatchers.IO) { eden.detectProviders() }) } }
    }

    private fun log(s: String) = _state.update { it.copy(log = (it.log + s).takeLast(60)) }

    // ---------------------------------------------------------------- where

    /** An Eden app's folder straight away if picked before (here, in Eden installs or Clean up); false: open the picker. */
    fun useGranted(p: EdenProvider): Boolean = eden.grantedTree(p.authority)?.let { setEden(it); true } ?: false

    fun setEden(uri: Uri) {
        runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
        sp.edit().putString("eden", uri.toString()).apply()
        _state.update { it.copy(edenUri = uri.toString()) }
        load()
    }

    fun setNativeRoot(uri: Uri) {
        val f = fileManager.resolveDocumentToPath(uri, requireExists = false)
        if (f == null || !f.isDirectory) { log(Tr.s(R.string.saves_folder_unreadable)); return }
        com.nszconverter.util.GlobalFolders.setNativeSaves(context, f.absolutePath)
        _state.update { it.copy(nativeRoot = f.absolutePath) }
        load()
    }

    fun setUser(id: String) {
        sp.edit().putString("user", id).apply()
        _state.update { it.copy(user = id) }
        load()
    }

    private fun backupsRoot(): File =
        if (com.nszconverter.util.GlobalFolders.allFilesAccess()) File(android.os.Environment.getExternalStorageDirectory(), "Documents/Kumquat/save-backups")
        else File(context.filesDir, "save-backups")

    private fun nativeBackupDirs(): List<String> =
        listOfNotNull(com.nszconverter.util.GlobalFolders.switch1(context), com.nszconverter.util.GlobalFolders.switch2(context))
            .map { File(it, "save-backups").absolutePath }.distinct()

    /** The game ID both sides are matched by: a Switch 2 Edition's program (04…, …001) as its game's 01…000. */
    private fun norm(id: String): String {
        val l = id.lowercase()
        return (if (l.startsWith("04")) "01" + l.substring(2) else l).dropLast(3) + "000"
    }

    private fun nameOf(id: String): String {
        val l = id.lowercase()
        return com.nszconverter.nup.GameLists.banana.load(context)[l]?.name
            ?: com.nszconverter.nup.GameLists.peanuts.load(context)[norm(l)]?.name
            ?: com.nszconverter.nup.GameLists.banana.load(context)[norm(l)]?.name
            ?: id.uppercase()
    }

    private fun side(o: JSONObject, where: String) = o.optString("fp").takeIf { it.isNotEmpty() }?.let {
        SaveSide(it, o.optInt("files"), o.optLong("bytes"), o.optLong("mtime"), where)
    }

    /** Each side's fingerprint right after the last sync of a game (with this Eden profile): "eden\nnative". */
    private fun recordKey(key: String) = "sync|$key|${_state.value.user}"
    private fun lastOf(key: String): Pair<String, String> = sp.getString(recordKey(key), null)?.split('\n')?.let { it.getOrElse(0) { "" } to it.getOrElse(1) { "" } } ?: ("" to "")
    private fun record(key: String, edenFp: String, nativeFp: String) = sp.edit().putString(recordKey(key), "$edenFp\n$nativeFp").apply()

    // ---------------------------------------------------------------- reading both sides

    /** Reads both sides, then (this screen open) passes on each save that changed on one side only since its last sync. */
    fun load(auto: Boolean = true) {
        if (_state.value.busy) return
        viewModelScope.launch {
            _state.update { it.copy(busy = true, status = Tr.s(R.string.saves_reading)) }
            var synced = 0
            try {
                val rows = withContext(Dispatchers.IO) { read() }
                _state.update { it.copy(rows = rows, status = if (rows.isEmpty()) Tr.s(R.string.saves_none_found) else "") }
                if (auto) for (r in rows.filter { it.decision == "a" || it.decision == "b" }) {
                    if (r.busy != null || r.nativeBackup != null && r.decision == "a") continue   // into a backup: only Import save… can take it
                    apply(r, r.decision == "a", auto = true)
                    synced++
                }
            } catch (e: Exception) {
                log("✗ ${e.message}")
            } finally {
                _state.update { it.copy(busy = false) }
            }
            if (synced > 0) load(auto = false)   // show both sides as they are now
        }
    }

    private fun read(): List<SaveRow> {
        val st = _state.value
        // Eden
        var edenRows = emptyMap<String, Pair<String, SaveSide?>>()
        val tree = st.edenUri?.let { Uri.parse(it) }
        val es = tree?.let { eden.saves(it) }
        _state.update { it.copy(edenMissing = tree != null && es == null, edenWhere = es?.where) }
        if (es != null) {
            val users = es.users()
            val user = st.user?.takeIf { u -> users.any { it.id == u } } ?: users.firstOrNull()?.id
            _state.update { it.copy(users = users, user = user) }
            if (user != null) {
                edenRows = es.titles(user).associate { tid ->
                    _state.update { it.copy(status = Tr.s(R.string.saves_reading_eden, tid)) }
                    val d = File(staging, "eden/$tid")
                    val have = es.copyOut(user, tid, d)
                    val info = if (have) JSONObject(py.callAttr("info", File(d, "main").absolutePath, File(d, "device").absolutePath).toString()) else null
                    norm(tid) to (tid to info?.let { side(it, "Eden") })
                }
            }
        }
        // native: the saves folder, else the newest backup
        val root = com.nszconverter.util.GlobalFolders.nativeSaves(context)
        val folder = mutableMapOf<String, Pair<String, Pair<SaveSide?, String?>>>()   // norm → (native id, (side, busy))
        if (root != null) {
            val g = JSONObject(py.callAttr("native_scan", root).toString()).optJSONArray("games")
            if (g != null) for (i in 0 until g.length()) {
                val o = g.getJSONObject(i)
                folder[norm(o.getString("id"))] = o.getString("id") to (side(o, Tr.s(R.string.saves_where_folder)) to o.optString("busy").ifEmpty { null })
            }
        }
        val keys = (edenRows.keys + folder.keys).toSortedSet()
        val out = mutableListOf<SaveRow>()
        val dirs = nativeBackupDirs().joinToString("\n")
        for (k in keys) {
            val (edenId, edenSide) = edenRows[k] ?: (k.uppercase() to null)
            var nativeId = folder[k]?.first
            var nativeSide = folder[k]?.second?.first
            val busy = folder[k]?.second?.second
            var backup: String? = null
            if (nativeId == null) {
                // no saves folder entry: the native player's newest backup of it (Banana, or a folder not set)
                for (cand in listOf(edenId, k.uppercase())) {
                    val b = JSONObject(py.callAttr("native_backups_in", dirs, cand).toString()).optJSONArray("backups")
                    if (b != null && b.length() > 0) {
                        val newest = b.getJSONObject(0)
                        val c = JSONObject(py.callAttr("check_backup", newest.getString("path")).toString())
                        if (c.optBoolean("ok")) { nativeId = cand; backup = newest.getString("path"); nativeSide = side(c, Tr.s(R.string.saves_where_backup, newest.getString("name"))) }
                        break
                    }
                }
            }
            val (la, lb) = lastOf(k)
            val decision = py.callAttr("decide", la, lb, edenSide?.fp ?: "", nativeSide?.fp ?: "").toString()
            if (decision == "none") continue
            val note = if (nativeId != null && nativeId.startsWith("04") && edenId.startsWith("01")) Tr.s(R.string.saves_note_edition) else null
            out += SaveRow(k, nameOf(nativeId ?: edenId), edenId, nativeId, edenSide, nativeSide, backup, decision, busy, note)
        }
        return out.sortedBy { it.name.lowercase() }
    }

    // ---------------------------------------------------------------- copying

    /** [fromEden]: Eden's save goes to the native player; else the native one goes into Eden. */
    fun choose(r: SaveRow, fromEden: Boolean) {
        if (_state.value.busy) return
        viewModelScope.launch {
            _state.update { it.copy(busy = true) }
            try { apply(r, fromEden, auto = false) } finally { _state.update { it.copy(busy = false) } }
            load(auto = false)
        }
    }

    private suspend fun apply(r: SaveRow, fromEden: Boolean, auto: Boolean) {
        val st = _state.value
        val user = st.user
        val tree = st.edenUri?.let { Uri.parse(it) }
        val how = if (auto) Tr.s(R.string.saves_auto) else ""
        try {
            withContext(Dispatchers.IO) {
                val es = tree?.let { eden.saves(it) } ?: error(Tr.s(R.string.saves_no_eden))
                val stage = File(staging, "eden/${r.edenId}")
                if (fromEden) {
                    val root = com.nszconverter.util.GlobalFolders.nativeSaves(context)
                    if (!es.copyOut(user ?: error(Tr.s(R.string.saves_no_eden)), r.edenId, stage)) error(Tr.s(R.string.saves_eden_empty))
                    if (root == null || r.nativeBackup != null) {
                        // no saves folder, or the player keeps this game's save elsewhere (only its backups are reachable): a .zip for its Import save…
                        val stamp = java.text.SimpleDateFormat("yyyy-MM-dd HH-mm", java.util.Locale.ROOT).format(java.util.Date())
                        val out = File(android.os.Environment.getExternalStorageDirectory(), "Documents/Kumquat/save-imports/${com.nszconverter.nup.NupNaming.sanitize(r.name)} - Eden save $stamp.zip")
                        val z = JSONObject(py.callAttr("import_zip", File(stage, "main").absolutePath, File(stage, "device").absolutePath, out.absolutePath).toString())
                        if (!z.optBoolean("ok")) error(z.optString("error"))
                        log(Tr.s(R.string.saves_zip_made, r.name, out.absolutePath))
                        return@withContext
                    }
                    val res = JSONObject(py.callAttr("put_native", File(stage, "main").absolutePath, File(stage, "device").absolutePath, root,
                        r.nativeId ?: r.edenId, backupsRoot().absolutePath, "before-eden").toString())
                    if (!res.optBoolean("ok")) error(res.optString("error"))
                    val ed = JSONObject(py.callAttr("info", File(stage, "main").absolutePath, File(stage, "device").absolutePath).toString())
                    record(r.key, ed.optString("fp"), res.optString("fp"))
                    log(Tr.s(R.string.saves_done_to_native, r.name) + how)
                } else {
                    val (srcMain, srcDev) = if (r.nativeBackup != null) {
                        val c = JSONObject(py.callAttr("check_backup", r.nativeBackup).toString())
                        if (!c.optBoolean("ok")) error(c.optString("error"))
                        File(c.getString("main")) to File(c.optString("device").ifEmpty { "/nonexistent" })
                    } else {
                        val root = com.nszconverter.util.GlobalFolders.nativeSaves(context) ?: error(Tr.s(R.string.saves_no_native))
                        File(root, r.nativeId!!.uppercase()) to File(root, r.nativeId.uppercase() + "_device")
                    }
                    // Eden's current save backed up first
                    if (es.copyOut(user ?: error(Tr.s(R.string.saves_no_eden)), r.edenId, stage)) {
                        val b = JSONObject(py.callAttr("backup", File(stage, "main").absolutePath, File(stage, "device").absolutePath, backupsRoot().absolutePath, r.edenId, "before-native").toString())
                        if (!b.optBoolean("ok")) error(b.optString("error"))
                    }
                    es.writeIn(user, r.edenId, srcMain, srcDev)
                    // what Eden holds now is the record, read back
                    if (!es.copyOut(user, r.edenId, stage)) error(Tr.s(R.string.saves_eden_empty))
                    // each part the source had must read back the same (a part it lacked keeps what Eden had)
                    fun fp(d: File) = JSONObject(py.callAttr("info", d.absolutePath, "").toString()).optString("fp")
                    if (fp(File(stage, "main")) != fp(srcMain) || (fp(srcDev).isNotEmpty() && fp(File(stage, "device")) != fp(srcDev))) error(Tr.s(R.string.saves_eden_differs))
                    val now = JSONObject(py.callAttr("info", File(stage, "main").absolutePath, File(stage, "device").absolutePath).toString())
                    val want = JSONObject(py.callAttr("info", srcMain.absolutePath, srcDev.absolutePath).toString())
                    record(r.key, now.optString("fp"), r.native?.fp ?: want.optString("fp"))
                    log(Tr.s(R.string.saves_done_to_eden, r.name) + how)
                }
            }
        } catch (e: Exception) {
            log("✗ ${r.name}: ${e.message}")
        }
    }
}
