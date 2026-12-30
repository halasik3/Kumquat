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
import org.json.JSONArray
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
    /** Never synced (no record): a missing side never had a save, it wasn't deleted. */
    val fresh: Boolean = false,
)

/** A game's save on this device and on a paired one. */
data class CrossRow(
    val key: String,
    val name: String,
    val mine: SaveSide?,
    val theirs: SaveSide?,
    val decision: String,
    val theirInfo: JSONObject,
    val note: String? = null,
    val fresh: Boolean = false,
    /** This device's Eden and native saves differ (nobody chose): send one by hand. */
    val splitHere: Boolean = false,
    /** The same on the other device: taking theirs waits until it's chosen there. */
    val splitThere: Boolean = false,
)

data class SavesUiState(
    val providers: List<EdenProvider> = emptyList(),
    val edenUri: String? = null,
    val edenWhere: String? = null,
    val edenMissing: Boolean = false,
    /** A save straight in the native saves folder (an older Banana with that folder picked for one game): what was found there. */
    val nativeStray: List<String> = emptyList(),
    val users: List<EdenSource.EdenUser> = emptyList(),
    val user: String? = null,
    val nativeRoot: String? = null,
    val rows: List<SaveRow> = emptyList(),
    val busy: Boolean = false,
    val status: String = "",
    val log: List<String> = emptyList(),
    /** Sync by itself (only one side changed): on unless turned off. */
    val autoSync: Boolean = true,
    /** A game whose copies were never synced: the newest copy wins by itself (else the first sync of each game waits for a tap). */
    val firstNewest: Boolean = false,
    /** Paired device id → its games compared with this device's. */
    val cross: Map<String, List<CrossRow>> = emptyMap(),
    val crossBusy: String? = null,
    /** Where saves from other devices go here: same (where the game's save already is), eden, native, both. */
    val incoming: String = "same",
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
) : ViewModel(), com.nszconverter.link.SaveHost {

    private val sp = context.getSharedPreferences("saves", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(SavesUiState())
    val state = _state.asStateFlow()
    private val py get() = com.nszconverter.util.Py.get().getModule("saves").also {
        it.callAttr("set_keep", com.nszconverter.util.Opts.saveBackups)
        it.callAttr("set_cache", File(context.cacheDir, "saves-fingerprints.json").absolutePath)   // read once
    }
    private val staging get() = File(context.cacheDir, "saves-staging")

    init {
        _state.update { it.copy(edenUri = sp.getString("eden", null), user = sp.getString("user", null), nativeRoot = com.nszconverter.util.GlobalFolders.nativeSaves(context),
            autoSync = sp.getBoolean("auto", true), firstNewest = sp.getBoolean("first_newest", false), incoming = sp.getString("incoming", "same") ?: "same") }
        viewModelScope.launch { _state.update { it.copy(providers = withContext(Dispatchers.IO) { eden.detectProviders() }) } }
    }

    private fun log(s: String) = _state.update { it.copy(log = (it.log + s).takeLast(60)) }

    override val autoSync: Boolean get() = _state.value.autoSync

    /** The Library's kept picture of a game (GameIcons: game-<id>.img). */
    private fun iconFile(key: String) = File(File(context.cacheDir, "icons").apply { mkdirs() }, "game-${key.lowercase()}.img")
    fun setIncoming(v: String) { sp.edit().putString("incoming", v).apply(); _state.update { it.copy(incoming = v) } }
    fun setAutoSync(on: Boolean) { sp.edit().putBoolean("auto", on).apply(); _state.update { it.copy(autoSync = on) } }
    fun setFirstNewest(on: Boolean) { sp.edit().putBoolean("first_newest", on).apply(); _state.update { it.copy(firstNewest = on) }; if (on) load() }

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

    // A save's own time, by its contents: when Kumquat first saw it (from its files then), and for a copy Kumquat made, the time of the
    // save it was copied from. So every synced copy shows the same date, and only playing changes it.
    private val times by lazy { context.getSharedPreferences("save_times", android.content.Context.MODE_PRIVATE) }
    private fun timeOf(fp: String, fallback: Long): Long {
        val t = times.getLong(fp, 0L)
        if (t > 0) return t
        if (fallback > 0) times.edit().putLong(fp, fallback).apply()
        return fallback
    }
    /** A copy Kumquat just made of a save from [t]: its contents get that time, and the native folder's files that date too. */
    private fun copiedAt(fp: String, t: Long, nativeId: String? = null) {
        if (fp.isEmpty() || t <= 0) return
        times.edit().putLong(fp, t).apply()
        val root = com.nszconverter.util.GlobalFolders.nativeSaves(context)
        if (nativeId != null && root != null) runCatching { py.callAttr("set_times", File(root, nativeId.uppercase()).absolutePath, File(root, nativeId.uppercase() + "_device").absolutePath, t) }
    }

    private fun side(o: JSONObject, where: String) = o.optString("fp").takeIf { it.isNotEmpty() }?.let {
        SaveSide(it, o.optInt("files"), o.optLong("bytes"), timeOf(it, o.optLong("mtime")), where)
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
            val synced = mutableSetOf<String>()
            try {
                val rows = withContext(Dispatchers.IO) { read() }
                _state.update { it.copy(rows = rows, status = if (rows.isEmpty()) Tr.s(R.string.saves_none_found) else "") }
                if (auto && _state.value.autoSync) for (r in rows.filter { it.decision == "a" || it.decision == "b" }) {
                    if (r.busy != null || r.nativeBackup != null && r.decision == "a") continue   // into a backup: only Import save… can take it
                    apply(r, r.decision == "a", auto = true)
                    synced += r.key
                }
                if (auto && _state.value.autoSync && _state.value.firstNewest) for (r in rows.filter { it.decision == "choose" && it.fresh && it.eden != null && it.native != null && it.busy == null }) {
                    val edenNewer = r.eden!!.mtime >= r.native!!.mtime
                    if (edenNewer && r.nativeBackup != null) continue   // into a backup: only Import save… can take it
                    apply(r, edenNewer, auto = true)
                    synced += r.key
                }
                refresh(synced)   // only the games just synced are read again
            } catch (e: Exception) {
                log("✗ ${e.message}")
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }

    /** Reads only [keys] again (after a sync: the games it touched) and puts them into the list in place. */
    private suspend fun refresh(keys: Set<String>) {
        if (keys.isEmpty()) return
        val fresh = withContext(Dispatchers.IO) { runCatching { read(keys) }.getOrNull() } ?: return
        _state.update { st -> st.copy(rows = (st.rows.filter { it.key !in keys } + fresh).sortedBy { it.name.lowercase() }) }
    }

    /** [only]: these game keys alone (else everything). */
    private fun read(only: Set<String>? = null): List<SaveRow> = try { readAll(only) } finally { runCatching { py.callAttr("save_cache") } }

    private fun readAll(only: Set<String>? = null): List<SaveRow> {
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
                edenRows = es.titles(user).filter { only == null || norm(it) in only }.associate { tid ->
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
        val stray = root?.let { JSONObject(py.callAttr("native_root_stray", it).toString()).optJSONArray("stray") }
        _state.update { it.copy(nativeStray = stray?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()) }
        if (root != null) {
            val g = JSONObject(py.callAttr("native_scan", root, only?.joinToString(",") ?: "").toString()).optJSONArray("games")
            if (g != null) for (i in 0 until g.length()) {
                val o = g.getJSONObject(i)
                folder[norm(o.getString("id"))] = o.getString("id") to (side(o, Tr.s(R.string.saves_where_folder)) to o.optString("busy").ifEmpty { null })
            }
        }
        val keys = (only ?: (edenRows.keys + folder.keys)).toSortedSet()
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
            out += SaveRow(k, nameOf(nativeId ?: edenId), edenId, nativeId, edenSide, nativeSide, backup, decision, busy, note, fresh = la.isEmpty() && lb.isEmpty())
        }
        return out.sortedBy { it.name.lowercase() }
    }

    // ---------------------------------------------------------------- copying

    /** [fromEden]: Eden's save goes to the native player; else the native one goes into Eden. */
    fun choose(r: SaveRow, fromEden: Boolean) {
        if (_state.value.busy) return
        viewModelScope.launch {
            _state.update { it.copy(busy = true) }
            try { apply(r, fromEden, auto = false); refresh(setOf(r.key)) } finally { _state.update { it.copy(busy = false) } }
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
                    r.eden?.let { copiedAt(res.optString("fp"), it.mtime, r.nativeId ?: r.edenId) }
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
                    r.native?.let { copiedAt(now.optString("fp"), it.mtime) }
                    log(Tr.s(R.string.saves_done_to_eden, r.name) + how)
                }
            }
        } catch (e: Exception) {
            log("✗ ${r.name}: ${e.message}")
        }
    }

    // ---------------------------------------------------------------- between devices (Library › Devices pairs them)

    /**
     * This device's save of a game: Eden's and the native one when they're the same; the one that changed since their last sync;
     * otherwise (they differ and nobody chose) none: [from] ("eden" / "native") picks one by hand. Never guessed from the dates.
     */
    @Suppress("UNUSED_PARAMETER")
    private fun mineOf(r: SaveRow, manual: Boolean, from: String? = null): SaveSide? {
        val e = r.eden; val n = r.native
        return when {
            from == "eden" -> e
            from == "native" -> n
            e == null -> n
            n == null -> e
            e.fp == n.fp -> e
            r.decision == "a" -> e
            r.decision == "b" -> n
            else -> null
        }
    }

    /** Eden and the native save differ here and nobody chose: sending needs "Send Eden's" or "Send native's". */
    private fun split(r: SaveRow) = r.eden != null && r.native != null && mineOf(r, false) == null

    override fun saveList(): JSONArray {
        val arr = JSONArray()
        for (r in _state.value.rows) {
            val sp = split(r)
            // split: the newer one only as a hint for the other screen; its fingerprint marks it as not one save
            val m = mineOf(r, false) ?: (if (sp) listOfNotNull(r.eden, r.native).maxByOrNull { it.mtime } else null) ?: continue
            val o = JSONObject().put("key", r.key).put("name", r.name).put("fp", if (sp) "split:" + r.eden!!.fp + r.native!!.fp else m.fp)
                .put("bytes", m.bytes).put("files", m.files).put("mtime", m.mtime)
                .put("edenId", r.edenId).put("nativeId", r.nativeId ?: "").put("settled", !sp && r.busy == null).put("split", sp)
                .put("busy", r.busy != null)
            fun sideJson(x: SaveSide?) = x?.let { JSONObject().put("fp", it.fp).put("bytes", it.bytes).put("files", it.files).put("mtime", it.mtime).put("where", it.where) }
            sideJson(r.eden)?.let { o.put("eden", it) }
            sideJson(r.native)?.let { o.put("native", it).put("nativeBackup", r.nativeBackup != null) }
            iconFile(r.key).takeIf { it.isFile && it.length() in 1..(256 shl 10) }?.let { o.put("icon", android.util.Base64.encodeToString(it.readBytes(), android.util.Base64.NO_WRAP)) }
            arr.put(o)
        }
        return arr
    }

    /** Copies this device's save of [key] (from Eden, the native folder or its backup) into dir/main and dir/device. */
    override fun saveExport(key: String, dir: File, from: String?) {
        val r = _state.value.rows.firstOrNull { it.key == key } ?: error(Tr.s(R.string.saves_x_no_save))
        if (from == null && split(r)) error(Tr.s(R.string.saves_x_split_there))
        val m = mineOf(r, false, from) ?: error(Tr.s(R.string.saves_x_no_save))
        if (r.busy != null) error(Tr.s(R.string.saves_x_busy))
        dir.mkdirs()
        val (main, dev) = if (m === r.eden) {
            val stage = File(staging, "eden/${r.edenId}")
            val es = _state.value.edenUri?.let { eden.saves(Uri.parse(it)) } ?: error(Tr.s(R.string.saves_no_eden))
            if (!es.copyOut(_state.value.user ?: error(Tr.s(R.string.saves_no_eden)), r.edenId, stage)) error(Tr.s(R.string.saves_eden_empty))
            File(stage, "main") to File(stage, "device")
        } else if (r.nativeBackup != null) {
            val c = JSONObject(py.callAttr("check_backup", r.nativeBackup).toString())
            if (!c.optBoolean("ok")) error(c.optString("error"))
            File(c.getString("main")) to File(c.optString("device").ifEmpty { "/nonexistent" })
        } else {
            val root = com.nszconverter.util.GlobalFolders.nativeSaves(context) ?: error(Tr.s(R.string.saves_no_native))
            File(root, r.nativeId!!.uppercase()) to File(root, r.nativeId.uppercase() + "_device")
        }
        if (main.isDirectory) main.copyRecursively(File(dir, "main"), overwrite = true)
        if (dev.isDirectory) dev.copyRecursively(File(dir, "device"), overwrite = true)
    }

    /**
     * A save from another device into this one: into the native saves folder and/or Eden, wherever this game's save already is
     * (a new game: the native folder when set, else Eden). Every replaced save is backed up first.
     */
    override fun saveImport(peerId: String, peerName: String, info: JSONObject, main: File, device: File, auto: Boolean): String {
        val key = info.getString("key")
        val r = _state.value.rows.firstOrNull { it.key == key }
        if (r?.busy != null) error(Tr.s(R.string.saves_x_busy))
        val root = com.nszconverter.util.GlobalFolders.nativeSaves(context)
        val es = _state.value.edenUri?.let { eden.saves(Uri.parse(it)) }
        val user = _state.value.user
        val canNative = root != null; val canEden = es != null && user != null
        val (toNative, toEden) = when (_state.value.incoming) {
            "eden" -> { if (!canEden) error(Tr.s(R.string.saves_x_no_eden_here)); false to true }
            "native" -> { if (!canNative) error(Tr.s(R.string.saves_x_no_native_here)); true to false }
            "both" -> canNative to canEden
            // where the game's save already is; a game new here: every app set up here
            else -> if (r == null || (r.eden == null && r.native == null)) canNative to canEden
                else (canNative && r.native != null && r.nativeBackup == null) to (canEden && r.eden != null)
        }
        if (!toNative && !toEden) error(
            if (r?.nativeBackup != null && r.eden == null && _state.value.incoming == "same") Tr.s(R.string.saves_x_only_backup) else Tr.s(R.string.saves_x_nowhere))
        val label = "before-" + com.nszconverter.nup.NupNaming.sanitize(peerName).replace(' ', '-').take(24)
        var nativeFp = ""; var edenFp = ""
        if (toNative) {
            val id = r?.nativeId ?: info.optString("nativeId").ifEmpty { null } ?: r?.edenId ?: info.optString("edenId").ifEmpty { key.uppercase() }
            val res = JSONObject(py.callAttr("put_native", main.absolutePath, device.absolutePath, root, id, backupsRoot().absolutePath, label).toString())
            if (!res.optBoolean("ok")) error(res.optString("error"))
            nativeFp = res.optString("fp")
        }
        if (toEden) {
            val tid = r?.edenId ?: info.optString("edenId").takeIf { it.startsWith("01", true) } ?: key.uppercase()
            val stage = File(staging, "eden/$tid")
            if (es!!.copyOut(user!!, tid, stage)) {
                val b = JSONObject(py.callAttr("backup", File(stage, "main").absolutePath, File(stage, "device").absolutePath, backupsRoot().absolutePath, tid, label).toString())
                if (!b.optBoolean("ok")) error(b.optString("error"))
            }
            es.writeIn(user, tid, main, if (device.isDirectory) device else File("/nonexistent"))
            if (!es.copyOut(user, tid, stage)) error(Tr.s(R.string.saves_eden_empty))
            // each part the incoming save had must read back the same (a part it lacked keeps what Eden had)
            fun fp(d: File) = JSONObject(py.callAttr("info", d.absolutePath, "").toString()).optString("fp")
            if (fp(File(stage, "main")) != fp(main) || (fp(device).isNotEmpty() && fp(File(stage, "device")) != fp(device))) error(Tr.s(R.string.saves_eden_differs))
            edenFp = JSONObject(py.callAttr("info", File(stage, "main").absolutePath, File(stage, "device").absolutePath).toString()).optString("fp")
        }
        if (toNative && toEden) record(key, edenFp, nativeFp)
        info.optLong("time").takeIf { it > 0 }?.let { t ->
            if (nativeFp.isNotEmpty()) copiedAt(nativeFp, t, r?.nativeId ?: info.optString("nativeId").ifEmpty { null } ?: r?.edenId ?: info.optString("edenId").ifEmpty { key.uppercase() })
            if (edenFp.isNotEmpty()) copiedAt(edenFp, t)
        }
        log(Tr.s(R.string.saves_x_received, r?.name ?: info.optString("name"), peerName) + if (auto) Tr.s(R.string.saves_auto) else "")
        // read this game again before answering, so the next comparison sees it as it is now (called off the main thread)
        kotlinx.coroutines.runBlocking { refresh(setOf(key)) }
        // and the sender's copies again once this exchange is over, so the list here shows the game in sync without a refresh
        viewModelScope.launch {
            kotlinx.coroutines.delay(1500)
            runCatching { withContext(Dispatchers.IO) { crossRead(peerId) } }.onSuccess { rows -> _state.update { it.copy(cross = it.cross + (peerId to rows.first)) } }
        }
        // the record is what this device holds now (a part the incoming save lacked may have stayed), not what came in
        return _state.value.rows.firstOrNull { it.key == key }?.let { now -> mineOf(now, false)?.fp ?: if (split(now)) "split:" + now.eden!!.fp + now.native!!.fp else null }
            ?: nativeFp.ifEmpty { edenFp }
    }

    private fun xKey(peerId: String, key: String) = "x|$peerId|$key|${_state.value.user}"
    override fun saveRecord(peerId: String, key: String, mine: String, theirs: String) { sp.edit().putString(xKey(peerId, key), "$mine\n$theirs").apply() }
    private fun xLast(peerId: String, key: String): Pair<String, String> =
        sp.getString(xKey(peerId, key), null)?.split('\n')?.let { it.getOrElse(0) { "" } to it.getOrElse(1) { "" } } ?: ("" to "")

    /** Compares this device's saves with [peerId]'s; with [auto] (and Sync by itself on, on both), passes on the ones only one side changed. */
    fun compareWith(peerId: String, peerName: String, auto: Boolean) {
        if (_state.value.crossBusy != null) return
        viewModelScope.launch {
            _state.update { it.copy(crossBusy = peerId) }
            while (_state.value.busy) kotlinx.coroutines.delay(300)   // this device's own Eden ↔ native sync first
            try {
                var rows = withContext(Dispatchers.IO) { crossRead(peerId) }
                _state.update { it.copy(cross = it.cross + (peerId to rows.first)) }
                if (auto && _state.value.autoSync && rows.second) {
                    var n = 0
                    val sent = mutableSetOf<String>()
                    // each device passes on only what changed on it (the other one, with Saves open too, does the same): no one waits
                    // for the other to drive, and two devices never write the same save at once
                    for (c in rows.first.filter { it.decision == "a" }) {
                        if (_state.value.rows.firstOrNull { it.key == c.key }?.let { mineOf(it, false) == null || it.busy != null } == true) continue
                        withContext(Dispatchers.IO) { crossApply(peerId, peerName, c, toThem = true, auto = true) }
                        n++; sent += c.key
                    }
                    // never synced with that device and both have a save: the newest wins (when chosen; a split side can't be sent)
                    if (_state.value.firstNewest) for (c in rows.first.filter { it.decision == "choose" && it.fresh && it.mine != null && it.theirs != null && !it.splitHere && !it.splitThere }) {
                        // only the side with the newer copy sends it (the other side, comparing too, leaves it)
                        if (c.mine!!.mtime <= c.theirs!!.mtime) continue
                        if (_state.value.rows.firstOrNull { it.key == c.key }?.busy != null) continue
                        runCatching { withContext(Dispatchers.IO) { crossApply(peerId, peerName, c, toThem = true, auto = true) } }
                            .onSuccess { n++; sent += c.key }.onFailure { log(Tr.s(R.string.saves_x_failed, peerName, it.message ?: it.javaClass.simpleName)) }
                    }
                    if (n > 0) {
                        refresh(sent)   // this device's own rows too (what was recorded changes how they compare)
                        rows = withContext(Dispatchers.IO) { crossRead(peerId) }
                        _state.update { it.copy(cross = it.cross + (peerId to rows.first)) }
                    }
                }
            } catch (e: Exception) {
                log(Tr.s(R.string.saves_x_failed, peerName, e.message ?: e.javaClass.simpleName))
            } finally { _state.update { it.copy(crossBusy = null) } }
        }
    }

    /** (rows, the other device has Sync by itself on). */
    private fun crossRead(peerId: String): Pair<List<CrossRow>, Boolean> = com.nszconverter.link.Link.withPeer(peerId) { ch ->
        ch.send(JSONObject().put("t", "saves-list"))
        val m = ch.recvJson()
        if (m.optString("t") == "saves-closed") error(Tr.s(R.string.saves_x_closed))
        val theirs = m.getJSONArray("games").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }.associateBy { it.getString("key") }
        // their artwork for games this device has no picture of (kept like the Library's own)
        for ((k, t) in theirs) {
            val b64 = t.optString("icon"); if (b64.isEmpty()) continue
            val f = iconFile(k); if (f.isFile) continue
            runCatching { val b = android.util.Base64.decode(b64, android.util.Base64.NO_WRAP); if (android.graphics.BitmapFactory.decodeByteArray(b, 0, b.size) != null) f.writeBytes(b) }
            t.remove("icon")
        }
        val mine = _state.value.rows.associateBy { it.key }
        val out = (theirs.keys + mine.keys).toSortedSet().mapNotNull { k ->
            val mr = mine[k]; val t = theirs[k]
            val sp = mr != null && split(mr)
            val ms = mr?.let { r -> mineOf(r, false) ?: if (sp) listOfNotNull(r.eden, r.native).maxByOrNull { it.mtime }!!.copy(fp = "split:" + r.eden!!.fp + r.native!!.fp) else null }
            val ts = t?.let { SaveSide(it.getString("fp"), it.optInt("files"), it.optLong("bytes"), it.optLong("mtime"), "") }
            val (la, lb) = xLast(peerId, k)
            val d = py.callAttr("decide", la, lb, ms?.fp ?: "", ts?.fp ?: "").toString()
            if (d == "none") return@mapNotNull null
            val note = if (mr != null && t != null && (mr.nativeId ?: mr.edenId).take(2) != (t.optString("nativeId").ifEmpty { t.optString("edenId") }).take(2)) Tr.s(R.string.saves_note_edition) else null
            CrossRow(k, mr?.name ?: t?.optString("name") ?: k, ms, ts, d, t ?: JSONObject().put("key", k), note, fresh = la.isEmpty() && lb.isEmpty(),
                splitHere = sp, splitThere = t?.optBoolean("split") == true)
        }.sortedBy { it.name.lowercase() }
        out to m.optBoolean("auto", true)
    }

    /** Chosen by hand: [toThem] sends this device's save there ([from]: Eden's or the native one, when they differ here), else takes theirs. */
    fun crossChoose(peerId: String, peerName: String, c: CrossRow, toThem: Boolean, from: String? = null) {
        if (_state.value.crossBusy != null) return
        viewModelScope.launch {
            _state.update { it.copy(crossBusy = peerId) }
            try {
                withContext(Dispatchers.IO) { crossApply(peerId, peerName, c, toThem, auto = false, from = from) }
                val rows = withContext(Dispatchers.IO) { crossRead(peerId) }
                _state.update { it.copy(cross = it.cross + (peerId to rows.first)) }
            } catch (e: Exception) {
                log(Tr.s(R.string.saves_x_failed, peerName, e.message ?: e.javaClass.simpleName))
            } finally { _state.update { it.copy(crossBusy = null) } }
        }
    }

    private fun crossApply(peerId: String, peerName: String, c: CrossRow, toThem: Boolean, auto: Boolean, from: String? = null) {
        val how = if (auto) Tr.s(R.string.saves_auto) else ""
        if (toThem) {
            val dir = File(context.cacheDir, "link-saves/send-" + System.nanoTime())
            try {
                saveExport(c.key, dir, from)
                val r = _state.value.rows.firstOrNull { it.key == c.key }
                val myFp = JSONObject(py.callAttr("info", File(dir, "main").absolutePath, File(dir, "device").absolutePath).toString()).optString("fp")
                com.nszconverter.link.Link.withPeer(peerId) { ch ->
                    val sentTime = r?.let { mineOf(it, false, from) ?: listOfNotNull(it.eden, it.native).maxByOrNull { s -> s.mtime } }?.mtime ?: 0L
                    ch.send(JSONObject().put("t", "save-put").put("key", c.key).put("name", c.name).put("fp", myFp).put("auto", auto).put("time", sentTime)
                        .put("edenId", r?.edenId ?: "").put("nativeId", r?.nativeId ?: ""))
                    com.nszconverter.link.Link.sendTree(ch, dir)
                    val res = ch.recvJson()
                    if (!res.optBoolean("ok")) error(if (res.optString("why") == "auto-off") Tr.s(R.string.saves_x_auto_off, peerName) else res.optString("why"))
                    val mine = if (from != null) r?.let { if (split(it)) "split:" + it.eden!!.fp + it.native!!.fp else null } ?: myFp else myFp
                    saveRecord(peerId, c.key, mine, res.getString("fp"))
                }
                log(Tr.s(R.string.saves_x_sent, c.name, peerName) + how)
            } finally { dir.deleteRecursively() }
        } else {
            val dir = File(context.cacheDir, "link-saves/get-" + System.nanoTime())
            try {
                com.nszconverter.link.Link.withPeer(peerId) { ch ->
                    ch.send(JSONObject().put("t", "save-get").put("key", c.key).put("from", from ?: ""))
                    com.nszconverter.link.Link.recvTree(ch, dir)
                    val theirFp = JSONObject(py.callAttr("info", File(dir, "main").absolutePath, File(dir, "device").absolutePath).toString()).optString("fp")
                    val t = (from?.let { c.theirInfo.optJSONObject(it) }?.optLong("mtime") ?: 0L).takeIf { it > 0 } ?: c.theirs?.mtime ?: 0L
                    val res = runCatching { saveImport(peerId, peerName, JSONObject(c.theirInfo.toString()).put("time", t), File(dir, "main"), File(dir, "device"), auto) }
                    ch.send(JSONObject().put("t", "save-record").put("ok", res.isSuccess).put("mine", res.getOrDefault("")).put("theirs", theirFp))
                    val myFp = res.getOrThrow()
                    saveRecord(peerId, c.key, myFp, theirFp)
                }
            } finally { dir.deleteRecursively() }
        }
    }

    // ---------------------------------------------------------------- "missing" saves: on one side only, never synced

    /**
     * Games with a save on one side only that were never synced (so the other side never had one: nothing gets overwritten).
     * Left out: a save that was synced before and is now gone (a deletion), an open or busy game, and Eden → a player only
     * reachable through Import save… (that makes a .zip to import by hand, not a sync).
     */
    fun missingHere(st: SavesUiState = _state.value): List<SaveRow> = st.rows.filter { r ->
        r.fresh && r.busy == null && (r.eden == null) != (r.native == null) &&
            !(r.eden != null && (st.nativeRoot == null || r.nativeBackup != null))
    }

    fun missingWith(peerId: String, st: SavesUiState = _state.value): List<CrossRow> = st.cross[peerId].orEmpty().filter { c ->
        c.fresh && !c.splitHere && !c.splitThere && (c.mine == null) != (c.theirs == null) &&
            (if (c.mine != null) st.rows.firstOrNull { it.key == c.key }?.let { it.busy == null && mineOf(it, false) != null } == true
             else c.theirInfo.optBoolean("settled"))
    }

    fun syncMissingHere() {
        if (_state.value.busy) return
        val list = missingHere()
        if (list.isEmpty()) return
        viewModelScope.launch {
            _state.update { it.copy(busy = true) }
            try {
                for (r in list) { _state.update { it.copy(status = r.name) }; apply(r, fromEden = r.eden != null, auto = false) }
                refresh(list.map { it.key }.toSet())
            } finally { _state.update { it.copy(busy = false, status = "") } }
            log(Tr.s(R.string.saves_missing_done, list.size))
        }
    }

    fun syncMissingWith(peerId: String, peerName: String) {
        if (_state.value.crossBusy != null) return
        val list = missingWith(peerId)
        if (list.isEmpty()) return
        viewModelScope.launch {
            _state.update { it.copy(crossBusy = peerId) }
            var n = 0
            try {
                withContext(Dispatchers.IO) {
                    for (c in list) runCatching { crossApply(peerId, peerName, c, toThem = c.mine != null, auto = false); n++ }
                        .onFailure { log("✗ ${c.name}: ${it.message}") }
                }
                log(Tr.s(R.string.saves_missing_done_with, n, peerName))
                val rows = withContext(Dispatchers.IO) { crossRead(peerId) }
                _state.update { it.copy(cross = it.cross + (peerId to rows.first)) }
            } catch (e: Exception) {
                log(Tr.s(R.string.saves_x_failed, peerName, e.message ?: e.javaClass.simpleName))
            } finally { _state.update { it.copy(crossBusy = null) } }
        }
    }

    // ---------------------------------------------------------------- one list: every copy of a game's save

    /** One copy of a game's save: on this device ([peerId] null) or a paired one, in Eden or the native player. */
    data class Copy(val peerId: String?, val peerName: String, val app: String, val side: SaveSide, val backup: Boolean, val online: Boolean)

    /** A game with every copy of its save that this screen knows of. */
    data class GameSaves(val key: String, val name: String, val copies: List<Copy>, val busy: String?, val note: String?)

    /** This device's games and each paired device's (as last compared), merged by game. */
    fun games(st: SavesUiState, peers: List<com.nszconverter.link.Peer>, online: Set<String>): List<GameSaves> {
        val local = st.rows.associateBy { it.key }
        val keys = (local.keys + st.cross.values.flatten().map { it.key }).toSortedSet()
        return keys.map { k ->
            val r = local[k]
            val copies = mutableListOf<Copy>()
            r?.eden?.let { copies += Copy(null, "", "eden", it, false, true) }
            r?.native?.let { copies += Copy(null, "", "native", it, r.nativeBackup != null, true) }
            var name = r?.name; var note = r?.note
            for (p in peers) {
                val c = st.cross[p.id]?.firstOrNull { it.key == k } ?: continue
                if (name == null) name = c.name
                if (note == null) note = c.note
                fun side(o: JSONObject?) = o?.optString("fp")?.takeIf { it.isNotEmpty() }?.let { SaveSide(it, o.optInt("files"), o.optLong("bytes"), o.optLong("mtime"), o.optString("where")) }
                side(c.theirInfo.optJSONObject("eden"))?.let { copies += Copy(p.id, p.name, "eden", it, false, p.id in online) }
                side(c.theirInfo.optJSONObject("native"))?.let { copies += Copy(p.id, p.name, "native", it, c.theirInfo.optBoolean("nativeBackup"), p.id in online) }
            }
            GameSaves(k, name ?: k.uppercase(), copies, r?.busy, note)
        }.filter { it.copies.isNotEmpty() }.sortedBy { it.name.lowercase() }
    }

    /**
     * [c] becomes the save everywhere: this device takes it (Eden ↔ native here, or from the paired device, by "Saves from other devices
     * go to"), then every paired device on the network with a different copy gets it. Every replaced copy is backed up first.
     */
    fun useCopy(key: String, c: Copy, online: Map<String, String>) = useCopies(listOf(key to c), online)

    /** Games whose copies differ: the copy with the newest files of each (that can be reached) becomes the save everywhere. */
    fun newestToUse(games: List<GameSaves>): List<Pair<String, Copy>> = games.filter { g -> g.busy == null && g.copies.map { it.side.fp }.distinct().size > 1 }
        .mapNotNull { g -> g.copies.filter { it.online }.maxByOrNull { it.side.mtime }?.let { g.key to it } }

    fun useCopies(list: List<Pair<String, Copy>>, online: Map<String, String>) {
        if (_state.value.busy || _state.value.crossBusy != null || list.isEmpty()) return
        viewModelScope.launch {
            _state.update { it.copy(busy = true, crossBusy = "*", status = Tr.s(R.string.saves_using_copy)) }
            try {
                for ((key, c) in list) runCatching { withContext(Dispatchers.IO) {
                    if (c.peerId == null) {
                        val r = _state.value.rows.firstOrNull { it.key == key } ?: error(Tr.s(R.string.saves_x_no_save))
                        val other = if (c.app == "eden") r.native else r.eden
                        if (other != null && other.fp != c.side.fp) apply(r, fromEden = c.app == "eden", auto = false)
                    } else {
                        val row = _state.value.cross[c.peerId]?.firstOrNull { it.key == key } ?: error(Tr.s(R.string.saves_x_closed))
                        crossApply(c.peerId, c.peerName, row, toThem = false, auto = false, from = c.app)
                    }
                    refresh(setOf(key))
                    // what this device holds now goes to every paired device whose copies differ from it
                    val r = _state.value.rows.firstOrNull { it.key == key }
                    val from = r?.let { if (mineOf(it, false) != null) null else if (it.eden?.fp == c.side.fp) "eden" else "native" }
                    for ((pid, pname) in online) {
                        val row = _state.value.cross[pid]?.firstOrNull { it.key == key } ?: continue
                        val theirs = listOfNotNull(row.theirInfo.optJSONObject("eden"), row.theirInfo.optJSONObject("native")).map { it.optString("fp") }
                        if (theirs.isNotEmpty() && theirs.all { it == c.side.fp }) continue
                        runCatching { crossApply(pid, pname, row, toThem = true, auto = false, from = from) }
                            .onFailure { log(Tr.s(R.string.saves_x_failed, pname, it.message ?: it.javaClass.simpleName)) }
                    }
                } }.onFailure { e -> log("✗ ${e.message ?: e.javaClass.simpleName}") }
                withContext(Dispatchers.IO) {
                    for ((pid, _) in online) if (_state.value.cross.containsKey(pid)) runCatching { crossRead(pid) }.getOrNull()?.let { rows ->
                        _state.update { it.copy(cross = it.cross + (pid to rows.first)) }
                    }
                }
            } catch (e: Exception) {
                log("✗ ${e.message ?: e.javaClass.simpleName}")
            } finally { _state.update { it.copy(busy = false, crossBusy = null, status = "") } }
        }
    }
}
