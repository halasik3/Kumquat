package com.nszconverter.ui.cleanup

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
) {
    val compressed get() = format == "nsz" || format == "xcz"
    val isFile get() = format != "eden"
}

enum class Action { DELETE }

data class Candidate(
    val id: String,
    val holder: Holder,
    val action: Action,
    val reason: String,
    val warning: String? = null,
    val preticked: Boolean,
    val game: String,
    val frees: Long,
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
        if (f == null || !f.isDirectory) { log("That folder can't be read as a path. Turn on All files access and pick one on the phone storage or SD card."); return }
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
        // the game folders, plus every folder Kumquat writes to: picked output folders (Eden installs, Convert files…) and the temp folders it noted
        val picked = context.contentResolver.persistedUriPermissions.mapNotNull { com.nszconverter.util.GlobalFolders.treeToPath(it.uri) }
        val noted = com.nszconverter.util.TempDirs.all(context)
        val roots = (com.nszconverter.util.GlobalFolders.all(context) + _state.value.folders + picked + fileManager.workingOutputDir().absolutePath).distinct().map { File(it) }
        val found = LinkedHashMap<String, File>()
        fun look(d: File, depth: Int) {
            val l = d.listFiles() ?: return
            for (f in l) when {
                f.isDirectory && f.name == ".eden_tmp" -> found[f.canonicalPath] = f
                f.isDirectory -> if (depth < 5) look(f, depth + 1)
                f.name.startsWith(".") && f.name.endsWith(".nup.tmp") -> found[f.canonicalPath] = f
            }
        }
        roots.forEach { look(it, 0) }
        noted.map { File(it) }.filter { it.exists() }.forEach { found[it.canonicalPath] = it }
        com.nszconverter.util.TempDirs.forget(context, noted.filter { !File(it).exists() })
        return found.values.map { f ->
            val size = if (f.isDirectory) f.walkTopDown().filter { it.isFile }.sumOf { it.length() } else f.length()
            Candidate("tmp:" + f.absolutePath, Holder("tmp:" + f.absolutePath, f.name, "tmp", f.absolutePath, emptyList(), size, emptyList()), Action.DELETE,
                "Temporary files from a job that was cut off (app closed or phone restarted) — no job is running, so nothing uses them.",
                preticked = true, game = "Kumquat's leftovers", frees = size)
        }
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
            _state.update { it.copy(busy = true, status = "Looking for game files…", candidates = emptyList(), selected = emptySet()) }
            try {
                val holders = withContext(Dispatchers.IO) { collect() }
                val cands = decide(holders) + leftovers()
                if (cands.isEmpty()) {
                    // say what was looked at, so a miss can be told apart from "really nothing"
                    holders.take(30).forEach { h -> log("Checked ${h.label}: " + h.titles.joinToString(", ") { t -> "${when (t.kind) { 0 -> "base"; 1 -> "update"; else -> "DLC" }} ${t.titleId.uppercase()} v${t.version}" }) }
                    if (_state.value.edenUri == null) log("Eden isn't included — pick it above to also find updates / DLC still installed there.")
                }
                CleanupSummary.set(context, cands.filter { it.preticked }.sumOf { it.frees })
                lastScan = System.currentTimeMillis()
                _state.update {
                    it.copy(
                        candidates = cands, selected = cands.filter { c -> c.preticked }.map { c -> c.id }.toSet(), scanned = true, open = emptySet(),
                        status = if (cands.isEmpty()) "Nothing to clean up — ${holders.size} item(s) checked" else "${cands.size} suggestion(s) from ${holders.size} item(s)",
                    )
                }
            } catch (e: Exception) {
                log("✗ ${e.message}")
                _state.update { it.copy(status = "Scan failed") }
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
        val tools = Python.getInstance().getModule("nup_tools")
        val keysErr = if (fileManager.keysFile().exists()) NupNative.loadKeys(fileManager.keysFile().absolutePath) else "prod.keys isn't set up"
        if (keysErr.isNotEmpty() && files.any { it.extension.lowercase() != "nup" }) log("Keys: $keysErr — game files can't be read")
        for ((n, f) in files.withIndex()) {
            _state.update { it.copy(status = "Reading ${n + 1}/${files.size}: ${f.name}") }
            val ext = f.extension.lowercase()
            val titles: List<Held> = if (ext == "nup") {
                val r = com.nszconverter.ui.library.LibCache.get(context, f) ?: JSONObject(tools.callAttr("nup_contents", f.absolutePath).toString())
                if (!r.optBoolean("ok")) { log("${f.name}: ${r.optString("error")}"); continue }
                if (r.optBoolean("unfinished")) { log("${f.name}: unfinished (packing or compressing) — skipped"); continue }
                val a = r.getJSONArray("packages")
                (0 until a.length()).map { a.getJSONObject(it) }.map { o -> Held(o.getInt("kind"), o.getString("title_id"), appOf(o.getInt("kind"), o.getString("title_id")), o.getLong("version")) }
            } else {
                if (keysErr.isNotEmpty()) continue
                val ts = com.nszconverter.nup.FileFinder.titlesOf(f.absolutePath)   // probed once per file version, shared with the rest of the app
                if (ts.isEmpty()) { log("${f.name}: couldn't be read"); continue }
                ts.map { t -> Held(t.kind, t.titleId, t.appId, t.version, t.name, t.displayVersion) }
            }
            if (titles.isNotEmpty()) out += Holder("f:" + f.absolutePath, f.name, ext, f.absolutePath, emptyList(), f.length(), titles)
        }
        // what Eden has installed
        edenTitles = emptyList()
        if (st.edenUri != null && com.nszconverter.tasks.TaskQueue.pending("EDEN")) log("Eden skipped: Eden jobs are still in the queue.")
        st.edenUri?.takeIf { !com.nszconverter.tasks.TaskQueue.pending("EDEN") }?.let { u ->
            _state.update { it.copy(status = "Reading Eden…") }
            runCatching {
                val tree = eden.load(Uri.parse(u)) { msg -> _state.update { it.copy(status = msg) } }
                val r = JSONObject(Python.getInstance().getModule("eden_export").callAttr("scan", tree.requestJson, fileManager.keysFile().absolutePath).toString())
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
            }.onFailure { log("Eden: ${it.message}") }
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
        fun kindName(t: Held) = when (t.kind) { 0 -> "base game"; 1 -> "update"; else -> "DLC" }

        val done = mutableSetOf<String>()
        // 1. files: older versions, duplicates, covered by a .nup
        for (f in files.sortedBy { it.path }) {
            if (f.key in done) continue
            // a) every title has a newer version elsewhere (updates, DLC)
            if (f.titles.all { it.kind != 0 } && f.titles.all { newer(it, f) != null }) {
                val (h, t) = newer(f.titles.first(), f)!!
                out += Candidate(f.key, f, Action.DELETE, "Older ${kindName(f.titles.first())} (${ver(f.titles.first())}) — ${ver(t)} is in ${h.label}", null, true, gameOf(f), f.size)
                done += f.key; continue
            }
            // b) the same titles and versions in another file: keep the compressed one, else the first
            val twin = files.firstOrNull { o -> o !== o.takeIf { it === f } && o !== f && o.key !in done &&
                o.titles.map { Triple(it.kind, (if (it.kind == 1) it.appId else it.titleId).lowercase(), it.version) }.toSet() == f.titles.map { Triple(it.kind, (if (it.kind == 1) it.appId else it.titleId).lowercase(), it.version) }.toSet() }
            if (twin != null && (!f.compressed || twin.compressed)) {
                out += Candidate(f.key, f, Action.DELETE,
                    if (twin.compressed && !f.compressed) "Same content as ${twin.label} (compressed)" else "Exact duplicate of ${twin.label}", null, true, gameOf(f), f.size)
                done += f.key; continue
            }
            // c) covered by a .nup
            val covering = f.titles.map { nupWith(it) }
            if (covering.all { it != null }) {
                val nup = covering.first()!!
                val hasBase = f.titles.any { it.kind == 0 }
                if (!hasBase) {
                    out += Candidate(f.key, f, Action.DELETE, "Inside ${nup.label}", "Eden can't read .nup files — keep this if Eden should still use it.", true, gameOf(f), f.size)
                } else {
                    out += Candidate(f.key, f, Action.DELETE, "Base game — the game is inside ${nup.label}",
                        "A .nup leaves the base game's own data out (the update holds the full game). After deleting this, only Peanuts Native can play it — Eden and other emulators can't.",
                        false, gameOf(f), f.size)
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
                    "Leftover ${kindName(t)} — the game itself is no longer here (not installed in Eden, not in your folders)",
                    "If the game's file is in a folder Clean up doesn't look in, add that folder above first. Close Eden before deleting.",
                    true, gameOf(e), e.size)
                file != null && t.kind == 2 && file.titles.none { it.kind != 2 } -> out += Candidate(e.key, e, Action.DELETE, "Installed in Eden — also in ${file.label}",
                    "DLC: after removing it, Eden only finds this DLC if that file's folder is added as an External Content folder — and a game started from a frontend (Cocoon, Beacon…) skips that folder, so the DLC disappears there. A game .nsz with the DLC inside (.nup → Eden makes one) avoids this. Close Eden before deleting.",
                    false, gameOf(e), e.size)
                file != null && t.kind == 2 -> out += Candidate(e.key, e, Action.DELETE, "Installed in Eden — also in ${file.label}",
                    "DLC: that file holds the game too, so Eden loads this DLC from it once that file is the one you start. Check the DLC shows in the game's Add-ons before deleting. Close Eden first.",
                    false, gameOf(e), e.size)
                file != null -> out += Candidate(e.key, e, Action.DELETE, "Installed in Eden — also in ${file.label}",
                    "Eden can play it from that file instead: add its folder in Eden (external content / game folders). Close Eden before deleting.", true, gameOf(e), e.size)
                nup != null -> out += Candidate(e.key, e, Action.DELETE, "Installed in Eden — inside ${nup.label}",
                    "Eden can't read .nup files: after removing this, Eden plays the game without this ${kindName(t)}" +
                        (if (t.kind == 2) " — the DLC disappears in Eden. Make a game .nsz with the DLC inside first (Repack → Convert files)." else ".") + " Close Eden before deleting.",
                    false, gameOf(e), e.size)
            }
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
            val why = listOfNotNull("the newest update".takeIf { keepNew && u.version == newest },
                "${if (app.startsWith("04")) "Banana Native" else "Peanuts Native"}'s version".takeIf { keepNat && native })
            if (why.isEmpty()) cnd else cnd.copy(preticked = false, reason = "Kept: ${why.joinToString(" and ")} (Settings → Keep update files) · ${cnd.reason}")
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
        log("Deleting ${chosen.size} item(s) — see the Queue; the log stays in History → Logs.")
        com.nszconverter.tasks.TaskQueue.add("Clean up: delete ${chosen.size} item(s)", "CLEANUP") {
            val q = com.nszconverter.tasks.TaskQueue
            var freed = 0L
            try {
                withContext(Dispatchers.IO) {
                    val files = chosen.filter { it.action == Action.DELETE && it.holder.isFile }
                    for ((n, c) in files.withIndex()) {
                        q.progress(n.toFloat() / files.size.coerceAtLeast(1), "Deleting files")
                        val f = File(c.holder.path ?: continue)
                        val sz = f.length()
                        val tree = f.isDirectory
                        val szAll = if (tree) f.walkTopDown().filter { it.isFile }.sumOf { it.length() } else sz
                        if (if (tree) f.deleteRecursively() else f.delete()) { freed += szAll; q.log("Deleted ${f.absolutePath} · ${human(szAll)} · ${c.reason}") }
                        else q.log("✗ Couldn't delete ${f.absolutePath}")
                    }
                    val edenGone = chosen.filter { it.action == Action.DELETE && it.holder.format == "eden" }.map { it.holder }
                    if (edenGone.isNotEmpty()) {
                        q.progress(0.9f, "Removing from Eden")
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
