package com.nszconverter.ui.cleanup

import com.nszconverter.util.shownMessage
import com.nszconverter.R
import com.nszconverter.util.fail
import com.nszconverter.util.Tr
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.chaquo.python.Python
import com.nszconverter.data.eden.EdenProvider
import com.nszconverter.data.eden.EdenSource
import com.nszconverter.data.prefs.PreferencesRepository
import com.nszconverter.data.repository.PythonBridge
import com.nszconverter.nup.NupNative
import com.nszconverter.util.FileManager
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import com.nszconverter.util.ago
import javax.inject.Inject

/**
 * What the last scan found that can safely go (its pre-ticked suggestions), for the Clean up tab's badge. Kept between app starts;
 * refreshed by every scan (the tab scans when it opens).
 */
object CleanupSummary {
    val reclaimable = MutableStateFlow(0L)
    fun init(ctx: android.content.Context) { reclaimable.value = ctx.getSharedPreferences("cleanup", android.content.Context.MODE_PRIVATE).getLong("reclaimable", 0) }
    fun set(ctx: android.content.Context, bytes: Long) {
        reclaimable.value = bytes
        ctx.getSharedPreferences("cleanup", android.content.Context.MODE_PRIVATE).edit().putLong("reclaimable", bytes).apply()
    }
    /** "12 GB", "800 MB": short enough for a tab badge. */
    fun short(b: Long) = if (b >= 1L shl 30) "${(b + (1L shl 29)) shr 30} GB" else "${b shr 20} MB"
}

/** One title inside a file / .nup / Eden install. kind: 0 base, 1 update, 2 DLC. */
data class Held(val kind: Int, val titleId: String, val appId: String, val version: Long, val name: String = "", val display: String = "")

/** Something that holds titles: a game file, a .nup, or a title installed in Eden. */
data class Holder(
    val key: String,
    val label: String,
    val format: String,          // nup nsp nsz xci xcz eden
    val path: String?,           // files
    val edenNcas: List<String>,  // eden
    val size: Long,
    val titles: List<Held>,
    /** A .nup keeping its base package beside the update: (package index, bytes only it uses). */
    val keptBase: Pair<Int, Long>? = null,
) {
    val compressed get() = format == "nsz" || format == "xcz"
    val isFile get() = format != "eden"
}

enum class Action { DELETE, REMOVE_BASE, RENAME }

data class Candidate(
    val id: String,
    val holder: Holder,
    val action: Action,
    val reason: String,
    val warning: String? = null,
    val preticked: Boolean,
    val game: String,
    val frees: Long,
    /** A separate base game file (NSP / NSZ / XCI) whose game is in a .nup. */
    val baseFile: Boolean = false,
    /** …and the .nup has an index, so adding updates doesn't need this file any more. */
    val notNeeded: Boolean = false,
)

data class CleanupUiState(
    val folders: List<String> = emptyList(),
    val edenUri: String? = null,
    val edenLabel: String? = null,
    val providers: List<EdenProvider> = emptyList(),
    val allFiles: Boolean = true,
    val keysOk: Boolean = false,
    val busy: Boolean = false,
    val status: String = "",
    val candidates: List<Candidate> = emptyList(),
    val selected: Set<String> = emptySet(),
    val scanned: Boolean = false,
    /** Games whose list is open (all closed after a scan, so the next game is one row away). */
    val open: Set<String> = emptySet(),
    val log: List<String> = emptyList(),
)

