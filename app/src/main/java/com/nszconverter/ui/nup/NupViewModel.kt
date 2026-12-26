package com.nszconverter.ui.nup

import com.nszconverter.R
import com.nszconverter.util.fail
import com.nszconverter.util.Tr
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.chaquo.python.Python
import com.nszconverter.nup.NupNative
import com.nszconverter.util.FileManager
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import javax.inject.Inject

enum class NupTool { GAME, FOLDER, COMPRESS, EDIT, TO_EDEN }

/**
 * Two game IDs of the same game: equal once the program index and update bits (the last three digits) are
 * dropped and a Switch 2 Edition's program (04…) is read as its Switch 1 application (01…). A Switch 2 Edition
 * is the Switch 1 application with a second program, so its DLC and updates carry the 01… ID.
 */
fun sameGame(a: String?, b: String?): Boolean {
    fun norm(id: String?) = id?.trim()?.lowercase()?.takeIf { it.length == 16 }?.let { (if (it.startsWith("04")) "01" + it.substring(2) else it).dropLast(3) }
    return a.equals(b, true) || (norm(a) != null && norm(a) == norm(b))
}

/** A package inside a .nup (Edit a .nup). kind: 0 base, 1 update, 2 DLC. */
data class NupPkg(val index: Int, val kind: Int, val titleId: String, val version: Long, val display: String, val name: String, val size: Long)

data class GameTitle(val titleId: String, val appId: String, val kind: Int, val version: Long, val name: String, val size: Long, val file: String, val displayVersion: String = "",
    /** A DLC: the oldest game version (update number) it's made for; 0 unknown or none. */
    val required: Long = 0) {
    val kindLabel get() = when (kind) { 0 -> com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_kind_base); 1 -> com.nszconverter.util.Tr.s(com.nszconverter.R.string.library_update); else -> "DLC" }
}

/** A file in Convert files: what's in it, and whether it can be converted. */
data class ConvFile(
    val path: String,
    val info: String,
    val ok: Boolean,
    val isNup: Boolean,
    val appId: String? = null,
    val name: String = "",
    /** One game with its base or update: can become a .nup. */
    val game: Boolean = false,
    val mismatch: String? = null,
)

data class NupUiState(
    val allFiles: Boolean = false,
    val keysOk: Boolean = false,
    val busy: Boolean = false,
    val running: NupTool? = null,
    val phase: String = "",
    val detail: String = "",
    val progress: Float = 0f,
    val log: List<String> = emptyList(),
    // 1. game files -> .nup
    val gameInputs: List<String> = emptyList(),
    val gameTitles: List<GameTitle> = emptyList(),
    val gameOutDir: String? = null,
    /** This game's files found in Download / ROM folders: for Game files and for Edit a .nup. */
    val gameFound: List<GameTitle> = emptyList(),
    /** Updates / DLC installed in Eden, ticked into the build (file = eden:<meta id>, taken out of Eden when the job runs). */
    val gameEden: List<GameTitle> = emptyList(),
    val editFound: List<GameTitle> = emptyList(),
    val finding: Boolean = false,
    val keepBase: Boolean = false,
    val deleteInputs: Boolean = false,
    /** What Game files makes: "nup" (Peanuts / Banana Native), "nsz" (Eden: game + update + DLC in one file) or "both". */
    val gameOutput: String = "nup",
    /** Games not on the .nup game lists, waiting for the user's answer (built as .nsz unless ticked). */
    val unlisted: List<com.nszconverter.ui.components.Unlisted> = emptyList(),
    /** The popup above was asked by Convert files (else by Game files). */
    val unlistedConv: Boolean = false,
    /** Convert files: the picked files, and what a game file becomes: "nup" (a .nup) or "zip" (compress / decompress). */
    val convFiles: List<ConvFile> = emptyList(),
    val convMode: String = "nup",
    /** What a .nup becomes in Convert files: "nsz" (one file for Eden) or "folder" (its files, extracted). */
    val convNupTo: String = "nsz",
    /** Convert files → a folder: which parts of the .nup go out ("base", "updates", "dlc"). */
    val extractParts: Set<String> = setOf("base", "updates", "dlc"),
    /** Unpacking into a folder: the game as it plays (update applied) in one exefs/ + romfs/, instead of base/ updates/ dlc/. */
    val extractMerged: Boolean = false,
    /** Convert files → separate .nsz files: the DLC only, without the game. */
    val nszDlcOnly: Boolean = false,
    /** Convert files → separate .nsz files: the original base game (rebuilt) instead of the game with its update. */
    val nszOrigBase: Boolean = false,
    /** Why that can't be done for the picked files (checked when it's switched on), or null. */
    val nszOrigBaseIssue: String? = null,
    // 2. folder -> .nup
    val folder: String? = null,
    val folders: List<String> = emptyList(),
    val folderOutDir: String? = null,
    val folderDelete: Boolean = true,
    val folderResume: Boolean = false,
    val folderWarning: String? = null,
    // 3. compress a .nup
    val nupFile: String? = null,
    val nupFiles: List<String> = emptyList(),
    val nupResume: Boolean = false,
    /** What Compress a .nup can still do with each picked file (from its table), by path. */
    val nupInfo: Map<String, NupCompInfo> = emptyMap(),
    /** Small-gain files the user ticked to compress anyway. */
    val nupForce: Set<String> = emptySet(),
    val nupSearching: Boolean = false,
    val nupSearchNote: String = "",
    // 5. .nup -> Eden files
    val toEdenFile: String? = null,
    val toEdenOut: String? = null,
    /** The output folder was picked by hand in Convert files: the extracted files folder no longer replaces it. */
    val toEdenOutPicked: Boolean = false,
    val toEdenInfo: String = "",
    val toEdenOk: Boolean = false,
    /** The picked file's titles when it's an NSP/NSZ/XCI/XCZ (made into a .nup); empty for a .nup. */
    val toEdenTitles: List<GameTitle> = emptyList(),
    // 4. edit a .nup
    val editFile: String? = null,
    val editPkgs: List<NupPkg> = emptyList(),
    val editRemove: Set<Int> = emptySet(),
    val editAdd: List<GameTitle> = emptyList(),
    val editAddFiles: List<String> = emptyList(),
    val editBase: String? = null,
    /** A .nup or a dump folder (Switch 2) whose packages are added as they are — no base game file needed. */
    val editSrc: String? = null,
    val editResume: Boolean = false,
    /** Editing an .nsz (or .nsp / .xci): it goes through a .nup on the way and comes back as an .nsz. */
    val editIsNsz: Boolean = false,
    /** A .nup's game programs (2: a Switch 2 Edition's Switch 1 game and Switch 2 program); package index → program index. */
    val editPrograms: Int = 1,
    val editProgramOf: Map<Int, Int> = emptyMap(),
    /** Edit: fold those programs into one base package (for apps that take one only). */
    val editMerge: Boolean = false,
    /** For a .nup: how compressed it is (Compress a .nup's check). */
    val editComp: NupCompInfo? = null,
    /** The .nup's current update (app id, version) and whether its index exists: then an update goes in without the base file. */
    val editHasUpd: Pair<String, Long>? = null,
    val editIndexReady: Boolean = false,
    val editIndexNote: String = "",
    /** DLC inside the .nup made for a newer game version than the edit leaves it with: asked about before queueing. */
    val editDlcAsk: List<NupPkg> = emptyList(),
    val editDlcAskNote: String = "",
    // shared
    val capMb: Int = 64,
)

/** [line] for the file list; [nothing] when there's nothing left to compress; [optional]: a small gain, only when ticked. */
data class NupCompInfo(val line: String, val nothing: Boolean = false, val optional: Boolean = false)