@HiltViewModel
class CleanupViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val fileManager: FileManager,
    private val eden: EdenSource,
    private val python: PythonBridge,
    private val prefs: PreferencesRepository,
) : ViewModel() {

    private val sp = context.getSharedPreferences("cleanup", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(CleanupUiState())
    val state = _state.asStateFlow()
    private var edenTitles: List<Holder> = emptyList()

    init {
        _state.update {
            it.copy(
                folders = com.nszconverter.nup.FileFinder.extraFolders(context),
                edenUri = sp.getString("eden", null) ?: context.getSharedPreferences("eden", Context.MODE_PRIVATE).getString("tree", null),
            )
        }
        refresh()
    }

    fun refresh() {
        _state.update { it.copy(folders = com.nszconverter.nup.FileFinder.extraFolders(context)) }   // may have changed in Settings
        viewModelScope.launch {
            val prov = withContext(Dispatchers.IO) { eden.detectProviders() }
            val uri = _state.value.edenUri
            _state.update {
                it.copy(
                    providers = prov, allFiles = fileManager.hasAllFilesAccess(), keysOk = fileManager.keysFile().exists(),
                    edenLabel = uri?.let { u -> prov.firstOrNull { p -> p.authority == Uri.parse(u).authority }?.label ?: "Eden" },
                )
            }
        }
    }

    private fun log(s: String) = _state.update { it.copy(log = (it.log + s).takeLast(100)) }

    // ---------------------------------------------------------------- where to look

    fun addFolder(uri: Uri) {
        val f = fileManager.resolveDocumentToPath(uri, requireExists = false)
        if (f == null || !f.isDirectory) { log(Tr.s(R.string.cleanwork_that_folder_can_t_be_read)); return }
        val all = (_state.value.folders + f.absolutePath).distinct().sorted()
        com.nszconverter.nup.FileFinder.addFolder(context, f.absolutePath)
        _state.update { it.copy(folders = all) }
    }

    fun removeFolder(path: String) {
        val all = _state.value.folders - path
        com.nszconverter.nup.FileFinder.removeFolder(context, path)
        _state.update { it.copy(folders = all) }
    }

    /** An Eden app's folder straight away if picked before (here or in Eden installs); false: open the picker. */
    fun useGranted(p: EdenProvider): Boolean = eden.grantedTree(p.authority)?.let { setEden(it); true } ?: false

    fun setEden(uri: Uri) {
        runCatching {
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }
        sp.edit().putString("eden", uri.toString()).apply()
        _state.update { it.copy(edenUri = uri.toString()) }
        refresh()
    }

    fun clearEden() {
        sp.edit().remove("eden").apply()
        _state.update { it.copy(edenUri = null, edenLabel = null) }
    }

    // ---------------------------------------------------------------- scanning

    private val exts = setOf("nup", "nsp", "nsz", "xci", "xcz")

    private fun walk(dir: File, depth: Int, out: MutableList<File>) {
        val list = dir.listFiles() ?: return
        for (f in list) {
            if (f.name.startsWith(".")) continue
            if (f.isDirectory) { if (depth < 6) walk(f, depth + 1, out) }
            else if (f.extension.lowercase() in exts) out += f
        }
    }

    /**
     * Temporary files Kumquat leaves behind when a job is cut off (app closed, phone restarted): Eden installs' .eden_tmp folders
     * and the hidden ".<name>.nup.tmp" a build writes before its .nsz. Only offered while nothing is queued or running, so
     * a job's working files are never suggested.
     */
    private fun leftovers(): List<Candidate> {
        if (com.nszconverter.tasks.TaskQueue.tasks.value.any { it.active }) return emptyList()
        return com.nszconverter.util.Leftovers.find(context).map { f ->
            val size = com.nszconverter.util.Leftovers.sizeOf(f)
            Candidate("tmp:" + f.absolutePath, Holder("tmp:" + f.absolutePath, f.name, "tmp", f.absolutePath, emptyList(), size, emptyList()), Action.DELETE,
                Tr.s(R.string.cleanwork_temporary_files_from_a_job_that),
                preticked = true, game = Tr.s(R.string.cleanwork_kumquat_s_leftovers), frees = size)
        }
    }

    /** Unfinished transfers (partial files kept for resuming): ticked; one still arriving is never listed. */
    private fun partials(): List<Candidate> = runCatching { com.nszconverter.link.Link.init(context); com.nszconverter.link.Link.partials() }.getOrDefault(emptyList()).map { p ->
        Candidate("part:" + p.file.absolutePath, Holder("part:" + p.file.absolutePath, p.label.ifEmpty { p.file.name }, "part", p.file.absolutePath, emptyList(), p.size, emptyList()),
            Action.DELETE, Tr.s(R.string.cleanwork_unfinished_transfer, p.modified.ago()), preticked = true,
            game = Tr.s(R.string.cleanwork_unfinished_transfers), frees = p.size)
    }

    private fun appOf(kind: Int, tid: String): String {
        val v = tid.toULongOrNull(16) ?: return tid.lowercase()
        val app = when (kind) { 1 -> v and 0x800uL.inv(); 2 -> (v - 0x1000uL) and 0xFFFuL.inv(); else -> v }
        return app.toString(16).padStart(16, '0')
    }

    /** When the last scan finished (the tab scans again when opened a minute or more later). */
    var lastScan = 0L
        private set

    fun scan() {
        if (_state.value.busy) return
        viewModelScope.launch {
            _state.update { it.copy(busy = true, status = Tr.s(R.string.cleanwork_looking_for_game_files), candidates = emptyList(), selected = emptySet()) }
            try {
                val holders = withContext(Dispatchers.IO) { collect() }
                val cands = decide(holders) + withContext(Dispatchers.IO) { leftovers() + partials() }
                if (cands.isEmpty()) {
                    // say what was looked at, so a miss can be told apart from "really nothing"
                    holders.take(30).forEach { h -> log("Checked ${h.label}: " + h.titles.joinToString(", ") { t -> "${when (t.kind) { 0 -> "base"; 1 -> "update"; else -> "DLC" }} ${t.titleId.uppercase()} v${t.version}" }) }
                    if (_state.value.edenUri == null) log(Tr.s(R.string.cleanwork_eden_isn_t_included_pick_it))
                }
                CleanupSummary.set(context, cands.filter { it.preticked }.sumOf { it.frees })
                lastScan = System.currentTimeMillis()
                _state.update {
                    it.copy(
                        candidates = cands, selected = if (com.nszconverter.util.Opts.cleanupTick) cands.filter { c -> c.preticked }.map { c -> c.id }.toSet() else emptySet(), scanned = true, open = emptySet(),
                        status = if (cands.isEmpty()) com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_nothing_to_clean, holders.size) else com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_suggestions_from, cands.size, holders.size),
                    )
                }
            } catch (e: Exception) {
                log("✗ ${e.message}")
                _state.update { it.copy(status = Tr.s(R.string.cleanwork_scan_failed)) }
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }

    private fun collect(): List<Holder> {
        val st = _state.value
        val out = mutableListOf<Holder>()
        val files = mutableListOf<File>()
        (com.nszconverter.util.GlobalFolders.all(context) + st.folders).distinct().forEach { walk(File(it), 0, files) }
        files.sortBy { it.absolutePath }
        val seen = HashSet<String>(); files.retainAll { seen.add(it.canonicalPath) }   // nested folders: each file once
        val tools = com.nszconverter.util.Py.get().getModule("nup_tools")
        val keysErr = if (fileManager.keysFile().exists()) NupNative.loadKeys(fileManager.keysFile().absolutePath) else com.nszconverter.util.Tr.s(com.nszconverter.R.string.jobwork_prod_keys_isn_t_set_up)
        if (keysErr.isNotEmpty() && files.any { it.extension.lowercase() != "nup" }) log(Tr.s(R.string.cleanwork_keys_1_s_game_files_can, keysErr))
        for ((n, f) in files.withIndex()) {
            _state.update { it.copy(status = Tr.s(R.string.cleanwork_reading_1_s_2_s_3, n + 1, files.size, f.name)) }
            val ext = f.extension.lowercase()
            val titles: List<Held> = if (ext == "nup") {
                val r = com.nszconverter.ui.library.LibCache.get(context, f) ?: JSONObject(tools.callAttr("nup_contents", f.absolutePath).toString())
                if (!r.optBoolean("ok")) { log("${f.name}: ${r.optString("error")}"); continue }
                if (r.optBoolean("unfinished")) { log(Tr.s(R.string.cleanwork_1_s_unfinished_packing_or_compressing, f.name)); continue }
                val a = r.getJSONArray("packages")
                (0 until a.length()).map { a.getJSONObject(it) }.map { o -> Held(o.getInt("kind"), o.getString("title_id"), appOf(o.getInt("kind"), o.getString("title_id")), o.getLong("version")) }
            } else {
                if (keysErr.isNotEmpty()) continue
                val ts = com.nszconverter.nup.FileFinder.titlesOf(f.absolutePath)   // probed once per file version, shared with the rest of the app
                if (ts.isEmpty()) { log(Tr.s(R.string.cleanwork_1_s_couldn_t_be_read, f.name)); continue }
                ts.map { t -> Held(t.kind, t.titleId, t.appId, t.version, t.name, t.displayVersion) }
            }
            // a .nup keeping the base game beside its update: what removing it would free
            val kb = if (ext == "nup" && titles.any { it.kind == 0 } && titles.any { it.kind == 1 })
                runCatching { JSONObject(tools.callAttr("kept_base", f.absolutePath).toString()) }.getOrNull()
                    ?.takeIf { it.optBoolean("removable") }?.let { it.getInt("index") to it.getLong("frees") } else null
            if (titles.isNotEmpty()) out += Holder("f:" + f.absolutePath, f.name, ext, f.absolutePath, emptyList(), f.length(), titles, kb)
        }
        // what Eden has installed
        edenTitles = emptyList()
        if (st.edenUri != null && com.nszconverter.tasks.TaskQueue.pending("EDEN")) log(Tr.s(R.string.cleanwork_eden_skipped_eden_jobs_are_still))
        st.edenUri?.takeIf { !com.nszconverter.tasks.TaskQueue.pending("EDEN") }?.let { u ->
            _state.update { it.copy(status = Tr.s(R.string.cleanwork_reading_eden)) }
            runCatching {
                val tree = eden.load(Uri.parse(u)) { msg -> _state.update { it.copy(status = msg) } }
                val r = JSONObject(com.nszconverter.util.Py.get().getModule("eden_export").callAttr("scan", tree.requestJson, fileManager.keysFile().absolutePath).toString())
                if (!r.optBoolean("ok")) error(r.optString("error"))
                val a = r.getJSONArray("titles")
                edenTitles = (0 until a.length()).map { a.getJSONObject(it) }.map { o ->
                    val kind = when (o.getString("type")) { "Base" -> 0; "Update" -> 1; else -> 2 }
                    val ncas = o.optJSONArray("ncas")?.let { x -> (0 until x.length()).map { x.getString(it) } }.orEmpty()
                    Holder("e:" + o.getString("meta_id"), "Eden: ${o.optString("name").ifEmpty { o.getString("app_id") }} ${o.getString("type")} ${o.optString("display_version").ifEmpty { "v" + o.optLong("version") }}",
                        "eden", null, ncas, o.optLong("size"),
                        listOf(Held(kind, o.getString("title_id").lowercase(), o.getString("app_id").lowercase(), o.optLong("version"), o.optString("name"), o.optString("display_version"))))
                }
                out += edenTitles
            }.onFailure { log(Tr.s(R.string.cleanwork_eden_1_s, it.shownMessage())) }
        }
        return out
    }

    /** The rules: see the guide on the Clean up screen. */
    private fun decide(all: List<Holder>): List<Candidate> {
        val out = mutableListOf<Candidate>()
        val nups = all.filter { it.format == "nup" }
        val files = all.filter { it.isFile && it.format != "nup" }
        // a .nup normally leaves the base package out (its update holds the full game), so a base game counts as
        // covered by a .nup holding that game's update too
        // the same title: updates by their game (a .nup may key its update by the game's id, not the update's …800),
        // base and DLC by their own id
        fun same(a: Held, b: Held) = a.kind == b.kind && if (a.kind == 1) a.appId.equals(b.appId, true) else a.titleId.equals(b.titleId, true)
        fun nupWith(t: Held) = nups.firstOrNull { n -> n.titles.any {
            (same(it, t) && it.version >= t.version) ||
                (t.kind == 0 && it.kind == 1 && it.appId.equals(t.titleId, true))
        } }
        fun fileWith(t: Held, except: Holder) = files.firstOrNull { f -> f !== except && f.titles.any { same(it, t) && it.version >= t.version } }
        fun newer(t: Held, except: Holder) = (files + nups).filter { it !== except }.flatMap { h -> h.titles.map { h to it } }
            .filter { (_, o) -> same(o, t) && o.version > t.version }.maxByOrNull { it.second.version }
        val names = all.flatMap { it.titles }.filter { it.name.isNotEmpty() }.associate { it.appId.lowercase() to it.name }
        fun gameOf(h: Holder) = h.titles.firstOrNull()?.let { names[it.appId.lowercase()] ?: it.appId.uppercase() } ?: h.label
        fun ver(t: Held) = t.display.ifEmpty { if (t.version == 0L) "v0" else "v${t.version}" }
        fun kindName(t: Held) = when (t.kind) { 0 -> com.nszconverter.util.Tr.s(com.nszconverter.R.string.library_base_game); 1 -> com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_update_lc); else -> "DLC" }

        val done = mutableSetOf<String>()
        // 1. files: older versions, duplicates, covered by a .nup
        for (f in files.sortedBy { it.path }) {
            if (f.key in done) continue
            // a) every title has a newer version elsewhere (updates, DLC)
            if (f.titles.all { it.kind != 0 } && f.titles.all { newer(it, f) != null }) {
                val (h, t) = newer(f.titles.first(), f)!!
                out += Candidate(f.key, f, Action.DELETE, Tr.s(R.string.cleanwork_older_1_s_2_s_3, kindName(f.titles.first()), ver(f.titles.first()), ver(t), h.label), null, true, gameOf(f), f.size)
                done += f.key; continue
            }
            // b) the same titles and versions in another file: keep the compressed one, else the first
            val twin = files.firstOrNull { o -> o !== o.takeIf { it === f } && o !== f && o.key !in done &&
                o.titles.map { Triple(it.kind, (if (it.kind == 1) it.appId else it.titleId).lowercase(), it.version) }.toSet() == f.titles.map { Triple(it.kind, (if (it.kind == 1) it.appId else it.titleId).lowercase(), it.version) }.toSet() }
            if (twin != null && (!f.compressed || twin.compressed)) {
                out += Candidate(f.key, f, Action.DELETE,
                    if (twin.compressed && !f.compressed) Tr.s(R.string.cleanwork_same_content_as_1_s_compressed, twin.label) else Tr.s(R.string.cleanwork_exact_duplicate_of_1_s, twin.label), null, true, gameOf(f), f.size)
                done += f.key; continue
            }
            // c) covered by a .nup
            val covering = f.titles.map { nupWith(it) }
            if (covering.all { it != null }) {
                val nup = covering.first()!!
                val hasBase = f.titles.any { it.kind == 0 }
                if (!hasBase) {
                    out += Candidate(f.key, f, Action.DELETE, Tr.s(R.string.cleanwork_inside_1_s, nup.label), Tr.s(R.string.cleanwork_eden_can_t_read_nup_files), true, gameOf(f), f.size)
                } else {
                    // with an index of the .nup's update, later updates go in without this file: it's only for Eden / other emulators then
                    val upd = nup.titles.filter { it.kind == 1 }.maxByOrNull { it.version }
                    val indexed = upd != null && com.nszconverter.nup.Kmaps.has(context, upd.appId.lowercase(), upd.version)
                    out += Candidate(f.key, f, Action.DELETE,
                        Tr.s(R.string.cleanwork_base_game_the_game_is_inside, nup.label) + if (indexed) Tr.s(R.string.cleanwork_base_not_needed) else "",
                        Tr.s(R.string.cleanwork_a_nup_leaves_the_base_game) + " " + Tr.s(if (indexed) R.string.cleanwork_base_indexed else R.string.cleanwork_base_needed),
                        false, gameOf(f), f.size, baseFile = true, notNeeded = indexed)
                }
                done += f.key
            }
        }
        // is the game itself anywhere: its base (in a file or installed in Eden), or a .nup of it
        fun gamePresent(app: String) = all.any { h -> h.titles.any { it.kind == 0 && it.titleId.equals(app, true) } } ||
            nups.any { n -> n.titles.any { it.appId.equals(app, true) } }

        // 2. Eden installs
        for (e in all.filter { it.format == "eden" }) {
            val t = e.titles.first()
            val file = fileWith(t, e)
            val nup = nupWith(t)
            when {
                t.kind != 0 && file == null && nup == null && !gamePresent(t.appId) -> out += Candidate(e.key, e, Action.DELETE,
                    Tr.s(R.string.cleanwork_leftover_1_s_the_game_itself, kindName(t)),
                    Tr.s(R.string.cleanwork_if_the_game_s_file_is),
                    true, gameOf(e), e.size)
                file != null && t.kind == 2 && file.titles.none { it.kind != 2 } -> out += Candidate(e.key, e, Action.DELETE, Tr.s(R.string.cleanwork_installed_in_eden_also_in_1, file.label),
                    Tr.s(R.string.cleanwork_dlc_after_removing_it_eden_only),
                    false, gameOf(e), e.size)
                file != null && t.kind == 2 -> out += Candidate(e.key, e, Action.DELETE, Tr.s(R.string.cleanwork_installed_in_eden_also_in_1, file.label),
                    Tr.s(R.string.cleanwork_dlc_that_file_holds_the_game),
                    false, gameOf(e), e.size)
                file != null -> out += Candidate(e.key, e, Action.DELETE, Tr.s(R.string.cleanwork_installed_in_eden_also_in_1, file.label),
                    Tr.s(R.string.cleanwork_eden_can_play_it_from_that), true, gameOf(e), e.size)
                nup != null -> out += Candidate(e.key, e, Action.DELETE, Tr.s(R.string.cleanwork_installed_in_eden_inside_1_s, nup.label),
                    Tr.s(R.string.cleanwork_eden_can_t_read_nup_files_2, kindName(t)) +
                        (if (t.kind == 2) Tr.s(R.string.cleanwork_the_dlc_disappears_in_eden_make) else ".") + Tr.s(R.string.cleanwork_close_eden_before_deleting),
                    false, gameOf(e), e.size)
            }
        }
        // names with "+ n DLCs" after the brackets (before 1.4.2): frontends scraping by title miss them. Ticked: only the name changes
        for (h in all) {
            if (!h.isFile || (h.format != "nup" && h.format != "nsz")) continue
            val f = File(h.path ?: continue)
            val to = com.nszconverter.nup.NupNaming.fixName(f.name) ?: continue
            if (File(f.parentFile, to).exists()) continue
            out += Candidate("r:" + h.key, h, Action.RENAME, Tr.s(R.string.cleanwork_new_name_1_s, to),
                if (h.format == "nup") Tr.s(R.string.cleanwork_rename_nup_warning) else null, true, gameOf(h), 0L)
        }
        // 3. base packages kept in a .nup beside the update (Keep the base package): listed with their space, never ticked
        for (n in nups) {
            val kb = n.keptBase ?: continue
            if (n.key in done || kb.second <= 0) continue
            val base = n.titles.first { it.kind == 0 }
            out += Candidate("b:" + n.key, n, Action.REMOVE_BASE, Tr.s(R.string.cleanwork_kept_base_1_s, ver(base)),
                Tr.s(R.string.cleanwork_kept_base_warning2, base.display.ifEmpty { "v${base.version}" }), false, gameOf(n), kb.second)
        }
        // update files to keep (Settings → Keep update files): the newest of each game, and/or the one its native profile is made for.
        // They stay listed, unticked, so they can still be removed by hand
        val keepNew = com.nszconverter.util.UpdateKeep.keepsNewest(context); val keepNat = com.nszconverter.util.UpdateKeep.keepsNative(context)
        val kept = out.map { cnd ->
            val h = cnd.holder
            val u = h.titles.singleOrNull()?.takeIf { it.kind == 1 && h.isFile } ?: return@map cnd
            val app = u.appId
            val allUpd = all.flatMap { x -> x.titles.filter { it.kind == 1 && it.appId.equals(app, true) } }
            val newest = allUpd.maxOfOrNull { it.version } ?: 0L
            val native = com.nszconverter.nup.GameLists.listed(context, app) &&
                com.nszconverter.nup.GameLists.mismatch(context, app, u.version, u.display.ifEmpty { null }) == null
            val why = listOfNotNull(com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_the_newest_update).takeIf { keepNew && u.version == newest },
                com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_port_version, if (app.startsWith("04")) "Banana Native" else "Peanuts Native").takeIf { keepNat && native })
            if (why.isEmpty()) cnd else cnd.copy(preticked = false, reason = Tr.s(R.string.cleanwork_kept_1_s_settings_keep_update, why.joinToString(" + "), cnd.reason))
        }
        return kept.sortedWith(compareBy({ it.game.lowercase() }, { it.holder.label }))
    }

    // ---------------------------------------------------------------- doing it

    fun toggleOpen(game: String) = _state.update { it.copy(open = if (game in it.open) it.open - game else it.open + game) }

    /** The game's tick: all of its suggestions on, or (when all are on already) all off. */
    fun toggleGame(game: String) = _state.update { st ->
        val ids = st.candidates.filter { it.game == game }.map { it.id }.toSet()
        st.copy(selected = if (st.selected.containsAll(ids)) st.selected - ids else st.selected + ids)
    }

    fun selectAll(on: Boolean) = _state.update { st -> st.copy(selected = if (on) st.candidates.map { it.id }.toSet() else emptySet()) }

    /** Ticks the separate base game files no longer needed for adding updates (their .nup has an index). */
    fun tickUnneededBases() = _state.update { st -> st.copy(selected = st.selected + st.candidates.filter { it.notNeeded }.map { it.id }) }

    fun toggle(id: String) = _state.update { it.copy(selected = if (id in it.selected) it.selected - id else it.selected + id) }

    fun selectedSummary(st: CleanupUiState = _state.value): Pair<Int, Long> {
        val c = st.candidates.filter { it.id in st.selected }
        return c.size to c.sumOf { it.frees }
    }

    /**
     * Deletes the ticked items as a queue job, so every deletion is in History → Logs afterwards (which file, why it was
     * suggested, its size), not only on this screen.
     */
    fun apply() {
        val st = _state.value
        val chosen = st.candidates.filter { it.id in st.selected }
        if (chosen.isEmpty() || st.busy) return
        val remaining = edenTitles
        _state.update { it.copy(busy = true, candidates = emptyList(), selected = emptySet(), scanned = false) }
        log(Tr.s(R.string.cleanwork_deleting_1_s_item_s_see, chosen.size))
        com.nszconverter.tasks.TaskQueue.add("Clean up: ${chosen.size} item(s)", "CLEANUP") {
            val q = com.nszconverter.tasks.TaskQueue
            var freed = 0L
            try {
                withContext(Dispatchers.IO) {
                    for (c in chosen.filter { it.action == Action.RENAME }) {
                        val f = File(c.holder.path ?: continue)
                        val to = com.nszconverter.nup.NupNaming.fixName(f.name) ?: continue
                        val dst = File(f.parentFile, to)
                        if (!dst.exists() && f.renameTo(dst)) q.log("Renamed ${f.absolutePath} → $to") else q.log("✗ Couldn't rename ${f.absolutePath}")
                    }
                    // base packages out of .nups first (an Edit of each; the update in it is the whole game)
                    val bases = chosen.filter { it.action == Action.REMOVE_BASE }
                    val edit = com.nszconverter.util.Py.get().getModule("nup_edit")
                    val json = com.nszconverter.util.Py.get().getModule("json")
                    for ((n, c) in bases.withIndex()) {
                        val f = File(c.holder.path ?: continue)
                        val idx = c.holder.keptBase?.first ?: continue
                        q.progress(n.toFloat() / bases.size.coerceAtLeast(1), com.nszconverter.util.Tr.s(R.string.msg_removing_base, f.name))
                        val before = f.length()
                        val r = JSONObject(edit.callAttr("edit", f.absolutePath, "", json.callAttr("loads", "[$idx]")).toString())
                        if (r.optBoolean("ok")) {
                            val got = (before - f.length()).coerceAtLeast(0)
                            freed += got
                            q.log("Removed the base package from ${f.absolutePath} · ${human(got)}")
                        } else q.log("✗ ${f.name}: ${r.optString("error")}")
                    }
                    val files = chosen.filter { it.action == Action.DELETE && it.holder.isFile }
                    for ((n, c) in files.withIndex()) {
                        q.progress(n.toFloat() / files.size.coerceAtLeast(1), com.nszconverter.util.Tr.s(R.string.msg_deleting_files))
                        val f = File(c.holder.path ?: continue)
                        // an unfinished transfer: always deleted for good, with its resume note
                        if (c.holder.format == "part") { val sz0 = f.length(); com.nszconverter.link.Link.deletePartial(f); if (!f.exists()) { freed += sz0; q.log("Deleted unfinished transfer ${f.absolutePath} · ${human(sz0)}") }; continue }
                        val sz = f.length()
                        val tree = f.isDirectory
                        val szAll = if (tree) f.walkTopDown().filter { it.isFile }.sumOf { it.length() } else sz
                        if (com.nszconverter.util.Opts.cleanup == "trash") {
                            // into Kumquat trash on the same storage (a rename, no copying); emptied by hand on this screen
                            val dst = Trash.put(f)
                            if (dst != null) { freed += szAll; q.log("Moved to trash: ${f.absolutePath} → ${dst.absolutePath} · ${human(szAll)} · ${c.reason}") }
                            else q.log("✗ Couldn't move ${f.absolutePath} to the trash")
                        } else if (if (tree) f.deleteRecursively() else f.delete()) { freed += szAll; q.log("Deleted ${f.absolutePath} · ${human(szAll)} · ${c.reason}") }
                        else q.log("✗ Couldn't delete ${f.absolutePath}")
                    }
                    val edenGone = chosen.filter { it.action == Action.DELETE && it.holder.format == "eden" }.map { it.holder }
                    if (edenGone.isNotEmpty()) {
                        q.progress(0.9f, com.nszconverter.util.Tr.s(R.string.msg_removing_from_eden))
                        // keep NCAs another remaining Eden title still uses
                        val goneKeys = edenGone.map { it.key }.toSet()
                        val stillUsed = remaining.filter { it.key !in goneKeys }.flatMap { it.edenNcas }.map { it.lowercase() }.toSet()
                        val ids = edenGone.flatMap { it.edenNcas }.map { it.lowercase() }.filter { it !in stillUsed }.distinct()
                        edenGone.forEach { q.log("From Eden: ${it.label} · ${human(it.size)}") }
                        val n = eden.deleteNcas(ids)
                        if (n == ids.size) { freed += edenGone.sumOf { it.size }; q.log("Removed ${edenGone.size} item(s) from Eden") }
                        else q.log("⚠ Removed $n of ${ids.size} Eden files — is Eden closed? Was the folder picked with write access?")
                    }
                }
                q.log("Freed about ${human(freed)}")
            } finally {
                _state.update { it.copy(busy = false) }
                scan()
            }
        }
    }

    fun human(b: Long): String = com.nszconverter.util.humanBytesOf(b)
}

/** Kumquat trash: "Kumquat trash" at the top of the file's own storage, so putting a file there is a rename. */
object Trash {
    private fun root(f: File): File {
        val parts = runCatching { f.canonicalPath }.getOrDefault(f.absolutePath).split('/').filter { it.isNotEmpty() }
        val vol = if (parts.getOrNull(1) == "emulated") parts.take(3) else parts.take(2)
        return File("/" + vol.joinToString("/"), "Kumquat trash")
    }

    fun put(f: File): File? {
        val dir = root(f).apply { mkdirs() }
        var dst = File(dir, f.name); var n = 2
        while (dst.exists()) { dst = File(dir, "${f.nameWithoutExtension} ($n)" + (if (f.extension.isEmpty()) "" else ".${f.extension}")); n++ }
        return dst.takeIf { f.renameTo(it) }
    }

    /** Every trash folder on the storages in [folders] (and the phone's). */
    fun dirs(folders: List<String>): List<File> = (folders.map { root(File(it)) } + root(android.os.Environment.getExternalStorageDirectory()))
        .distinctBy { it.absolutePath }.filter { it.isDirectory }

    fun size(folders: List<String>): Long = dirs(folders).sumOf { d -> d.walkTopDown().filter { it.isFile }.sumOf { it.length() } }

    fun empty(folders: List<String>): Long { val s = size(folders); dirs(folders).forEach { it.deleteRecursively() }; return s }
}