@HiltViewModel
class NupViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val fileManager: FileManager,
    private val prefs: com.nszconverter.data.prefs.PreferencesRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(NupUiState())
    val state = _state.asStateFlow()
    private var work: Job? = null
    private val tools get() = com.nszconverter.util.Py.get().getModule("nup_tools")

    private val prefs2 by lazy { context.getSharedPreferences("settings", android.content.Context.MODE_PRIVATE) }
    init {
        refresh()
        _state.update { it.copy(extractMerged = prefs2.getBoolean("extract_merged", false)) }
        // keys picked in Settings while this screen is kept: the "prod.keys isn't set up" line and the buttons follow at once
        viewModelScope.launch { com.nszconverter.util.KeysChanged.n.collect { refresh() } }
        viewModelScope.launch(Dispatchers.IO) { com.nszconverter.nup.GameLists.refreshAll(context) }
    }

    fun refresh() = _state.update {
        it.copy(allFiles = hasAllFiles(), keysOk = fileManager.keysFile().let { f -> f.isFile && f.length() > 0 })
    }

    private fun hasAllFiles() = Build.VERSION.SDK_INT < Build.VERSION_CODES.R || Environment.isExternalStorageManager()

    /** [en] goes into the job's log (English, for bug reports); [shown] onto the screen, in the app's language. */
    private fun log(en: String, shown: String = en) {
        com.nszconverter.tasks.TaskQueue.log(en)      // inside a queued job: into its log too
        _state.update { it.copy(log = (it.log + shown).takeLast(120)) }
    }

    /** A picked document or tree as a real path (needs All files access to be read there). */
    private fun pathOf(uri: Uri, dir: Boolean): String? {
        val f = fileManager.resolveDocumentToPath(uri, requireExists = false) ?: return null
        return if (dir == f.isDirectory || (!dir && f.isFile)) f.absolutePath else null
    }

    private fun freeAt(path: String): Long = runCatching {
        var f = File(path); while (!f.exists()) f = f.parentFile ?: break
        StatFs(f.absolutePath).availableBytes
    }.getOrDefault(-1L)

    private fun human(b: Long): String = when {
        b >= 1L shl 30 -> "%.2f GB".format(b / (1L shl 30).toDouble())
        b >= 1L shl 20 -> "%.0f MB".format(b / (1L shl 20).toDouble())
        b >= 1L shl 10 -> "%.0f KB".format(b / (1L shl 10).toDouble())
        else -> "$b B"
    }

    // ------------------------------------------------------------ 1. game files -> .nup

    fun pickGameFiles(uris: List<Uri>) {
        val paths = uris.mapNotNull { pathOf(it, dir = false) }
        if (paths.size < uris.size) log("Some files aren't on the phone storage or SD card, or All files access is off — skipped.", Tr.s(R.string.work_some_files_aren_t_on_the))
        addGamePaths(paths)
    }

    fun addGameFound(file: String) = addGamePaths(listOf(file))

    private fun addGamePaths(paths: List<String>) {
        if (paths.isEmpty()) return
        val all = (_state.value.gameInputs + paths).distinct()
        _state.update { it.copy(gameInputs = all, gameTitles = emptyList()) }
        viewModelScope.launch {
            val err = withContext(Dispatchers.IO) { NupNative.loadKeys(fileManager.keysFile().absolutePath) }
            if (err.isNotEmpty()) { log("Keys: $err", Tr.s(R.string.work_keys_1_s, err)); return@launch }
            val titles = withContext(Dispatchers.IO) {
                all.flatMap { p ->
                    val r = NupNative.probe(p)
                    if (r.trimStart().startsWith("{")) { log("${File(p).name}: ${JSONObject(r).optString("error")}"); emptyList() }
                    else JSONArray(r).let { a -> (0 until a.length()).map { i -> a.getJSONObject(i) }.map { o ->
                        GameTitle(o.getString("title_id"), o.getString("app_id"), o.getInt("kind"), o.getLong("version"), o.optString("name"), o.optLong("size"), p, o.optString("display_version"), required = o.optLong("required"))
                    } }
                }
            }
            _state.update { it.copy(gameTitles = titles) }
            if (_state.value.gameOutDir == null) _state.update { it.copy(gameOutDir = com.nszconverter.util.GlobalFolders.switch1(context) ?: File(all.first()).parent) }
            findFor(NupTool.GAME)
        }
    }

    fun clearGame() = _state.update { it.copy(gameInputs = emptyList(), gameTitles = emptyList(), gameEden = emptyList()) }
    fun toggleEden(t: GameTitle) = _state.update { s ->
        s.copy(gameEden = if (s.gameEden.any { it.file == t.file }) s.gameEden.filter { it.file != t.file } else s.gameEden + t)
    }
    fun pickGameOut(uri: Uri) { pathOf(uri, dir = true)?.let { p -> _state.update { it.copy(gameOutDir = p) } } ?: log("That folder can't be written as a path. Pick one on the phone storage or SD card.", Tr.s(R.string.work_that_folder_can_t_be_written)) }
    fun setKeepBase(v: Boolean) = _state.update { it.copy(keepBase = v) }
    fun setDeleteInputs(v: Boolean) = _state.update { it.copy(deleteInputs = v) }
    fun setGameOutput(v: String) = _state.update { it.copy(gameOutput = v) }

    /** A .nup's game as one Eden .nsz next to it (nup_to_nsz). Blocking; run inside launchTool. */
    /** Free space a .nsz from this .nup needs: about the .nup's size, or for DLC only, the DLC's size (plus a margin). */
    private suspend fun nszNeed(nup: File, dlcOnly: Boolean): Long {
        if (!dlcOnly) return nup.length() + (256L shl 20)
        val d = withContext(Dispatchers.IO) { runCatching { JSONObject(editor.callAttr("describe", nup.absolutePath).toString()) }.getOrNull() }
        val a = d?.optJSONArray("packages") ?: return nup.length() + (256L shl 20)
        return (0 until a.length()).map { a.getJSONObject(it) }.filter { it.getInt("kind") == 2 }.sumOf { it.optLong("size") } + (64L shl 20)
    }

    /** [split]: the game in one .nsz and each DLC in its own (else all in one file). */
    private suspend fun makeEdenNsz(nup: File, nupDir: String, split: Boolean = false, outDirOverride: String? = null, dlcOnly: Boolean = false, origBase: Boolean = false): Long {
        val outDir = outDirOverride ?: com.nszconverter.util.GlobalFolders.nszOut(context, nupDir)
        val need = nszNeed(nup, dlcOnly)
        if (freeAt(outDir) < need) { log("⚠ No .nsz for Eden: about ${human(need)} free space needed, ${human(freeAt(outDir))} free.", Tr.s(R.string.work_no_nsz_for_eden_about_1, human(need), human(freeAt(outDir)))); return 0 }
        log("Making the .nsz for Eden from ${nup.name}…", Tr.s(R.string.work_making_the_nsz_for_eden_from, nup.name))
        val threads = com.nszconverter.util.Opts.threadsOr(2, 8)
        val nszLvl = prefs.preferences.first().compressionLevel   // Settings › Compression level
        if (origBase) {
            // the original base game, rebuilt from the kept base package and this phone's saved base bytes; then the DLC on their own
            withContext(Dispatchers.IO) { origBaseIssue(nup) }?.let { fail(it.first, it.second) }
            val gaps = com.nszconverter.nup.BaseGaps.fileFor(context, withContext(Dispatchers.IO) { keptBaseId(nup) }!!)
            val b = pyPoll { JSONObject(com.nszconverter.util.Py.get().getModule("nup_to_nsz").callAttr("rebuild_base", nup.absolutePath, outDir, gaps.absolutePath, nszLvl, threads, fileManager.keysFile().absolutePath).toString()) }
            if (!b.optBoolean("ok")) error(b.optString("error"))
            log("Folder: $outDir")
            val names = (0 until b.getJSONArray("outputs").length()).map { b.getJSONArray("outputs").getString(it) }.toMutableList()
            val hasDlc = withContext(Dispatchers.IO) { nszNeed(nup, true) > (64L shl 20) }
            if (hasDlc) {
                val d = pyPoll { JSONObject(com.nszconverter.util.Py.get().getModule("nup_to_nsz").callAttr("convert", nup.absolutePath, outDir, nszLvl, threads, fileManager.keysFile().absolutePath, true, true, com.chaquo.python.Kwarg("name_style", com.nszconverter.util.Opts.nameStyle), com.chaquo.python.Kwarg("name_taken", com.nszconverter.util.Opts.nameTaken)).toString()) }
                if (d.optBoolean("ok")) d.optJSONArray("outputs")?.let { o -> for (i in 0 until o.length()) names += o.getString(i) }
                else if (!d.optString("error").contains("no DLC")) error(d.optString("error"))
            }
            for (n in names) log("✓ $n · ${human(File(outDir, n).length())}")
            return names.sumOf { File(outDir, it).length() }
        }
        val r = pyPoll { JSONObject(com.nszconverter.util.Py.get().getModule("nup_to_nsz").callAttr("convert", nup.absolutePath, outDir, nszLvl, threads, fileManager.keysFile().absolutePath, split, dlcOnly, com.chaquo.python.Kwarg("name_style", com.nszconverter.util.Opts.nameStyle), com.chaquo.python.Kwarg("name_taken", com.nszconverter.util.Opts.nameTaken)).toString()) }
        if (!r.optBoolean("ok")) error(r.optString("error"))
        val outs = r.optJSONArray("outputs")
        log("Folder: $outDir")
        if (split && outs != null) {
            for (i in 0 until outs.length()) log("✓ ${outs.getString(i)} · ${human(File(outDir, outs.getString(i)).length())}")
            return (0 until outs.length()).sumOf { File(outDir, outs.getString(it)).length() }
        }
        if (outs != null) for (i in 0 until outs.length()) log("✓ ${outs.getString(i)} · ${human(File(outDir, outs.getString(i)).length())} — for Eden: game, update and DLC in one file", Tr.s(R.string.work_1_s_2_s_for_eden, outs.getString(i), human(File(outDir, outs.getString(i)).length())))
        return if (outs == null) 0 else (0 until outs.length()).sumOf { File(outDir, outs.getString(it)).length() }
    }

    /** The picked files' games: one job each (files are grouped by the game they belong to). */
    /** One job per game: its files, plus what's ticked from Eden. A game needs its base or an update from a file (an update from Eden is read against the base). */
    fun gameGroups(st: NupUiState = _state.value): List<List<GameTitle>> {
        fun eden(t: GameTitle) = t.file.startsWith(com.nszconverter.ui.eden.EDEN_PREFIX)
        val fromEden = st.gameEden.filter { e -> st.gameTitles.any { sameGame(it.appId, e.appId) } && !edenCovered(e, st.gameTitles) }
            .map { e -> e.copy(appId = st.gameTitles.first { sameGame(it.appId, e.appId) }.appId) }
        return (st.gameTitles + fromEden).groupBy { it.appId.lowercase() }.values
            .filter { g -> g.any { it.kind == 0 } || g.any { it.kind == 1 && !eden(it) } }
            .map { g ->
                // with something from Eden: the newest of each update / DLC goes in, as From Eden did
                if (g.none(::eden)) g else {
                    val newestUpd = g.filter { it.kind == 1 }.maxOfOrNull { it.version }
                    g.filter { t -> when (t.kind) {
                        1 -> t.version == newestUpd && (eden(t) || g.none { it.kind == 1 && eden(it) && it.version == t.version })
                        2 -> g.none { o -> o.kind == 2 && o.titleId.equals(t.titleId, true) && (o.version > t.version || (o.version == t.version && !eden(o) && eden(t))) }
                        else -> true
                    } }
                }
            }
    }

    /** An Eden install a picked file already has, as new or newer: the file goes in instead. */
    fun edenCovered(e: GameTitle, files: List<GameTitle>) =
        files.any { it.titleId.equals(e.titleId, true) && it.version >= e.version } || (e.kind == 1 && files.any { it.kind == 1 && it.version >= e.version })

    fun cancelUnlisted() = _state.update { it.copy(unlisted = emptyList()) }
    fun answerUnlisted(asNup: Set<String>) {
        val conv = _state.value.unlistedConv
        _state.update { it.copy(unlisted = emptyList(), unlistedConv = false) }
        if (conv) startConvert(asNup) else startGame(asNup)
    }

    /**
     * [asNup]: games off the .nup lists that the user still wants as .nup. Null: not asked yet — when the
     * output includes a .nup and some games aren't listed, ask first ([NupUiState.unlisted]).
     */
    fun startGame(asNup: Set<String>? = null) {
        val st = _state.value
        val outDir = st.gameOutDir ?: return
        val groups = gameGroups(st)
        if (groups.isEmpty()) { log("No game found in those files (an update or DLC alone isn't a game — add the base game file too).", Tr.s(R.string.work_no_game_found_in_those_files)); return }
        fun mism(g: List<GameTitle>): String? {
            val upd = g.filter { it.kind == 1 }.maxByOrNull { it.version }
            return com.nszconverter.nup.GameLists.mismatch(context, g.first().appId, upd?.version, upd?.displayVersion?.ifEmpty { null } ?: g.firstOrNull { it.kind == 0 }?.displayVersion)
        }
        val mismOf = groups.associate { it.first().appId to mism(it) }
        fun off(app: String) = st.gameOutput != "nsz" && (!com.nszconverter.nup.GameLists.listed(context, app) || mismOf[app] != null)
        if (asNup == null) {
            _state.update { it.copy(unlistedConv = false) }
            val ask = groups.filter { off(it.first().appId) }.map { g ->
                com.nszconverter.ui.components.Unlisted(g.first().appId.lowercase(), g.firstOrNull { it.name.isNotEmpty() }?.name ?: g.first().appId.uppercase(),
                    com.nszconverter.nup.GameLists.experimental(context, g.first().appId), supported = com.nszconverter.nup.GameLists.listed(context, g.first().appId),
                    profiles = com.nszconverter.nup.GameLists.profiles(context, g.first().appId.lowercase()), mismatch = mismOf[g.first().appId])
            }
            if (ask.isNotEmpty()) { _state.update { it.copy(unlisted = ask) }; return }
        }
        st.gameTitles.groupBy { it.appId.lowercase() }.values.filter { g -> g.none { it.kind == 0 || it.kind == 1 } }
            .forEach { g -> log("Skipped ${g.first().name.ifEmpty { g.first().appId }}: only DLC, no game file.", Tr.s(R.string.work_skipped_1_s_only_dlc_no, g.first().name.ifEmpty { g.first().appId })) }
        // free space: the .nup can be up to the inputs' size; a .nsz as well needs a second copy until the .nup goes
        val need = groups.sumOf { g ->
            val o = if (off(g.first().appId) && g.first().appId.lowercase() !in asNup.orEmpty()) "nsz" else st.gameOutput
            g.distinctBy { it.file }.sumOf { if (it.file.startsWith(com.nszconverter.ui.eden.EDEN_PREFIX)) it.size else File(it.file).length() } * (if (o == "nup") 1 else 2)
        }
        val names = groups.map { nupNameFor(it) }
        com.nszconverter.tasks.SpaceGuard.check(mapOf(outDir to need), names) { queueGames(st, groups, outDir, asNup, mismOf) }
    }

    private fun queueGames(st: NupUiState, groups: List<List<GameTitle>>, outDir: String, asNup: Set<String>?, mismOf: Map<String, String?>) {
        fun off(app: String) = st.gameOutput != "nsz" && (!com.nszconverter.nup.GameLists.listed(context, app) || mismOf[app] != null)
        for (all in groups) {
            val app = all.first().appId
            // DLC made for a newer game version than this build's update would stop the game starting: left out (their files stay)
            val upd = all.filter { it.kind == 1 }.maxOfOrNull { it.version } ?: 0L
            com.nszconverter.nup.DlcNeeds.remember(context, all.filter { it.kind == 2 }.map { Triple(it.titleId, it.version, it.required) })
            val tooNew = all.filter { it.kind == 2 && it.required > upd }
            tooNew.forEach { log("${it.name.ifEmpty { it.titleId.uppercase() }}: DLC ${it.titleId.uppercase()} left out — it needs game version ${it.required} or newer, this build has ${if (upd > 0) "update v$upd" else "no update"}.", Tr.s(R.string.work_1_s_dlc_2_s_left, it.name.ifEmpty { it.titleId.uppercase() }, it.titleId.uppercase(), it.required, if (upd > 0) "update v$upd" else "no update")) }
            val titles = all - tooNew.toSet()
            val inputs = titles.map { it.file }.distinct()
            val nupName = nupNameFor(titles)
            // a game off the .nup lists: .nsz only, unless the user asked for the .nup anyway
            val output = if (off(app) && app.lowercase() !in asNup.orEmpty()) "nsz" else st.gameOutput
            if (output != st.gameOutput) log("${titles.firstOrNull { it.name.isNotEmpty() }?.name ?: app}: ${if (com.nszconverter.nup.GameLists.experimental(context, app)) "experimental as a .nup" else if (mismOf[app] != null) "other version than its game profile" else "not supported (no game profile for native play)"} — building a .nsz for Eden.", Tr.s(R.string.work_1_s_2_s_building_a, titles.firstOrNull { it.name.isNotEmpty() }?.name ?: app, if (com.nszconverter.nup.GameLists.experimental(context, app)) "experimental as a .nup" else if (mismOf[app] != null) "other version than its game profile" else "not supported (no game profile for native play)"))
            val nszOnly = output == "nsz"
            // .nsz only: the .nup is a hidden step next to it, removed once the .nsz is made
            var nupFinal = File(outDir, nupName)
            // a taken name: the same contents in the detailed styles (skipped); with title-only names, another version of the
            // game: Settings › When the name is taken — replace it once the new one is written, or add a number
            val replaceOld = !nszOnly && nupFinal.exists() && com.nszconverter.util.Opts.nameStyle == "plain" && com.nszconverter.util.Opts.nameTaken == "replace"
            if (!nszOnly && nupFinal.exists() && com.nszconverter.util.Opts.nameStyle == "plain" && com.nszconverter.util.Opts.nameTaken == "number") {
                var i = 2; while (nupFinal.exists()) { nupFinal = File(outDir, nupName.removeSuffix(".nup") + " ($i).nup"); i++ }
            }
            val out = File(outDir, when { nszOnly -> ".$nupName.tmp"; replaceOld -> ".${nupFinal.name}.new"; else -> nupFinal.name })
            if (!nszOnly && !replaceOld && out.exists()) { log("${out.name} exists already in that folder — skipped.", Tr.s(R.string.work_1_s_exists_already_in_that, out.name)); continue }
            val title = (if (nszOnly) nupName.removeSuffix(".nup") + " → .nsz" else nupName) + if (output == "both") " + .nsz" else ""
            launchTool(NupTool.GAME, title) {
                com.nszconverter.tasks.TaskQueue.tag(app, if (nszOnly) null else nupFinal.absolutePath)
                out.takeIf { nszOnly }?.delete()
                val need = titles.sumOf { it.size } / 2
                val free = freeAt(outDir)
                if (free in 0 until need) log("⚠ ${human(free)} free; the .nup could need up to ${human(need)}. It stops cleanly if space runs out.", Tr.s(R.string.work_1_s_free_the_nup_could, human(free), human(need)))
                val tmp = File(context.externalCacheDir ?: context.cacheDir, "nup-unpack").apply { mkdirs() }
                val threads = com.nszconverter.util.Opts.threadsOr(2, 6)
                // ticked from Eden: taken out into temporary files first (beside the output, not among your games), then read like files
                val edenDir = if (inputs.any { it.startsWith(com.nszconverter.ui.eden.EDEN_PREFIX) }) fileManager.scratchFor(File(outDir), "eden_tmp") else null
                val real = mutableMapOf<String, String>()
                try {
                for (p in inputs.filter { it.startsWith(com.nszconverter.ui.eden.EDEN_PREFIX) }) {
                    val t = titles.first { it.file == p }
                    log("Taking ${t.kindLabel} ${t.displayVersion.ifEmpty { "v${t.version}" }} out of Eden…", Tr.s(R.string.work_taking_out_of_eden, t.kindLabel, t.displayVersion.ifEmpty { "v${t.version}" }))
                    com.nszconverter.util.TempDirs.note(context, edenDir!!.absolutePath)
                    real[p] = com.nszconverter.ui.eden.exportFromEden(p.removePrefix(com.nszconverter.ui.eden.EDEN_PREFIX), edenDir).absolutePath
                }
                fun file(p: String) = real[p] ?: p
                val err = NupNative.writeNup(out.absolutePath, inputs.map(::file).toTypedArray(), app, st.keepBase, com.nszconverter.util.Opts.nupLevel, st.capMb.toLong() shl 20, threads, tmp.absolutePath)
                tmp.deleteRecursively()
                if (err.isNotEmpty()) { if (replaceOld) out.delete(); error(err) }
                if (replaceOld) {
                    // the new one is complete: now the older one goes and the new one takes its name
                    val aside = File(outDir, ".${nupFinal.name}.old")
                    if (!nupFinal.renameTo(aside) || !out.renameTo(nupFinal)) { aside.takeIf { it.exists() && !nupFinal.exists() }?.renameTo(nupFinal); error("couldn't replace ${nupFinal.name}") }
                    aside.delete()
                    log("Replaced the older ${nupFinal.name}")
                }
                val out = if (replaceOld) nupFinal else out
                val inSize = inputs.sumOf { File(file(it)).length() }
                if (!nszOnly) { log("✓ ${out.name}: ${human(out.length())} (inputs ${human(inSize)})", Tr.s(R.string.work_1_s_2_s_inputs_3, out.name, human(out.length()), human(inSize))); com.nszconverter.tasks.TaskQueue.sizes(inSize, out.length()) }
                // the update's index (seconds): later updates can then go into this .nup without the base file
                if (!nszOnly) titles.filter { it.kind == 1 }.map { file(it.file) }.distinct().forEach { com.nszconverter.nup.Kmaps.make(context, it) }
                // and the base's bytes outside its files (kept inside the app): later updates then read exact bytes, not guessed ones
                if (!nszOnly) titles.filter { it.kind == 0 }.map { it.file }.distinct().forEach { com.nszconverter.nup.BaseGaps.make(context, it) }
                try {
                    if (output != "nup") makeEdenNsz(out, outDir).let { if (nszOnly && it > 0) com.nszconverter.tasks.TaskQueue.sizes(inSize, it) }
                } finally {
                    if (nszOnly) out.delete()
                }
                if (st.deleteInputs) inputs.filter { !it.startsWith(com.nszconverter.ui.eden.EDEN_PREFIX) }.forEach { p -> if (File(p).delete()) log("Deleted ${File(p).name}", Tr.s(R.string.work_deleted_1_s, File(p).name)) }
                if (real.isNotEmpty()) log("Eden still has its copy of what was taken out; Clean up can free that space.", Tr.s(R.string.work_eden_copy_left))
                } finally { real.values.forEach { File(it).delete() }; edenDir?.takeIf { it.list().isNullOrEmpty() }?.delete() }
            }
        }
        _state.update { it.copy(gameInputs = emptyList(), gameTitles = emptyList(), gameFound = emptyList(), gameEden = emptyList()) }
    }

    /** Peanuts Native's game list says this game/version won't play (null: fine, or not a single game). */
    fun peanutsWarning(st: NupUiState): String? {
        val apps = st.gameTitles.map { it.appId }.distinct()
        if (apps.size != 1) return null
        val upd = st.gameTitles.filter { it.kind == 1 }.maxByOrNull { it.version }
        val ver = upd?.displayVersion ?: st.gameTitles.firstOrNull { it.kind == 0 }?.displayVersion
        return com.nszconverter.nup.GameLists.warning(context, apps.single(), upd?.version, ver)
    }

    fun previewName(st: NupUiState): String? =
        if (st.gameTitles.isEmpty() || st.gameTitles.map { it.appId }.distinct().size != 1) null else nupNameFor(st.gameTitles)

    /** "Title (game + update 1.5.0 + 3 DLCs).nup" from the probed titles. */
    fun nameFor(titles: List<GameTitle>) = nupNameFor(titles)

    private fun nupNameFor(titles: List<GameTitle>): String {
        val name = titles.firstOrNull { it.kind == 0 && it.name.isNotEmpty() }?.name
            ?: titles.firstOrNull { it.name.isNotEmpty() }?.name ?: titles.first().appId.uppercase()
        // an update, else a base that carries one (an .nsz made from a .nup has the update built in)
        val upd = titles.filter { it.kind == 1 }.maxByOrNull { it.version } ?: titles.firstOrNull { it.kind == 0 && it.version > 0 }
        val dlcs = titles.filter { it.kind == 2 }.map { it.titleId.lowercase() }.distinct().size
        return com.nszconverter.nup.NupNaming.fileName(name, upd?.displayVersion, upd?.version, dlcs, titles.first().appId)
    }

    private fun pollNative() {
        com.nszconverter.tasks.Progress.native()?.let { (f, label) -> com.nszconverter.tasks.TaskQueue.progress(f, label) }
        val p = NupNative.progress().split('\t')
        if (p.size == 3) {
            val done = p[1].toLongOrNull() ?: 0; val total = p[2].toLongOrNull() ?: 0
            _state.update { it.copy(phase = stepLabel(p[0]), detail = p[0], progress = if (total > 0) done.toFloat() / total else 0f) }
        }
    }

    private fun stepLabel(step: String) = when {
        step.startsWith("unpack/") -> "Unpacking a solid NSZ"
        step.startsWith("check/") -> "Checking compressed data"
        step.endsWith("/romfs") -> com.nszconverter.util.Tr.s(com.nszconverter.R.string.progress_writing_game_data)
        step.endsWith("/exefs") -> com.nszconverter.util.Tr.s(com.nszconverter.R.string.progress_writing_code)
        step == "toc" -> com.nszconverter.util.Tr.s(com.nszconverter.R.string.progress_finishing)
        step == "probe" -> com.nszconverter.util.Tr.s(com.nszconverter.R.string.progress_reading_files)
        else -> step
    }

    // ------------------------------------------------------------ 2. folder -> .nup

    fun pickFolder(uri: Uri) {
        val p = pathOf(uri, dir = true) ?: run { log("That folder can't be read as a path. Turn on All files access, and pick a folder on the phone storage or SD card.", Tr.s(R.string.work_that_folder_can_t_be_read)); return }
        _state.update { it.copy(folder = p, folders = (it.folders + p).distinct(), folderOutDir = it.folderOutDir ?: com.nszconverter.util.GlobalFolders.switch2(context) ?: File(p).parent, folderWarning = null) }
        checkFolderResume()
        viewModelScope.launch {
            // a folder that holds game dumps rather than being one (e.g. the one above FEFW): each dump inside, packed on its own
            val inside = withContext(Dispatchers.IO) {
                runCatching { JSONObject(tools.callAttr("find_dumps", p).toString()).optJSONArray("dumps") }.getOrNull()
                    ?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()
            }
            if (inside.isNotEmpty() && inside != listOf(p)) {
                _state.update { it.copy(folder = inside.first(), folders = (it.folders - p + inside).distinct(),
                    folderOutDir = if (it.folderOutDir == File(p).parent) p else it.folderOutDir) }
                log("${File(p).name} isn't a game dump itself: found ${inside.size} inside — ${inside.joinToString(", ") { File(it).name }}. Each becomes its own .nup.",
                    Tr.s(R.string.work_dumps_inside, File(p).name, inside.size, inside.joinToString(", ") { File(it).name }))
            }
        }
        viewModelScope.launch {
            val w = withContext(Dispatchers.IO) {
                runCatching {
                    val r = JSONObject(tools.callAttr("folder_info", p).toString())
                    if (!r.optBoolean("ok")) return@runCatching com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_n_not_dump, r.optString("error"))
                    val a = r.getJSONArray("packages")
                    val pk = (0 until a.length()).map { a.getJSONObject(it) }
                    val app = (pk.firstOrNull { it.getInt("kind") == 0 } ?: pk.firstOrNull())?.getString("title_id") ?: return@runCatching null
                    val upd = pk.filter { it.getInt("kind") == 1 }.maxByOrNull { it.getLong("version") }
                    com.nszconverter.nup.GameLists.warning(context, app, upd?.getLong("version"),
                        (upd ?: pk.firstOrNull { it.getInt("kind") == 0 })?.optString("display_version"))
                }.getOrNull()
            }
            // only while that folder is still the one picked (a folder of several dumps is replaced by the dumps inside)
            _state.update { if (p in it.folders) it.copy(folderWarning = w) else it }
        }
    }

    fun pickFolderOut(uri: Uri) { pathOf(uri, dir = true)?.let { p -> _state.update { it.copy(folderOutDir = p) }; checkFolderResume() } }
    fun setFolderDelete(v: Boolean) = _state.update { it.copy(folderDelete = v) }

    private fun folderOut(): File? {
        val st = _state.value
        val src = st.folder ?: return null
        val dir = st.folderOutDir ?: return null
        return File(dir, fileManager.sanitizeFileName(File(src).name) + ".nup")
    }

    private fun checkFolderResume() {
        val out = folderOut() ?: return
        val r = runCatching { tools.callAttr("unfinished", out.absolutePath).toString() }.getOrDefault("")
        _state.update { it.copy(folderResume = r == "pack") }
    }

    fun clearFolders() = _state.update { it.copy(folders = emptyList(), folder = null, folderWarning = null, folderResume = false) }

    fun startFolder() {
        val st = _state.value
        val dir = st.folderOutDir ?: return
        for (src in st.folders) {
            val out = File(dir, fileManager.sanitizeFileName(File(src).name) + ".nup")
            if (out.absolutePath.startsWith(File(src).absolutePath + "/")) { log("${File(src).name}: put the .nup outside the folder being packed — skipped.", Tr.s(R.string.work_1_s_put_the_nup_outside, File(src).name)); continue }
            launchTool(NupTool.FOLDER, "${File(src).name} → .nup") {
                com.nszconverter.tasks.TaskQueue.markResumable()
                val r = pyPoll { JSONObject(tools.callAttr("pack_folder", src, out.absolutePath, com.nszconverter.util.Opts.nupLevel, st.capMb.toLong() shl 20, st.folderDelete, 4).toString()) }
                if (!r.optBoolean("ok")) error(r.optString("error"))
                log("✓ ${out.name}: ${human(r.optLong("bytes"))} from ${human(r.optLong("original"))}${if (r.optBoolean("resumed")) " (resumed)" else ""}", Tr.s(R.string.work_1_s_2_s_from_3, out.name, human(r.optLong("bytes")), human(r.optLong("original")), if (r.optBoolean("resumed")) " (resumed)" else ""))
                com.nszconverter.tasks.TaskQueue.sizes(r.optLong("original"), r.optLong("bytes"))
                if (st.folderDelete) log("The dump folder's files were removed as they were packed.", Tr.s(R.string.work_the_dump_folder_s_files_were))
            }
        }
        _state.update { it.copy(folders = emptyList(), folder = null, folderResume = false) }
    }

    // ------------------------------------------------------------ 3. compress a .nup

    fun pickNups(uris: List<Uri>) {
        addNups(uris.mapNotNull { u -> pathOf(u, dir = false) ?: run { log("${fileManager.queryDisplayName(u) ?: "A file"} can't be read as a path — pick it on the phone storage or SD card.", Tr.s(R.string.work_1_s_can_t_be_read, fileManager.queryDisplayName(u) ?: "A file")); null } })
    }

    /** Library → Edit / Compress with a file already picked. Once. */
    fun takeLaunch(tool: NupTool) {
        when (tool) {
            NupTool.EDIT -> com.nszconverter.ui.library.NupLaunch.edit?.let { com.nszconverter.ui.library.NupLaunch.edit = null; openEdit(it) }
            NupTool.COMPRESS -> com.nszconverter.ui.library.NupLaunch.compress?.let { com.nszconverter.ui.library.NupLaunch.compress = null; addNups(listOf(it)) }
            NupTool.GAME -> {
                com.nszconverter.ui.library.NupLaunch.game?.let { com.nszconverter.ui.library.NupLaunch.game = null; addGamePaths(listOf(it)) }
                com.nszconverter.ui.library.NupLaunch.games?.let { com.nszconverter.ui.library.NupLaunch.games = null; addGamePaths(it) }
            }
            NupTool.TO_EDEN -> com.nszconverter.ui.library.NupLaunch.extract?.let { com.nszconverter.ui.library.NupLaunch.extract = null; addConvPath(it, "folder") }
            else -> {}
        }
    }

    private fun addNups(paths: List<String>) {
        val ps = paths
            .filter { p -> p.endsWith(".nup", true).also { if (!it) log("${File(p).name} isn't a .nup — skipped.", Tr.s(R.string.work_1_s_isn_t_a_nup, File(p).name)) } }
        _state.update { it.copy(nupFiles = (it.nupFiles + ps).distinct(), nupFile = (it.nupFiles + ps).firstOrNull()) }
        viewModelScope.launch {
            for (p in ps.filter { it !in _state.value.nupInfo }) {
                _state.update { it.copy(nupInfo = it.nupInfo + (p to NupCompInfo(com.nszconverter.util.Tr.s(R.string.msg_checking)))) }
                val i = withContext(Dispatchers.IO) { compInfo(p) }
                _state.update { it.copy(nupInfo = it.nupInfo + (p to i)) }
            }
        }
    }

    /** Looks through the searched folders for .nups that can still be compressed and lists them. */
    fun findUncompressed() {
        if (_state.value.nupSearching) return
        _state.update { it.copy(nupSearching = true, nupSearchNote = com.nszconverter.util.Tr.s(com.nszconverter.R.string.libwork_looking_in_1_s, com.nszconverter.nup.FileFinder.summary(context))) }
        viewModelScope.launch {
            val found = withContext(Dispatchers.IO) {
                com.nszconverter.nup.FileFinder.nups(context).map { it.absolutePath }
                    .filter { it !in _state.value.nupFiles }
                    .map { it to compInfo(it) }
            }
            val todo = found.filter { !it.second.nothing }
            _state.update { st ->
                st.copy(
                    nupFiles = st.nupFiles + todo.map { it.first }, nupFile = (st.nupFiles + todo.map { it.first }).firstOrNull(),
                    nupInfo = st.nupInfo + todo, nupSearching = false,
                    nupSearchNote = when {
                        found.isEmpty() -> com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_n_none_found, com.nszconverter.nup.FileFinder.summary(context))
                        todo.isEmpty() -> com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_n_all_compressed, found.size)
                        else -> {
                            val small = todo.count { it.second.optional }
                            com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_n_found_worth, todo.size - small) + (if (small > 0) ", " + com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_n_small_gain, small) else "") +
                                (if (found.size > todo.size) " · " + com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_n_already_n, found.size - todo.size) else "") + " — " + com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_n_listed_below)
                        }
                    },
                )
            }
        }
    }

    fun clearNups() = _state.update { it.copy(nupFiles = emptyList(), nupFile = null, nupInfo = emptyMap(), nupForce = emptySet(), nupSearchNote = "") }

    fun toggleForce(p: String) = _state.update { it.copy(nupForce = if (p in it.nupForce) it.nupForce - p else it.nupForce + p) }

    fun removeNup(p: String) = _state.update { st ->
        val l = st.nupFiles - p
        st.copy(nupFiles = l, nupFile = l.firstOrNull(), nupInfo = st.nupInfo - p, nupForce = st.nupForce - p)
    }

    /** Compressing rewrites the whole file: worth it by default when it saves at least this much, or [WORTH_PART] of the file. */
    private val WORTH = 500L shl 20
    private val WORTH_PART = 0.15

    /** Reads only the .nup's table: how much is raw and small enough to compress. Blocking. */
    private fun compInfo(p: String): NupCompInfo {
        val r = runCatching { JSONObject(tools.callAttr("compress_info", p, _state.value.capMb.toLong() shl 20).toString()) }
            .getOrElse { return NupCompInfo(com.nszconverter.util.Tr.s(R.string.msg_couldn_t_read_it_1_s, it.message)) }
        if (!r.optBoolean("ok")) return NupCompInfo(com.nszconverter.util.Tr.s(R.string.msg_couldn_t_read_it_1_s, r.optString("error")))
        when (r.optString("unfinished")) {
            "inplace" -> return NupCompInfo(com.nszconverter.util.Tr.s(R.string.msg_compressing_was_stopped_partway_this_continues))
            "pack" -> return NupCompInfo(com.nszconverter.util.Tr.s(R.string.msg_this_nup_wasn_t_finished_being), nothing = true)
        }
        val comp = r.optLong("compressible"); val done = r.optLong("compressed"); val big = r.optLong("big")
        val bigNote = if (big > 0) " · " + com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_n_big_raw, human(big), _state.value.capMb) else ""
        return when {
            comp == 0L -> NupCompInfo(com.nszconverter.util.Tr.s(R.string.msg_already_compressed), nothing = true)
            else -> {
                val saved = r.optLong("saved"); val total = r.optLong("total").coerceAtLeast(1)
                val pct = (saved * 100 / total).toInt()
                val what = if (done == 0L) com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_not_compressed_cap) else com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_partly_compressed_cap)
                if (saved >= WORTH || saved >= total * WORTH_PART) NupCompInfo(com.nszconverter.util.Tr.s(R.string.msg_1_s_saves_2_s_3, what, human(saved), pct))
                else NupCompInfo(com.nszconverter.util.Tr.s(R.string.msg_1_s_only_2_s_3, what, human(saved), pct), optional = true)
            }
        }
    }

    fun startCompress() {
        val st = _state.value
        for (p in st.nupFiles) {
            val f = File(p)
            if (st.nupInfo[p]?.nothing == true) { log("${f.name}: ${st.nupInfo[p]?.line} — skipped.", Tr.s(R.string.work_1_s_2_s_skipped, f.name, st.nupInfo[p]?.line)); continue }
            if (st.nupInfo[p]?.optional == true && p !in st.nupForce) { log("${f.name}: small gain, not ticked — skipped.", Tr.s(R.string.work_1_s_small_gain_not_ticked, f.name)); continue }
            launchTool(NupTool.COMPRESS, "Compress ${f.name}") {
                // checked again here: the file may have been compressed by an earlier job in the queue
                compInfo(p).let { if (it.nothing) { log("${f.name}: ${it.line} — nothing to do.", Tr.s(R.string.work_1_s_2_s_nothing_to, f.name, it.line)); return@launchTool } }
                val resume = runCatching { tools.callAttr("unfinished", p).toString() }.getOrDefault("") == "inplace"
                val inPlace = resume || freeAt(f.parent ?: p) < f.length() + (256L shl 20)
                if (inPlace) com.nszconverter.tasks.TaskQueue.markResumable()
                log(if (inPlace) "Not enough free space for a second copy: compressing inside the file. Don't open the game until it's done; if it stops, add it again to continue."
                    else "Writing a compressed copy, then replacing the original.",
                    if (inPlace) com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_n_inplace)
                    else com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_n_copy))
                val r = pyPoll {
                    JSONObject(
                        if (inPlace) tools.callAttr("compress_nup_inplace", p, com.nszconverter.util.Opts.nupLevel, st.capMb.toLong() shl 20, com.nszconverter.util.Opts.threadsOr(4, 4)).toString()
                        else tools.callAttr("compress_nup", p, p, com.nszconverter.util.Opts.nupLevel, st.capMb.toLong() shl 20, com.nszconverter.util.Opts.threadsOr(4, 4)).toString(),
                    )
                }
                if (!r.optBoolean("ok")) error(r.optString("error"))
                log("✓ ${f.name}: ${human(r.optLong("before"))} → ${human(r.optLong("after"))}")
                com.nszconverter.tasks.TaskQueue.sizes(r.optLong("before"), r.optLong("after"))
            }
        }
        _state.update { it.copy(nupFiles = emptyList(), nupFile = null, nupInfo = emptyMap(), nupForce = emptySet()) }
    }

    // ------------------------------------------------------------ 5. .nup -> files for Eden

    fun pickConvFiles(uris: List<Uri>) {
        val paths = uris.mapNotNull { pathOf(it, dir = false) }
        if (paths.size < uris.size) log("Some files aren't on the phone storage or SD card, or All files access is off — skipped.", Tr.s(R.string.work_some_files_aren_t_on_the))
        val ok = paths.filter { File(it).extension.lowercase() in setOf("nup", "nsz", "nsp", "xci", "xcz") }
        if (ok.size < paths.size) log("Only .nup, .nsz, .nsp, .xci and .xcz files can be converted — the others were skipped.", Tr.s(R.string.work_only_nup_nsz_nsp_xci_and))
        if (ok.isEmpty()) return
        viewModelScope.launch {
            val added = withContext(Dispatchers.IO) { ok.filter { p -> _state.value.convFiles.none { it.path == p } }.map { describeConv(it) } }
            _state.update { it.copy(convFiles = it.convFiles + added, toEdenOut = convOut(it, it.convNupTo, com.nszconverter.util.GlobalFolders.convOut(context) ?: com.nszconverter.util.GlobalFolders.switch1(context) ?: File(ok.first()).parent)) }
        }
    }

    fun removeConvFile(path: String) = _state.update { it.copy(convFiles = it.convFiles.filter { f -> f.path != path }) }
    fun clearConvFiles() = _state.update { it.copy(convFiles = emptyList()) }
    fun setConvMode(m: String) = _state.update {
        val ex = com.nszconverter.util.GlobalFolders.extract(context)
        it.copy(convMode = m, toEdenOut = if (!it.toEdenOutPicked && m == "folder" && ex != null) ex else it.toEdenOut)
    }
    fun setExtractMerged(v: Boolean) {
        prefs2.edit().putBoolean("extract_merged", v).apply()
        _state.update { it.copy(extractMerged = v) }
    }
    fun setConvNupTo(m: String) = _state.update {
        // a folder for extracted files, when one is set, becomes the output (the picker can still change it)
        val ex = com.nszconverter.util.GlobalFolders.extract(context)
        val out = when {
            it.toEdenOutPicked -> it.toEdenOut
            m == "folder" || m == "split" -> ex ?: it.toEdenOut
            ex != null && it.toEdenOut == ex -> com.nszconverter.util.GlobalFolders.switch1(context) ?: it.convFiles.firstOrNull()?.let { f -> File(f.path).parent } ?: it.toEdenOut
            else -> it.toEdenOut
        }
        it.copy(convNupTo = m, toEdenOut = out)
    }
    fun setNszDlcOnly(v: Boolean) = _state.update { it.copy(nszDlcOnly = v, nszOrigBase = if (v) false else it.nszOrigBase) }

    fun setNszOrigBase(v: Boolean) {
        _state.update { it.copy(nszOrigBase = v, nszDlcOnly = if (v) false else it.nszDlcOnly, nszOrigBaseIssue = null) }
        if (!v) return
        viewModelScope.launch {
            val issues = withContext(Dispatchers.IO) { _state.value.convFiles.filter { it.isNup }.mapNotNull { f -> origBaseIssue(File(f.path))?.second } }
            _state.update { it.copy(nszOrigBaseIssue = issues.firstOrNull()) }
        }
    }

    /** The base package's title id of a .nup that keeps one, or null. */
    private fun keptBaseId(nup: File): String? = runCatching {
        val a = JSONObject(com.nszconverter.util.Py.get().getModule("nup_tools").callAttr("nup_contents", nup.absolutePath).toString()).getJSONArray("packages")
        (0 until a.length()).map { a.getJSONObject(it) }.filter { it.getInt("kind") == 0 }.singleOrNull()?.getString("title_id")
    }.getOrNull()

    /** Why the original base can't be rebuilt from this .nup on this phone (English, shown), or null. */
    private fun origBaseIssue(nup: File): Pair<String, String>? {
        val id = keptBaseId(nup) ?: return "${nup.name} doesn't keep its base package: the original base can't be rebuilt from it." to Tr.s(R.string.work_orig_base_no_base, nup.name)
        if (com.nszconverter.nup.BaseGaps.fileFor(context, id).length() <= 24)
            return "${nup.name}: this phone has no saved bytes of the base game, so it can't be rebuilt exactly." to Tr.s(R.string.work_orig_base_no_gaps, nup.name)
        return null
    }
    fun toggleExtractPart(part: String) = _state.update { s ->
        // with Update applied, "game" stands for base + updates together
        val keys = if (part == "game") setOf("base", "updates") else setOf(part)
        val on = keys.any { it in s.extractParts }
        s.copy(extractParts = if (on) s.extractParts - keys else s.extractParts + keys)
    }

    /** Library → Extract: Convert files with this .nup picked, set to a folder. */
    private fun addConvPath(p: String, nupTo: String) {
        viewModelScope.launch {
            val added = withContext(Dispatchers.IO) { listOf(p).filter { q -> _state.value.convFiles.none { it.path == q } }.map { describeConv(it) } }
            _state.update { it.copy(convFiles = it.convFiles + added, convNupTo = nupTo, toEdenOut = convOut(it, nupTo, File(p).parent)) }
        }
    }

    /** What a picked file holds (blocking). */
    private fun describeConv(p: String): ConvFile {
        val f = File(p)
        if (f.extension.lowercase() == "nup") {
            val r = JSONObject(com.nszconverter.util.Py.get().getModule("nup_to_nsz").callAttr("describe", p).toString())
            return when {
                !r.optBoolean("ok") -> ConvFile(p, r.optString("error"), false, true)
                !r.optBoolean("has_game") -> ConvFile(p, com.nszconverter.util.Tr.s(R.string.msg_only_dlc_in_it_eden_needs), false, true)
                else -> ConvFile(p, buildString {
                    append(com.nszconverter.util.Tr.s(R.string.msg_nsz)).append(r.optString("title").ifEmpty { com.nszconverter.util.Tr.s(R.string.msg_game) })
                    r.optString("update").takeIf { it.isNotEmpty() }?.let { append(com.nszconverter.util.Tr.s(R.string.msg_update_1_s_built_in, it)) }
                    val d = r.optInt("dlc"); if (d > 0) append(com.nszconverter.util.Tr.s(R.string.msg_1_s_dlc, d))
                }, true, true)
            }
        }
        val err = NupNative.loadKeys(fileManager.keysFile().absolutePath)
        if (err.isNotEmpty()) return ConvFile(p, com.nszconverter.util.Tr.s(R.string.msg_keys_1_s, err), false, false)
        val r = NupNative.probe(p)
        if (r.trimStart().startsWith("{")) return ConvFile(p, JSONObject(r).optString("error"), false, false)
        val t = JSONArray(r).let { a -> (0 until a.length()).map { i -> a.getJSONObject(i) }.map { o ->
            GameTitle(o.getString("title_id"), o.getString("app_id"), o.getInt("kind"), o.getLong("version"), o.optString("name"), o.optLong("size"), p, o.optString("display_version"), required = o.optLong("required"))
        } }
        val apps = t.map { it.appId }.distinct()
        val game = apps.size == 1 && t.any { it.kind == 0 || it.kind == 1 }
        val upd = t.filter { it.kind == 1 }.maxByOrNull { it.version }
        val name = t.firstOrNull { it.name.isNotEmpty() }?.name ?: apps.firstOrNull()?.uppercase().orEmpty()
        val info = when {
            t.isEmpty() -> com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_n_no_game)
            apps.size > 1 -> com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_n_more_games)
            !game -> com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_n_only_dlc)
            else -> name + (upd?.let { " · " + com.nszconverter.util.Tr.s(com.nszconverter.R.string.library_update_1_s, it.displayVersion.ifEmpty { "v${it.version}" }) } ?: "") + t.count { it.kind == 2 }.let { if (it > 0) " · " + com.nszconverter.util.Tr.s(com.nszconverter.R.string.tools_1_s_dlc, it) else "" }
        }
        val mism = if (game) com.nszconverter.nup.GameLists.mismatch(context, apps.single(), upd?.version, upd?.displayVersion?.ifEmpty { null } ?: t.firstOrNull { it.kind == 0 }?.displayVersion) else null
        return ConvFile(p, info, t.isNotEmpty(), false, apps.singleOrNull()?.lowercase(), name, game, mism)
    }

    /**
     * Convert files: a .nup becomes one .nsz; a game file becomes a .nup ("nup") or is compressed / decompressed ("zip").
     * [asNup]: as in [startGame] — games that may not play as .nup are asked about first; unticked ones are compressed
     * (an .nsp / .xci) or left as they are (an .nsz / .xcz).
     */
    fun startConvert(asNup: Set<String>? = null) {
        val st = _state.value
        val out = st.toEdenOut ?: return
        val files = st.convFiles.filter { it.ok }
        if (files.isEmpty()) return
        val toNup = st.convMode == "nup"
        fun ask(f: ConvFile) = toNup && !f.isNup && f.game && f.appId != null && (!com.nszconverter.nup.GameLists.listed(context, f.appId) || f.mismatch != null)
        if (asNup == null) {
            val q = files.filter { ask(it) }.map { f ->
                com.nszconverter.ui.components.Unlisted(f.path, "${f.name}\n${File(f.path).name}", com.nszconverter.nup.GameLists.experimental(context, f.appId!!),
                    supported = com.nszconverter.nup.GameLists.listed(context, f.appId), profiles = com.nszconverter.nup.GameLists.profiles(context, f.appId), mismatch = f.mismatch)
            }
            if (q.isNotEmpty()) { _state.update { it.copy(unlisted = q, unlistedConv = true) }; return }
        }
        val keys = fileManager.keysFile().absolutePath
        // game files into a folder: one job per game, all its files together (an update is read against its base)
        if (st.convMode == "folder") {
            files.filter { !it.isNup }.groupBy { it.appId }.forEach { (app, fs) ->
                if (app == null || fs.none { it.game }) { fs.forEach { f -> log("${File(f.path).name}: ${f.info} — skipped. Unpack a game's files together: base, update and DLC.", Tr.s(R.string.work_unpack_skipped, File(f.path).name, f.info)) }; return@forEach }
                val label = fs.firstOrNull { it.game }?.name?.ifEmpty { null } ?: File(fs[0].path).nameWithoutExtension
                launchTool(NupTool.TO_EDEN, "$label → folder") {
                    com.nszconverter.tasks.RepackOps.unpackGame(fs.map { File(it.path) }, out, keys, context.externalCacheDir ?: context.cacheDir, st.extractParts, st.extractMerged)
                }
            }
        }
        for (f in files) {
            if (st.convMode == "folder" && !f.isNup) continue
            val file = File(f.path)
            val ext = file.extension.lowercase()
            when {
                f.isNup && st.convNupTo == "folder" -> launchTool(NupTool.TO_EDEN, "${file.name} → folder") {
                    com.nszconverter.tasks.RepackOps.extract(file, out, st.extractParts, st.extractMerged)
                }
                f.isNup -> launchTool(NupTool.TO_EDEN, "${file.name} → .nsz" + when {
                    st.convNupTo == "split" && st.nszDlcOnly -> " (DLC only)"
                    st.convNupTo == "split" && st.nszOrigBase -> " (original base game)"
                    st.convNupTo == "split" -> " (separate files)"
                    else -> ""
                }) {
                    val split = st.convNupTo == "split"
                    val dlcOnly = split && st.nszDlcOnly
                    // separate files: in the extracted files folder when one is set (unless an output was picked by hand)
                    val sepOut = if (split) (if (st.toEdenOutPicked) out else com.nszconverter.util.GlobalFolders.extract(context)) else null
                    // the space check is for the folder the files really go to, and for what is really written
                    val dir = sepOut ?: com.nszconverter.util.GlobalFolders.nszOut(context, out)
                    val need = nszNeed(file, dlcOnly)
                    if (freeAt(dir) in 0 until need) fail("Not enough free space in ${File(dir).name}: about ${human(need)} needed, ${human(freeAt(dir))} free.", Tr.s(R.string.work_not_enough_free_space_in_1, File(dir).name, human(need), human(freeAt(dir))))
                    makeEdenNsz(file, out, split = split, outDirOverride = sepOut, dlcOnly = dlcOnly, origBase = split && st.nszOrigBase)
                }
                toNup && f.game && !(ask(f) && f.path !in asNup.orEmpty()) ->
                    launchTool(NupTool.TO_EDEN, "${file.name} → .nup") {
                        com.nszconverter.tasks.RepackOps.toNup(file, out, keys, context.externalCacheDir ?: context.cacheDir, st.capMb)
                    }
                toNup && !f.game -> log("${file.name}: ${f.info} — no .nup can be made of it; skipped.", Tr.s(R.string.work_1_s_2_s_no_nup, file.name, f.info))
                ext in setOf("nsp", "xci") || !toNup -> {
                    val compress = ext in setOf("nsp", "xci")
                    launchTool(NupTool.TO_EDEN, "${file.name} → .${com.nszconverter.util.Formats.extensionOf(com.nszconverter.util.Formats.outputName(file.name))}") {
                        val p = prefs.preferences.first()
                        com.nszconverter.tasks.RepackOps.zip(file, out, keys, compress, p.compressionLevel, p.verifyIntegrity)
                    }
                }
                else -> log("${file.name}: kept as it is (already compressed for Eden).", Tr.s(R.string.work_1_s_kept_as_it_is, file.name))
            }
        }
        _state.update { it.copy(convFiles = emptyList()) }
    }

    /** Convert files' output: a folder picked by hand stays; else, a .nup going to a folder goes to the extracted files folder when one is set. */
    private fun convOut(st: NupUiState, mode: String, fallback: String?): String? {
        if (st.toEdenOutPicked) return st.toEdenOut ?: fallback
        if (mode == "folder" || mode == "split") com.nszconverter.util.GlobalFolders.extract(context)?.let { return it }
        return st.toEdenOut ?: fallback
    }

    /** A folder picked here is remembered: for a .nup to a folder / separate files it becomes the extracted files folder
     *  (the same one as in setup), otherwise Convert files' own last folder. */
    fun pickToEdenOut(uri: Uri) { pathOf(uri, dir = true)?.let { p ->
        val st = _state.value
        if ((st.convFiles.any { it.isNup } && (st.convNupTo == "folder" || st.convNupTo == "split")) || (st.convMode == "folder" && st.convFiles.any { !it.isNup }))
            com.nszconverter.util.GlobalFolders.setExtract(context, p)
        else com.nszconverter.util.GlobalFolders.setConvOut(context, p)
        _state.update { it.copy(toEdenOut = p, toEdenOutPicked = true) } } ?: log("That folder can't be written as a path. Pick one on the phone storage or SD card.", Tr.s(R.string.work_that_folder_can_t_be_written)) }

    // ------------------------------------------------------------ 4. edit a .nup

    private val editor get() = com.nszconverter.util.Py.get().getModule("nup_edit")

    fun pickEditNup(uri: Uri) {
        val p = pathOf(uri, dir = false) ?: run { log("That file can't be read as a path. Turn on All files access, and pick a file on the phone storage or SD card.", Tr.s(R.string.work_that_file_can_t_be_read)); return }
        openEdit(p)
    }

    /** Update found → Edit: opens the .nup, adds the new files and unticks the older update(s) it replaces. Once. */
    fun takeUpdateOffer() {
        val f = com.nszconverter.nup.UpdateFinder.pending ?: return
        com.nszconverter.nup.UpdateFinder.pending = null
        offerUpdate = f.update?.version
        openEdit(f.nup)
        addEditPaths(f.files)
        val port = if (f.appId.startsWith("04")) "Banana Native" else "Peanuts Native"
        log("${f.game}: " + listOfNotNull(
            f.update?.let { "update ${it.displayVersion.ifEmpty { "v${it.version}" }} added" + (if (f.matchesProfile) " (the version $port supports)" else "") + if (f.haveVersion > 0) ", the update it had unticked" else "" },
            f.dlc.size.takeIf { it > 0 }?.let { "$it DLC added" },
        ).joinToString(", ") + ". Check the list, then add it to the queue.",
            "${f.game}: " + listOfNotNull(
                f.update?.let { com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_o_upd_added, it.displayVersion.ifEmpty { "v${it.version}" }) + (if (f.matchesProfile) " (" + com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_o_port_supports, port) + ")" else "") + if (f.haveVersion > 0) ", " + com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_o_old_unticked) else "" },
                f.dlc.size.takeIf { it > 0 }?.let { com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_o_dlc_added, it) },
            ).joinToString(", ") + ". " + com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_o_check_list))
    }

    /**
     * Test build: how much of the original base data a .nup built with this update still holds — read from the update's own patch
     * table (which base ranges it reuses), so only the tables are read. That's the part a map could point into the .nup for.
     */
    fun checkReuse() {
        val st = _state.value
        val nup = st.editFile ?: return
        val base = st.editBase ?: return
        val upd = st.editAdd.firstOrNull { it.kind == 1 } ?: return
        launchTool(NupTool.EDIT, "Check: base data in ${File(nup).name}") {
            val k = NupNative.loadKeys(fileManager.keysFile().absolutePath)
            if (k.isNotEmpty()) fail("Keys: $k", Tr.s(R.string.work_keys_1_s, k))
            com.nszconverter.tasks.TaskQueue.progress(0.5f, com.nszconverter.util.Tr.s(R.string.msg_reading_the_update_s_patch_table))
            val r = JSONObject(NupNative.bktrCoverage(base, upd.file))
            if (r.has("error")) error(r.getString("error"))
            val bs = r.optLong("base_section"); val reused = r.optLong("base_reused_unique")
            val pct = if (bs > 0) reused * 100.0 / bs else 0.0
            log("Update ${upd.displayVersion.ifEmpty { "v${upd.version}" }} (${File(upd.file).name}) builds its game data from:", Tr.s(R.string.work_update_1_s_2_s_builds, upd.displayVersion.ifEmpty { "v${upd.version}" }, File(upd.file).name))
            log("  ${human(r.optLong("from_base"))} taken from the base · ${human(r.optLong("from_update"))} of its own", Tr.s(R.string.work_1_s_taken_from_the_base, human(r.optLong("from_base")), human(r.optLong("from_update"))))
            log("Of the base's ${human(bs)}, ${human(reused)} (${"%.1f".format(pct)} %) is reused — so a .nup built with this update still holds it.", Tr.s(R.string.work_of_the_base_s_1_s, human(bs), human(reused), "%.1f".format(pct)))
            log("Not in such a .nup: ${human(bs - reused)} of the base. A later update that needs any of that would still need the base file (or a map holding it).", Tr.s(R.string.work_not_in_such_a_nup_1, human(bs - reused)))
            if (r.optInt("base_compressed") != 0) log("⚠ This base is compressed inside: maps won't work for this game.", Tr.s(R.string.work_this_base_is_compressed_inside_maps))
            log("✓ Check done — send this log.", Tr.s(R.string.work_check_done_send_this_log))
            log("raw: $r")
        }
    }

    /**
     * Test build: what a "base map" for this .nup would take (cpp nx_basemap.c). Reads the base file's whole RomFS once and
     * reports how many of its files the .nup still has and how big the bytes around them are, compressed. Changes nothing.
     */
    fun checkBaseMap() {
        val st = _state.value
        val nup = st.editFile ?: return
        val base = st.editBase ?: return
        launchTool(NupTool.EDIT, "Check: updates without the base — ${File(nup).name}") {
            log("Reads all of ${File(nup).name}, then all of ${File(base).name} (several minutes each for a big game). Nothing is changed.", Tr.s(R.string.work_reads_all_of_1_s_then, File(nup).name, File(base).name))
            val shas = File(context.cacheDir, "nup-shas.txt"); val blocks = File(context.cacheDir, "nup-blocks.bin")
            val s = JSONObject(tools.callAttr("nup_shas", nup, shas.absolutePath).toString())
            if (!s.optBoolean("ok")) error(s.optString("error"))
            log("Indexing the .nup's data in 4 KiB blocks…", Tr.s(R.string.work_indexing_the_nup_s_data_in))
            val b = pyPoll { JSONObject(tools.callAttr("nup_blocks", nup, blocks.absolutePath).toString()) }
            if (!b.optBoolean("ok")) error(if (b.optBoolean("stopped")) "Stopped." else b.optString("error"))
            log("Reading the base…", Tr.s(R.string.work_reading_the_base))
            val k = NupNative.loadKeys(fileManager.keysFile().absolutePath)
            if (k.isNotEmpty()) fail("Keys: $k", Tr.s(R.string.work_keys_1_s, k))
            val r = com.nszconverter.tasks.Progress.polling(com.nszconverter.tasks.Progress::native) {
                JSONObject(NupNative.basemapCheck(base, shas.absolutePath, blocks.absolutePath))
            }
            shas.delete(); blocks.delete()
            if (r.has("error")) error(r.getString("error"))
            fun gb(b: Long) = human(b)
            val gapPacked = r.optLong("gap_packed"); val missing = r.optLong("bytes_missing")
            log("Base RomFS: ${gb(r.optLong("section_size"))}" + (if (r.optInt("compressed") != 0) " — stored compressed in the base file" else ""))
            log("Base files: ${r.optLong("files")} · ${r.optLong("files_in_nup")} found in the .nup (${gb(r.optLong("bytes_in_nup"))}) · ${r.optLong("files_missing")} not in it (${gb(missing)})", Tr.s(R.string.work_base_files_1_s_2_s, r.optLong("files"), r.optLong("files_in_nup"), gb(r.optLong("bytes_in_nup")), r.optLong("files_missing"), gb(missing)))
            log("Bytes no file covers: ${gb(r.optLong("gap_bytes"))}, of them ${gb(r.optLong("gap_zero"))} zeros · ${gb(gapPacked)} compressed", Tr.s(R.string.work_bytes_no_file_covers_1_s, gb(r.optLong("gap_bytes")), gb(r.optLong("gap_zero")), gb(gapPacked)))
            val bFound = r.optLong("block_found"); val bMiss = r.optLong("block_missing"); val bPacked = r.optLong("block_missing_packed")
            log("Base data block by block: ${gb(bFound)} found in the .nup · ${gb(bMiss)} not (${gb(bPacked)} compressed)", Tr.s(R.string.work_base_data_block_by_block_1, gb(bFound), gb(bMiss), gb(bPacked)))
            log("A map would take about ${gb(gapPacked + bPacked)}: ${gb(gapPacked)} for the bytes around the files + ${gb(bPacked)} of base data the .nup doesn't have.", Tr.s(R.string.work_a_map_would_take_about_1, gb(gapPacked + bPacked), gb(gapPacked), gb(bPacked)))
            if (r.optInt("compressed") != 0) log("⚠ This base is compressed inside: an update patches the compressed bytes, so this way won't work for this game.", Tr.s(R.string.work_this_base_is_compressed_inside_an))
            log("✓ Check done — send this log.", Tr.s(R.string.work_check_done_send_this_log))
            r.toString().let { log("raw: $it") }
        }
    }

    /** Set by [takeUpdateOffer]: once the .nup's packages are read, untick its other updates (newer ones too, for a profile's older version). */
    private var offerUpdate: Long? = null

    private fun openEdit(p: String) {
        val ext = File(p).extension.lowercase()
        if (ext !in setOf("nup", "nsz", "nsp", "xci", "xcz")) { log("Pick a .nup or an .nsz.", Tr.s(R.string.work_pick_a_nup_or_an_nsz)); return }
        _state.update { it.copy(editFile = p, editPkgs = emptyList(), editRemove = emptySet(), editAdd = emptyList(), editAddFiles = emptyList(), editBase = null, editSrc = null, editIsNsz = ext != "nup", editResume = false, editComp = null, editPrograms = 1, editProgramOf = emptyMap(), editMerge = false) }
        if (ext == "nup") loadEdit() else loadEditNsz(p)
    }

    /** An .nsz's titles, listed like a .nup's packages. */
    private fun loadEditNsz(p: String) {
        viewModelScope.launch {
            val titles = withContext(Dispatchers.IO) {
                val err = NupNative.loadKeys(fileManager.keysFile().absolutePath)
                if (err.isNotEmpty()) { log("Keys: $err", Tr.s(R.string.work_keys_1_s, err)); return@withContext emptyList() }
                val r = NupNative.probe(p)
                if (r.trimStart().startsWith("{")) { log("${File(p).name}: ${JSONObject(r).optString("error")}"); emptyList() }
                else JSONArray(r).let { a -> (0 until a.length()).map { i -> a.getJSONObject(i) } }
            }
            if (titles.map { it.getString("app_id") }.distinct().size > 1) { log("${File(p).name} holds more than one game — pick a file of one game.", Tr.s(R.string.work_1_s_holds_more_than_one, File(p).name)); return@launch }
            val pk = titles.mapIndexed { i, o -> NupPkg(i, o.getInt("kind"), o.getString("title_id"), o.getLong("version"), o.optString("display_version"), o.optString("name"), o.optLong("size")) }
            _state.update { it.copy(editPkgs = pk) }
            findFor(NupTool.EDIT)
        }
    }

    /** .nsz -> a .nup in a work folder -> the edit -> a new .nsz in place of the old one. */
    private fun startEditNsz() {
        val st = _state.value
        val path = st.editFile ?: return
        val f = File(path)
        val work = File(f.parentFile, ".kumquat-edit")
        launchTool(NupTool.EDIT, "Edit ${f.name}") {
            if (st.editAdd.isEmpty() && st.editRemove.isEmpty()) fail("Nothing to change: add files or untick a package.", Tr.s(R.string.work_nothing_to_change_add_files_or))
            if (st.editRemove.size == st.editPkgs.size && st.editAdd.isEmpty()) fail("That would leave the file empty.", Tr.s(R.string.work_that_would_leave_the_file_empty))
            if (editNeedsBase(st)) fail("Adding an update needs the base game file.", Tr.s(R.string.work_adding_an_update_needs_the_base))
            val app = editAppId(st) ?: fail("Can't tell which game this file is.", Tr.s(R.string.work_can_t_tell_which_game_this))
            if (st.editAdd.any { !sameGame(it.appId, app) }) fail("Some added files are of another game.", Tr.s(R.string.work_some_added_files_are_of_another))
            val need = 2 * f.length() + st.editAddFiles.sumOf { File(it).length() } + (256L shl 20)
            if (freeAt(f.parent ?: path) < need) fail("Not enough free space: about ${human(need)} needed for the work copies, ${human(freeAt(f.parent ?: path))} free.", Tr.s(R.string.work_not_enough_free_space_about_1, human(need), human(freeAt(f.parent ?: path))))
            work.deleteRecursively(); work.mkdirs()
            try {
                val err = NupNative.loadKeys(fileManager.keysFile().absolutePath)
                if (err.isNotEmpty()) fail("Keys: $err", Tr.s(R.string.work_keys_1_s, err))
                val unpack = File(context.externalCacheDir ?: context.cacheDir, "nup-unpack").apply { mkdirs() }
                val threads = com.nszconverter.util.Opts.threadsOr(2, 6)
                val poll = viewModelScope.launch { while (isActive) { pollNative(); delay(400) } }
                log("Step 1/3 · reading ${f.name}…", Tr.s(R.string.work_step_1_3_reading_1_s, f.name))
                val nup = File(work, "edit.nup")
                var e = NupNative.writeNup(nup.absolutePath, arrayOf(path), app, true, com.nszconverter.util.Opts.nupLevel, st.capMb.toLong() shl 20, threads, unpack.absolutePath)
                val add = File(work, "add.nup")
                if (e.isEmpty() && st.editAdd.isNotEmpty())
                    e = NupNative.writeNup(add.absolutePath, (listOfNotNull(st.editBase) + st.editAddFiles).toTypedArray(), st.editAdd.firstOrNull()?.appId ?: app, false, com.nszconverter.util.Opts.nupLevel, st.capMb.toLong() shl 20, threads, unpack.absolutePath)
                poll.cancel()
                unpack.deleteRecursively()
                if (e.isNotEmpty()) error(e)
                // the unticked titles, found again among the work .nup's packages
                val gone = st.editPkgs.filter { it.index in st.editRemove }
                val d0 = JSONObject(editor.callAttr("describe", nup.absolutePath).toString())
                if (!d0.optBoolean("ok")) error(d0.optString("error"))
                val a0 = d0.getJSONArray("packages")
                val removeIdx = (0 until a0.length()).map { a0.getJSONObject(it) }.filter { o ->
                    gone.any { g -> g.kind == o.getInt("kind") && g.titleId.equals(o.getString("title_id"), true) && g.version == o.getLong("version") }
                }.map { it.getInt("index") }
                log("Step 2/3 · changing it…", Tr.s(R.string.work_step_2_3_changing_it))
                val r = pyPoll {
                    JSONObject(editor.callAttr("edit", nup.absolutePath, if (add.exists()) add.absolutePath else "",
                        com.nszconverter.util.Py.get().getModule("json").callAttr("loads", org.json.JSONArray(removeIdx).toString()), com.nszconverter.util.Opts.nupLevel, st.capMb.toLong() shl 20, com.nszconverter.util.Opts.threadsOr(4, 4)).toString())
                }
                if (!r.optBoolean("ok")) error(r.optString("error"))
                r.optJSONArray("added_list")?.let { a -> for (i in 0 until a.length()) log("  added ${a.getString(i)}") }
                add.delete()
                log("Step 3/3 · writing the new .nsz…", Tr.s(R.string.work_step_3_3_writing_the_new))
                val nszLvl = prefs.preferences.first().compressionLevel
                val c = pyPoll { JSONObject(com.nszconverter.util.Py.get().getModule("nup_to_nsz").callAttr("convert", nup.absolutePath, work.absolutePath, nszLvl, com.nszconverter.util.Opts.threadsOr(2, 8), fileManager.keysFile().absolutePath, com.chaquo.python.Kwarg("name_style", com.nszconverter.util.Opts.nameStyle), com.chaquo.python.Kwarg("name_taken", com.nszconverter.util.Opts.nameTaken)).toString()) }
                if (!c.optBoolean("ok")) error(c.optString("error"))
                val outName = c.getJSONArray("outputs").getString(0)
                val dst = File(f.parentFile, outName)
                if (dst.exists() && dst.canonicalPath != f.canonicalPath) fail("$outName already exists next to it — the new file is left in ${work.name}.", Tr.s(R.string.work_1_s_already_exists_next_to, outName, work.name))
                if (!f.delete()) fail("Couldn't replace ${f.name} — the new file is left in ${work.name}.", Tr.s(R.string.work_couldn_t_replace_1_s_the, f.name, work.name))
                if (!File(work, outName).renameTo(dst)) fail("Couldn't move the new file out of ${work.name}.", Tr.s(R.string.work_couldn_t_move_the_new_file, work.name))
                log("✓ ${dst.name} · ${human(dst.length())} (replaced ${f.name})", Tr.s(R.string.work_1_s_2_s_replaced_3, dst.name, human(dst.length()), f.name))
                work.deleteRecursively()
                _state.update { it.copy(editFile = dst.absolutePath, editRemove = emptySet(), editAdd = emptyList(), editAddFiles = emptyList(), editBase = null) }
                loadEditNsz(dst.absolutePath)
            } catch (ex: Exception) {
                // the original is only deleted once the new .nsz is complete: drop the work files unless they hold that new file
                if (work.listFiles()?.none { it.name.endsWith(".nsz") } != false) work.deleteRecursively()
                throw ex
            }
        }
    }

    private fun loadEdit() {
        val p = _state.value.editFile ?: return
        viewModelScope.launch {
            val resume = withContext(Dispatchers.IO) { runCatching { editor.callAttr("unfinished", p).toBoolean() }.getOrDefault(false) }
            if (resume) { _state.update { it.copy(editResume = true, editPkgs = emptyList()) }; return@launch }
            val r = withContext(Dispatchers.IO) { JSONObject(editor.callAttr("describe", p).toString()) }
            if (!r.optBoolean("ok")) { log("${File(p).name}: ${r.optString("error")}"); return@launch }
            val a = r.getJSONArray("packages")
            val pk = (0 until a.length()).map { a.getJSONObject(it) }.map { o ->
                NupPkg(o.getInt("index"), o.getInt("kind"), o.getString("title_id"), o.getLong("version"), o.optString("display_version"), o.optString("name"), o.optLong("size"))
            }
            val older = offerUpdate?.let { nv -> pk.filter { it.kind == 1 && it.version != nv }.map { it.index }.toSet() }.orEmpty()
            offerUpdate = null
            val pr = if (p.endsWith(".nup", true)) withContext(Dispatchers.IO) { runCatching { JSONObject(editor.callAttr("programs", p).toString()) }.getOrNull() } else null
            val progs = pr?.optJSONArray("programs")?.let { a -> (0 until a.length()).map { a.getJSONObject(it) } }.orEmpty()
            val programOf = progs.flatMap { o -> o.getJSONArray("packages").let { ix -> (0 until ix.length()).map { ix.getInt(it) to o.getInt("index") } } }.toMap()
            _state.update { it.copy(editPkgs = pk, editResume = false, editComp = null, editRemove = it.editRemove + older, editIndexNote = "",
                editPrograms = progs.size.coerceAtLeast(1), editProgramOf = programOf, editMerge = false) }
            findFor(NupTool.EDIT)
            if (p.endsWith(".nup", true)) withContext(Dispatchers.IO) { refreshIndex(p) }
            if (p.endsWith(".nup", true)) {
                val c = withContext(Dispatchers.IO) { compInfo(p) }
                if (_state.value.editFile == p) _state.update { it.copy(editComp = c) }
            }
        }
    }

    /** Keep or remove several packages at once (the folded DLC row). */
    fun setRemove(indexes: List<Int>, remove: Boolean) = _state.update { it.copy(editRemove = if (remove) it.editRemove + indexes else it.editRemove - indexes.toSet()) }

    fun toggleRemove(index: Int) = _state.update { it.copy(editRemove = if (index in it.editRemove) it.editRemove - index else it.editRemove + index) }

    fun addEditFiles(uris: List<Uri>) {
        val paths = uris.mapNotNull { u ->
            pathOf(u, dir = false) ?: run {
                log("Skipped ${fileManager.queryDisplayName(u) ?: "a file"}: can't be read where it is — pick it through the phone storage / SD card in the picker (not Downloads or Recent)${if (!hasAllFiles()) ", and allow All files access" else ""}.", Tr.s(R.string.work_skipped_1_s_can_t_be, fileManager.queryDisplayName(u) ?: "a file", if (!hasAllFiles()) ", and allow All files access" else ""))
                null
            }
        }
        addEditPaths(paths)
    }

    fun addEditFound(file: String) = addEditPaths(listOf(file))

    private fun addEditPaths(all: List<String>) {
        val nups = all.filter { File(it).extension.equals("nup", true) }
        nups.firstOrNull()?.let { setEditSrc(it) }
        if (nups.size > 1) log("Only one .nup can be added at a time — used ${File(nups.first()).name}.", Tr.s(R.string.work_only_one_nup_can_be_added, File(nups.first()).name))
        val paths = all - nups.toSet()
        if (paths.isEmpty()) return
        viewModelScope.launch {
            val titles = withContext(Dispatchers.IO) {
                val err = NupNative.loadKeys(fileManager.keysFile().absolutePath)
                if (err.isNotEmpty()) { log("Keys: $err", Tr.s(R.string.work_keys_1_s, err)); return@withContext emptyList() }
                paths.flatMap { p ->
                    val r = NupNative.probe(p)
                    if (r.trimStart().startsWith("{")) { log("${File(p).name}: ${JSONObject(r).optString("error")}"); emptyList() }
                    else JSONArray(r).let { a -> (0 until a.length()).map { i -> a.getJSONObject(i) }.map { o ->
                        GameTitle(o.getString("title_id"), o.getString("app_id"), o.getInt("kind"), o.getLong("version"), o.optString("name"), o.optLong("size"), p, o.optString("display_version"), required = o.optLong("required"))
                    } }
                }
            }
            val bases = titles.filter { it.kind == 0 }
            for (p in paths) {
                val mine = titles.filter { it.file == p }
                if (mine.isEmpty()) log("${File(p).name}: no game found in it", Tr.s(R.string.work_1_s_no_game_found_in, File(p).name))
                mine.forEach { x -> log("${File(p).name}: ${x.kindLabel.lowercase()} ${x.displayVersion.ifEmpty { "" }} (v${x.version})" + if (x.kind == 0) " — used as the base game file" else " — added",
                    "${File(p).name}: ${x.kindLabel.lowercase()} ${x.displayVersion.ifEmpty { "" }} (v${x.version}) — " + if (x.kind == 0) com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_o_used_as_base) else com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_o_added)) }
            }
            _state.update { s ->
                s.copy(
                    editAdd = (s.editAdd + titles.filter { it.kind != 0 }).distinctBy { it.titleId + "/" + it.version },
                    editAddFiles = (s.editAddFiles + paths.filter { p -> titles.any { it.file == p && it.kind != 0 } }).distinct(),
                    editBase = bases.firstOrNull()?.file ?: s.editBase,
                )
            }
        }
    }

    fun pickEditBase(uri: Uri) {
        val p = pathOf(uri, dir = false)
            ?: run { log("That file can't be read as a path. Allow All files access, and pick a file on the phone storage or SD card (not a cloud or app folder).", Tr.s(R.string.work_that_file_can_t_be_read_2)); return }
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                if (NupNative.loadKeys(fileManager.keysFile().absolutePath).isNotEmpty()) return@withContext null
                val r = NupNative.probe(p)
                if (r.trimStart().startsWith("{")) { log("${File(p).name}: ${JSONObject(r).optString("error")}"); return@withContext false }
                JSONArray(r).let { a -> (0 until a.length()).any { a.getJSONObject(it).getInt("kind") == 0 } }
            }
            when (ok) {
                false -> log("${File(p).name} has no base game in it — pick the game's own NSP / NSZ / XCI.", Tr.s(R.string.work_1_s_has_no_base_game, File(p).name))
                else -> { _state.update { it.copy(editBase = p) }; log("Base game file: ${File(p).name}", Tr.s(R.string.work_base_game_file_1_s, File(p).name)) }
            }
        }
    }
    fun finderFolders() = com.nszconverter.nup.FileFinder.summary(context)

    fun addFinderFolder(uri: Uri, tool: NupTool) {
        val p = pathOf(uri, dir = true) ?: run { log("That folder can't be searched — pick one on the phone storage or SD card.", Tr.s(R.string.work_that_folder_can_t_be_searched)); return }
        com.nszconverter.nup.FileFinder.addFolder(context, p)
        findFor(tool)
    }

    /** Look through Download / ROM folders for this game's files (suggestions only). */
    fun findFor(tool: NupTool) {
        val st = _state.value
        val app = when (tool) {
            NupTool.GAME -> st.gameTitles.firstOrNull { it.kind == 0 }?.appId ?: st.gameTitles.firstOrNull()?.appId
            NupTool.EDIT -> editAppId(st)
            else -> null
        } ?: return
        if (!hasAllFiles()) return
        viewModelScope.launch {
            _state.update { it.copy(finding = true) }
            val f = withContext(Dispatchers.IO) { runCatching { com.nszconverter.nup.FileFinder.find(context, fileManager.keysFile().absolutePath, app) }.getOrDefault(emptyList()) }
            _state.update { if (tool == NupTool.GAME) it.copy(gameFound = f, finding = false) else it.copy(editFound = f, finding = false) }
        }
    }

    /** Found files worth offering for Game files: not picked yet, newer than what's picked. */
    fun gameSuggestions(st: NupUiState): List<GameTitle> = st.gameFound.filter { f ->
        f.file !in st.gameInputs && when (f.kind) {
            0 -> st.gameTitles.none { it.kind == 0 }
            1 -> f.version > (st.gameTitles.filter { it.kind == 1 }.maxOfOrNull { it.version } ?: -1)
            else -> f.version > (st.gameTitles.filter { it.titleId.equals(f.titleId, true) }.maxOfOrNull { it.version } ?: -1)
        }
    }

    /** Found files worth offering for Edit a .nup: newer than the .nup's own and what's queued; the base only when an update needs it. */
    fun editSuggestions(st: NupUiState): List<GameTitle> = st.editFound.filter { f ->
        f.file !in st.editAddFiles && f.file != st.editBase && when (f.kind) {
            0 -> st.editBase == null && st.editPkgs.none { it.kind == 0 }
            1 -> f.version > ((st.editPkgs.filter { it.kind == 1 && it.index !in st.editRemove }.map { it.version } + st.editAdd.filter { it.kind == 1 }.map { it.version }).maxOrNull() ?: -1)
            else -> f.version > ((st.editPkgs.filter { it.titleId.equals(f.titleId, true) && it.index !in st.editRemove }.map { it.version } + st.editAdd.filter { it.titleId.equals(f.titleId, true) }.map { it.version }).maxOrNull() ?: -1)
        }
    }

    fun clearEditAdds() = _state.update { it.copy(editAdd = emptyList(), editAddFiles = emptyList(), editBase = null, editSrc = null) }

    /** A Switch 2 dump folder (e.g. a new update's) as what to add. */
    fun pickEditFolder(uri: Uri) {
        val p = pathOf(uri, dir = true) ?: run { log("That folder can't be read as a path. Turn on All files access and pick one on the phone storage or SD card.", Tr.s(R.string.work_that_folder_can_t_be_read_2)); return }
        setEditSrc(p)
    }

    /** A .nup or a dump folder to add: its packages are listed with the rest (as GameTitle, file = the source). */
    private fun setEditSrc(p: String) {
        viewModelScope.launch {
            val dir = File(p).isDirectory
            val r = withContext(Dispatchers.IO) { JSONObject((if (dir) tools.callAttr("folder_info", p) else tools.callAttr("nup_contents", p)).toString()) }
            if (!r.optBoolean("ok")) { log("${File(p).name}: ${r.optString("error")}"); return@launch }
            if (r.optBoolean("unfinished")) { log("${File(p).name}: unfinished — finish or redo it first.", Tr.s(R.string.work_1_s_unfinished_finish_or_redo, File(p).name)); return@launch }
            val a = r.getJSONArray("packages")
            val pk = (0 until a.length()).map { a.getJSONObject(it) }
            fun appOf(kind: Int, tid: String): String {
                val v = tid.toULong(16)
                return (when (kind) { 1 -> v and 0x800uL.inv(); 2 -> (v - 0x1000uL) and 0xFFFuL.inv(); else -> v }).toString(16).padStart(16, '0')
            }
            val titles = pk.filter { it.getInt("kind") != 0 }.map { o ->
                GameTitle(o.getString("title_id"), appOf(o.getInt("kind"), o.getString("title_id")), o.getInt("kind"), o.getLong("version"), "", 0L, p, o.optString("display_version"), required = o.optLong("required"))
            }
            if (titles.any { it.titleId.trimStart('0').isEmpty() }) { log("${File(p).name}: can't tell which game it belongs to (no main.npdm in it) — not added.", Tr.s(R.string.work_1_s_can_t_tell_which, File(p).name)); return@launch }
            if (titles.isEmpty()) { log("${File(p).name}: no update or DLC in it${if (pk.any { it.getInt("kind") == 0 }) " (only a base game)" else ""}.", Tr.s(R.string.work_1_s_no_update_or_dlc, File(p).name, if (pk.any { it.getInt("kind") == 0 }) " (only a base game)" else "")); return@launch }
            if (pk.any { it.getInt("kind") == 0 }) log("${File(p).name}: its base game is left out — only its updates and DLC are added.", Tr.s(R.string.work_1_s_its_base_game_is, File(p).name))
            _state.update { s -> s.copy(editSrc = p, editAdd = (s.editAdd.filter { it.file != s.editSrc } + titles).distinctBy { it.titleId + "/" + it.version }) }
            log("${File(p).name}: " + titles.joinToString(", ") { "${it.kindLabel.lowercase()} ${it.displayVersion.ifEmpty { "v${it.version}" }}" } + " — added as they are, no base game file needed",
                "${File(p).name}: " + titles.joinToString(", ") { "${it.kindLabel.lowercase()} ${it.displayVersion.ifEmpty { "v${it.version}" }}" } + " — " + com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_o_added_as_is))
        }
    }

    /** The game this .nup is of (its base package, else an update's app id). */
    private fun editAppId(st: NupUiState): String? {
        val pk = st.editPkgs.firstOrNull { it.kind == 0 } ?: st.editPkgs.firstOrNull { it.kind == 1 }
        return pk?.let { if (it.kind == 1) ((it.titleId.toULong(16) and 0x800uL.inv()).toString(16).padStart(16, '0')) else it.titleId }
            ?: st.editAdd.firstOrNull()?.appId
    }

    fun setEditMerge(v: Boolean) = _state.update { it.copy(editMerge = v) }

    /** Whether this edit needs prod.keys (as the jobs load them): an .nsz / .nsp / .xci file always (it's re-read as game files), a .nup only
     *  when NSP / NSZ / XCI / XCZ files are added. Taking things out of a .nup, merging, or adding from a .nup or a dump folder needs none. */
    fun editNeedsKeys(st: NupUiState) = st.editIsNsz || (st.editAdd.isNotEmpty() && st.editSrc == null)

    fun editNeedsBase(st: NupUiState) = st.editAdd.any { it.kind == 1 && it.file != st.editSrc } && st.editBase == null && !st.editIndexReady

    /** The .nup's current update and whether an index for it exists (updates without the base file). */
    private fun refreshIndex(p: String) {
        val r = runCatching { JSONObject(tools.callAttr("nup_update_version", p).toString()) }.getOrNull()
        val app = r?.optString("title_id").orEmpty(); val ver = r?.optLong("version") ?: 0L
        val ready = ver > 0 && com.nszconverter.nup.Kmaps.has(context, app, ver)
        _state.update { it.copy(editHasUpd = if (ver > 0) app to ver else null, editIndexReady = ready) }
    }

    /** Picks the update file the .nup was built with and makes its index (seconds), so later updates need no base file. */
    fun pickIndexUpdate(uri: Uri) {
        val p = pathOf(uri, dir = false) ?: run { log("That file can't be read as a path — pick it on the phone storage or SD card.", Tr.s(R.string.work_that_file_can_t_be_read_3)); return }
        val nup = _state.value.editFile ?: return
        _state.update { it.copy(editIndexNote = com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_n_making_index)) }
        viewModelScope.launch {
            val err = withContext(Dispatchers.IO) {
                NupNative.loadKeys(fileManager.keysFile().absolutePath).ifEmpty { null } ?: com.nszconverter.nup.Kmaps.make(context, p)
            }
            withContext(Dispatchers.IO) { refreshIndex(nup) }
            val st = _state.value
            _state.update { it.copy(editIndexNote = when {
                err != null -> com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_n_couldnt_make, err)
                st.editIndexReady -> com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_n_index_ready)
                else -> com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_n_wrong_update, st.editHasUpd?.second ?: "?")
            }) }
        }
    }

    /** "Title (game + update x + n DLCs).nup" for exactly these packages (a finished .nup's own list). */
    private fun nameOf(pkgs: List<NupPkg>, fallback: String, style: String = com.nszconverter.util.Opts.nameStyle): String {
        val name = pkgs.firstOrNull { it.name.isNotEmpty() }?.name ?: com.nszconverter.nup.NupNaming.titleOf(fallback)
        val upd = pkgs.filter { it.kind == 1 }.maxByOrNull { it.version }
        val dlcs = pkgs.filter { it.kind == 2 }.map { it.titleId.lowercase() }.distinct().size
        return com.nszconverter.nup.NupNaming.fileName(name, upd?.display, upd?.version, dlcs, appOfPkgs(pkgs), style)
    }

    private fun appOfPkgs(pkgs: List<NupPkg>): String =
        (pkgs.firstOrNull { it.kind == 0 } ?: pkgs.firstOrNull { it.kind == 1 } ?: pkgs.firstOrNull())?.titleId?.let { com.nszconverter.nup.UpdateFinder.appOf(it) } ?: ""

    /** "Title (game + update x + n DLCs).nup" after the edit (preview). */
    fun editNewName(st: NupUiState): String? {
        if (st.editPkgs.isEmpty()) return null
        val kept = st.editPkgs.filter { it.index !in st.editRemove }
        val name = (kept + st.editPkgs).firstOrNull { it.name.isNotEmpty() }?.name
            ?: st.editAdd.firstOrNull { it.name.isNotEmpty() }?.name ?: File(st.editFile ?: return null).nameWithoutExtension
        data class U(val v: Long, val d: String)
        val upd = (kept.filter { it.kind == 1 }.map { U(it.version, it.display) } + st.editAdd.filter { it.kind == 1 }.map { U(it.version, it.displayVersion) }).maxByOrNull { it.v }
        val dlcs = (kept.filter { it.kind == 2 }.map { it.titleId.lowercase() } + st.editAdd.filter { it.kind == 2 }.map { it.titleId.lowercase() }).distinct().size
        return com.nszconverter.nup.NupNaming.fileName(com.nszconverter.nup.NupNaming.titleOf(name), upd?.d, upd?.v, dlcs, editAppId(st) ?: "")
    }

    fun editWarning(st: NupUiState): String? {
        val app = editAppId(st) ?: return null
        val kept = st.editPkgs.filter { it.index !in st.editRemove }
        data class U(val v: Long, val d: String)
        val upd = (kept.filter { it.kind == 1 }.map { U(it.version, it.display) } + st.editAdd.filter { it.kind == 1 }.map { U(it.version, it.displayVersion) }).maxByOrNull { it.v }
        return com.nszconverter.nup.GameLists.warning(context, app, upd?.v, upd?.d ?: kept.firstOrNull { it.kind == 0 }?.display)
    }

    /** The name the picked .nup should have for what it holds now, or null when it already has it. */
    fun matchingName(st: NupUiState): String? {
        val f = File(st.editFile ?: return null)
        if (st.editPkgs.isEmpty() || st.editResume) return null
        val want = nameOf(st.editPkgs, f.nameWithoutExtension)
        // right in any name style (and the style before 1.4.2, "(Update x)"): not flagged.
        // Names with "+ n DLCs" after the brackets are flagged: frontends that scrape by title miss those.
        val styles = listOf("detailed", "id", "plain").map { nameOf(st.editPkgs, f.nameWithoutExtension, it) }
        val old = styles[0].replace(" (game + update ", " (Update ")
        return want.takeIf { f.name !in styles && old != f.name }
    }

    /** Only renames the file (nothing inside changes). */
    fun renameToMatch() {
        val st = _state.value
        val f = File(st.editFile ?: return)
        val newName = matchingName(st) ?: return
        val dst = File(f.parentFile, newName)
        when {
            dst.exists() -> log("Not renamed: $newName already exists in that folder", Tr.s(R.string.work_not_renamed_1_s_already_exists, newName))
            f.renameTo(dst) -> { _state.update { it.copy(editFile = dst.absolutePath) }; log("Renamed to $newName — in Peanuts Native, add this file as the game again.", Tr.s(R.string.work_renamed_to_1_s_in_peanuts, newName)) }
            else -> log("Not renamed: Android refused renaming to $newName", Tr.s(R.string.work_not_renamed_android_refused_renaming_to, newName))
        }
    }

    fun startEdit() {
        if (_state.value.editIsNsz) {
            if (_state.value.editSrc != null) { log("A .nup or a dump folder can only be added to a .nup — for an .nsz, add NSP / NSZ / XCI / XCZ files.", Tr.s(R.string.work_a_nup_or_a_dump_folder)); return }
            startEditNsz(); return
        }
        // DLC made for a newer game version than the .nup will have stops the game starting: never put in, and taken out (asked first)
        viewModelScope.launch {
            val st0 = _state.value
            val cur = st0.editPkgs.filter { it.kind == 1 }.maxOfOrNull { it.version } ?: 0L
            val newUpd = (st0.editPkgs.filter { it.kind == 1 && it.index !in st0.editRemove }.map { it.version } +
                st0.editAdd.filter { it.kind == 1 }.map { it.version }).maxOrNull() ?: 0L
            val badAdd = st0.editAdd.filter { it.kind == 2 && it.required > newUpd }
            com.nszconverter.nup.DlcNeeds.remember(context, st0.editAdd.filter { it.kind == 2 }.map { Triple(it.titleId, it.version, it.required) })
            if (badAdd.isNotEmpty()) {
                log("${badAdd.size} DLC stay out: they need a newer update than ${if (newUpd > 0) "v$newUpd" else "none"}.", Tr.s(R.string.work_1_s_dlc_stay_out_they, badAdd.size, if (newUpd > 0) "v$newUpd" else "none"))
                val badFiles = badAdd.map { it.file }.toSet().filter { f -> st0.editAdd.filter { it.file == f }.all { it in badAdd } }.toSet()
                _state.update { it.copy(editAdd = it.editAdd - badAdd.toSet(), editAddFiles = it.editAddFiles - badFiles) }
            }
            // the DLC already inside: only when the update changes; their required version comes from their files in your folders
            val inside = st0.editPkgs.filter { it.kind == 2 && it.index !in st0.editRemove }
            val badIn = if (newUpd == cur || inside.isEmpty()) emptyList() else withContext(Dispatchers.IO) {
                val keys = fileManager.keysFile()
                val known = if (keys.isFile) com.nszconverter.nup.FileFinder.allTitles(context, keys.absolutePath).filter { it.kind == 2 } else emptyList()
                inside.filter { p ->
                    val req = known.filter { it.titleId.equals(p.titleId, true) }.let { l -> (l.firstOrNull { it.version == p.version } ?: l.maxByOrNull { it.required })?.required }
                        ?: com.nszconverter.nup.DlcNeeds.needs(context, p.titleId, p.version)   // its file may be cleaned up already
                    req != null && req > newUpd
                }
            }
            if (badIn.isNotEmpty()) {
                _state.update { it.copy(editDlcAsk = badIn, editDlcAskNote = if (newUpd > 0) com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_n_will_have_upd, newUpd) else com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_n_will_have_none)) }
                return@launch
            }
            queueEdit(copyFirst = false)
        }
    }

    /** The newest update the .nup will have after this edit (0: none). */
    fun editNewUpdate(st: NupUiState): Long = (st.editPkgs.filter { it.kind == 1 && it.index !in st.editRemove }.map { it.version } +
        st.editAdd.filter { it.kind == 1 }.map { it.version }).maxOrNull() ?: 0L

    /** The answer to the DLC question: remove them (keeping a copy of the original .nup first, or not), or cancel the edit. */
    fun answerDlcAsk(go: Boolean, copyFirst: Boolean) {
        val bad = _state.value.editDlcAsk
        _state.update { it.copy(editDlcAsk = emptyList()) }
        if (!go) { log("Edit not queued.", Tr.s(R.string.work_edit_not_queued)); return }
        _state.update { it.copy(editRemove = it.editRemove + bad.map { p -> p.index }) }
        log("${bad.size} DLC will be taken out: they need a newer game version than the .nup will have.", Tr.s(R.string.work_1_s_dlc_will_be_taken, bad.size))
        queueEdit(copyFirst)
    }

    private fun queueEdit(copyFirst: Boolean) {
        val st = _state.value
        val path = st.editFile ?: return
        val f = File(path)
        val tmp = File(f.parentFile, ".${f.nameWithoutExtension}.add.nup")
        launchTool(NupTool.EDIT, "Edit ${f.name}") {
            if (copyFirst && !st.editResume) {
                // a copy of the original .nup next to it, before anything changes
                val copy = File(f.parentFile, f.nameWithoutExtension + " (before edit).nup")
                val free = runCatching { android.os.StatFs(f.parent!!).availableBytes }.getOrDefault(-1L)
                if (free in 0 until f.length() + (256L shl 20)) fail("Not enough free space for a copy of the .nup (${human(f.length())} needed, ${human(free)} free) — nothing was changed.", Tr.s(R.string.work_not_enough_free_space_for_a, human(f.length()), human(free)))
                log("Keeping a copy: ${copy.name}", Tr.s(R.string.work_keeping_a_copy_1_s, copy.name))
                f.inputStream().use { inp -> copy.outputStream().use { out ->
                    val buf = ByteArray(8 shl 20); var done = 0L; val total = f.length()
                    while (true) { val n = inp.read(buf); if (n < 0) break; out.write(buf, 0, n); done += n
                        com.nszconverter.tasks.TaskQueue.progress(done.toFloat() / total, com.nszconverter.util.Tr.s(R.string.msg_copying_the_original_1_s_of, human(done), human(total))) }
                } }
            }
            if (!st.editResume) {
                if (st.editAdd.isEmpty() && st.editRemove.isEmpty() && !st.editMerge) fail("Nothing to change: add files or untick a package.", Tr.s(R.string.work_nothing_to_change_add_files_or))
                if (st.editRemove.size == st.editPkgs.size && st.editAdd.isEmpty()) fail("That would leave the .nup empty.", Tr.s(R.string.work_that_would_leave_the_nup_empty))
                if (editNeedsBase(st)) fail("Adding an update needs the base game file.", Tr.s(R.string.work_adding_an_update_needs_the_base))
                if (st.editSrc != null && st.editAddFiles.isNotEmpty()) fail("Add either game files (NSP / NSZ / XCI / XCZ) or one .nup / dump folder at a time — clear one of them.", Tr.s(R.string.work_add_either_game_files_nsp_nsz))
                val app = if (st.editAdd.isNotEmpty()) editAppId(st) ?: fail("Can't tell which game this .nup is.", Tr.s(R.string.work_can_t_tell_which_game_this_2)) else ""
                if (st.editAdd.any { !sameGame(it.appId, app) }) fail("Some added files are of another game.", Tr.s(R.string.work_some_added_files_are_of_another))
                tmp.delete()
                if (st.editSrc != null && File(st.editSrc).isDirectory) {
                    // a dump folder: packed into the temporary .nup first (the folder is left as it is)
                    log("Packing ${File(st.editSrc).name} into a temporary .nup…", Tr.s(R.string.work_packing_1_s_into_a_temporary, File(st.editSrc).name))
                    val r = pyPoll { JSONObject(tools.callAttr("pack_folder", st.editSrc, tmp.absolutePath, com.nszconverter.util.Opts.nupLevel, st.capMb.toLong() shl 20, false, 4).toString()) }
                    if (!r.optBoolean("ok")) { listOf("", ".plan", ".journal").forEach { File(tmp.path + it).delete() }; error(r.optString("error")) }
                } else if (st.editAdd.isNotEmpty() && st.editSrc == null) {
                    val err = NupNative.loadKeys(fileManager.keysFile().absolutePath)
                    if (err.isNotEmpty()) fail("Keys: $err", Tr.s(R.string.work_keys_1_s, err))
                    val unpack = File(context.externalCacheDir ?: context.cacheDir, "nup-unpack").apply { mkdirs() }
                    val threads = com.nszconverter.util.Opts.threadsOr(2, 6)
                    val poll = viewModelScope.launch { while (isActive) { pollNative(); delay(400) } }
                    val inputs = listOfNotNull(st.editBase) + st.editAddFiles
                    // no base file but an index of the .nup's update: the base data the new update reads comes out of the .nup itself
                    val noBase = st.editBase == null && st.editAdd.any { it.kind == 1 && it.file != st.editSrc }
                    if (noBase) {
                        val (iapp, iver) = st.editHasUpd ?: run { poll.cancel(); fail("This .nup has no update, so an update needs the base game file.", Tr.s(R.string.work_this_nup_has_no_update_so)) }
                        val kmap = com.nszconverter.nup.Kmaps.fileFor(context, iapp, iver)
                        if (!kmap.isFile) { poll.cancel(); fail("Adding an update needs the base game file — or the index of the update this .nup holds.", Tr.s(R.string.work_adding_an_update_needs_the_base_2)) }
                        val resolved = File(context.cacheDir, "kmap-resolved.txt")
                        val rr = JSONObject(tools.callAttr("resolve_kmap", kmap.absolutePath, path, resolved.absolutePath).toString())
                        if (!rr.optBoolean("ok")) { poll.cancel(); error(rr.optString("error")) }
                        if (rr.optInt("found") < rr.optInt("files")) log("Note: ${rr.optInt("files") - rr.optInt("found")} of the update's files aren't in the .nup as they were (${rr.optJSONArray("missing")})", Tr.s(R.string.work_note_1_s_of_the_update, rr.optInt("files") - rr.optInt("found"), rr.optJSONArray("missing")))
                        com.nszconverter.nup.BaseGaps.use(context, iapp)   // the base's own bytes outside its files, when saved before
                        for (u in st.editAdd.filter { it.kind == 1 && it.file != st.editSrc }.map { it.file }.distinct()) {
                            com.nszconverter.tasks.TaskQueue.progress(0f, com.nszconverter.util.Tr.s(R.string.msg_checking_the_nup_has_the_base))
                            val c = JSONObject(NupNative.vbaseCheck(u, resolved.absolutePath, path))
                            if (c.has("error")) { poll.cancel(); error(c.getString("error")) }
                            val miss = c.optLong("missing")
                            log("The update reads ${human(c.optLong("need"))} of the base; ${if (miss == 0L) "all of it is in the .nup" else "${human(miss)} of that isn't in the .nup"}.", Tr.s(R.string.work_the_update_reads_1_s_of, human(c.optLong("need")), if (miss == 0L) "all of it is in the .nup" else "${human(miss)} of that isn't in the .nup"))
                            // a little missing: filled in as zeros, and that guess already checked against the update's own hashes (guess_ok) before building
                            if (miss > (1L shl 20)) { poll.cancel(); fail("This update needs ${human(miss)} of base data the .nup doesn't hold — pick the base game file for it.", Tr.s(R.string.work_this_update_needs_1_s_of, human(miss))) }
                            if (miss > 0) {
                                if (c.optInt("guess_ok", -1) == 0) {
                                    log("Filling those ${human(miss)} with zeros doesn't match the update's checksums: ${c.optString("guess_why")}", Tr.s(R.string.work_filling_those_1_s_with_zeros, human(miss), c.optString("guess_why")))
                                    poll.cancel(); fail("The .nup is missing ${human(miss)} of base data this update needs — pick the base game file for it, once: Kumquat then keeps what's missing. Nothing was changed.", Tr.s(R.string.work_the_nup_is_missing_1_s, human(miss)))
                                }
                                log("Those ${human(miss)} are filled in as zeros: checked against the update's own checksums, and they match.", Tr.s(R.string.work_those_1_s_are_filled_in, human(miss)))
                            }
                        }
                        val sv = NupNative.setVbase(resolved.absolutePath, path)
                        if (sv.isNotEmpty()) { poll.cancel(); error(sv) }
                        log("vbase: index ${kmap.name}, base data read from the .nup; saved base bytes: ${com.nszconverter.nup.BaseGaps.fileFor(context, iapp).let { if (it.isFile) "${it.length()} B" else "none" }}", Tr.s(R.string.work_vbase_index_1_s_base_data, kmap.name, com.nszconverter.nup.BaseGaps.fileFor(context, iapp).let { if (it.isFile) "${it.length()} B" else "none" }))
                        com.nszconverter.tasks.TaskQueue.progress(0f, com.nszconverter.util.Tr.s(R.string.msg_index_detected_build_proceeding))
                    }
                    val e = try {
                        NupNative.writeNup(tmp.absolutePath, inputs.toTypedArray(), st.editAdd.firstOrNull()?.appId ?: app, false, com.nszconverter.util.Opts.nupLevel, st.capMb.toLong() shl 20, threads, unpack.absolutePath)
                    } finally { if (noBase) { NupNative.setVbase("", ""); NupNative.vbaseGaps("") } }
                    poll.cancel()
                    unpack.deleteRecursively()
                    if (e.isNotEmpty()) { tmp.delete(); error(e) }
                }
            }
            val removeList = org.json.JSONArray(st.editRemove.toList()).toString()
            val r = pyPoll {
                val add = when { tmp.exists() -> tmp.absolutePath; st.editSrc != null && File(st.editSrc).isFile -> st.editSrc; else -> "" }
                JSONObject(editor.callAttr("edit", path, add,
                    com.nszconverter.util.Py.get().getModule("json").callAttr("loads", removeList), com.nszconverter.util.Opts.nupLevel, st.capMb.toLong() shl 20, com.nszconverter.util.Opts.threadsOr(4, 4), st.editMerge).toString())
            }
            if (!r.optBoolean("ok")) error(r.optString("error"))
            if (st.editMerge) log("Programs merged into one base package (the Switch 2 program's code, both programs' files).", Tr.s(R.string.work_programs_merged))
            tmp.delete()
            // the update that went in: its index, so the next one needs no base file either
            st.editAdd.filter { it.kind == 1 && it.file != st.editSrc }.map { it.file }.distinct().forEach { u ->
                com.nszconverter.nup.Kmaps.make(context, u)?.let { log("(No index for later updates: $it)", Tr.s(R.string.work_no_index_for_later_updates_1, it)) }
            }
            st.editBase?.let { b -> com.nszconverter.nup.BaseGaps.make(context, b)?.let { log("(Base bytes not saved: $it)", Tr.s(R.string.work_base_bytes_not_saved_1_s, it)) } }
            log("✓ ${f.name}: +${r.optInt("added")} / −${r.optInt("removed")} packages, ${human(r.optLong("before"))} → ${human(r.optLong("after"))}", Tr.s(R.string.work_1_s_2_s_3_s, f.name, r.optInt("added"), r.optInt("removed"), human(r.optLong("before")), human(r.optLong("after"))))
            r.optJSONArray("added_list")?.let { a -> for (i in 0 until a.length()) log("  added ${a.getString(i)}") }
            r.optJSONArray("skipped_list")?.let { a -> for (i in 0 until a.length()) log("  skipped ${a.getString(i)}: already inside", Tr.s(R.string.work_skipped_1_s_already_inside, a.getString(i))) }
            // rename to what the finished file holds (read back from it)
            var finalPath = path
            val d = JSONObject(editor.callAttr("describe", path).toString())
            if (d.optBoolean("ok")) {
                val a = d.getJSONArray("packages")
                val pk = (0 until a.length()).map { a.getJSONObject(it) }.map { o ->
                    NupPkg(o.getInt("index"), o.getInt("kind"), o.getString("title_id"), o.getLong("version"), o.optString("display_version"), o.optString("name"), o.optLong("size"))
                }
                val newName = nameOf(pk, f.nameWithoutExtension)
                val dst = File(f.parentFile, newName)
                when {
                    newName == f.name -> log("Name already matches: $newName", Tr.s(R.string.work_name_already_matches_1_s, newName))
                    dst.exists() -> log("Not renamed: $newName already exists in that folder", Tr.s(R.string.work_not_renamed_1_s_already_exists, newName))
                    f.renameTo(dst) -> { finalPath = dst.absolutePath; log("Renamed to $newName — in Peanuts Native, add this file as the game again.", Tr.s(R.string.work_renamed_to_1_s_in_peanuts, newName)) }
                    else -> log("Not renamed: Android refused renaming to $newName", Tr.s(R.string.work_not_renamed_android_refused_renaming_to, newName))
                }
            } else log("Couldn't read the finished .nup back to name it: ${d.optString("error")}", Tr.s(R.string.work_couldn_t_read_the_finished_nup, d.optString("error")))
            com.nszconverter.tasks.TaskQueue.tag(st.editPkgs.firstOrNull { it.kind != 2 }?.titleId?.let { it.dropLast(3) + "000" }, finalPath)
            _state.update { it.copy(editFile = finalPath, editRemove = emptySet(), editAdd = emptyList(), editAddFiles = emptyList(), editBase = null, editSrc = null, editResume = false, editMerge = false) }
            loadEdit()
        }
    }

    // ------------------------------------------------------------ shared

    private suspend fun <T> pyPoll(block: () -> T): T = coroutineScopeIO {
        val poll = viewModelScope.launch {
            while (isActive) {
                runCatching {
                    val o = JSONObject(tools.callAttr("get_progress").toString())
                    val p = com.nszconverter.tasks.Progress.nupTools()
                    _state.update { it.copy(phase = p?.second?.substringBefore(" · ") ?: "", detail = o.optString("detail"), progress = o.optDouble("fraction", 0.0).toFloat()) }
                    p?.let { (f, l) -> com.nszconverter.tasks.TaskQueue.progress(f, l) }
                }
                delay(400)
            }
        }
        try { block() } finally { poll.cancel() }
    }

    private suspend fun <T> coroutineScopeIO(block: suspend () -> T): T = withContext(Dispatchers.IO) { block() }

    /** Puts the work in the queue (Queue tab); it runs in the background when the jobs before it are done. */
    private fun launchTool(tool: NupTool, title: String, block: suspend () -> Unit) {
        com.nszconverter.tasks.TaskQueue.add(title, tool.name) { withContext(Dispatchers.IO) { block() } }
        log("Added to the queue: $title", Tr.s(R.string.work_added_to_the_queue_1_s, title))
    }

    fun stop() {
        NupNative.cancel()
        runCatching { tools.callAttr("cancel") }
        log("Stopping…", Tr.s(R.string.work_stopping))
    }

    fun setCap(mb: Int) = _state.update { it.copy(capMb = mb.coerceIn(8, 256)) }
}
