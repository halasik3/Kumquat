package com.nszconverter.ui.nup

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
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import javax.inject.Inject

enum class NupTool { GAME, FOLDER, COMPRESS }

data class GameTitle(val titleId: String, val appId: String, val kind: Int, val version: Long, val name: String, val size: Long, val file: String, val displayVersion: String = "") {
    val kindLabel get() = when (kind) { 0 -> "Base"; 1 -> "Update"; else -> "DLC" }
}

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
    val keepBase: Boolean = false,
    val deleteInputs: Boolean = false,
    // 2. folder -> .nup
    val folder: String? = null,
    val folderOutDir: String? = null,
    val folderDelete: Boolean = true,
    val folderResume: Boolean = false,
    // 3. compress a .nup
    val nupFile: String? = null,
    val nupResume: Boolean = false,
    // shared
    val capMb: Int = 64,
)

@HiltViewModel
class NupViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val fileManager: FileManager,
) : ViewModel() {

    private val _state = MutableStateFlow(NupUiState())
    val state = _state.asStateFlow()
    private var work: Job? = null
    private val tools get() = Python.getInstance().getModule("nup_tools")

    init {
        refresh()
        viewModelScope.launch(Dispatchers.IO) { com.nszconverter.nup.PeanutsSupport.refresh(context) }
    }

    fun refresh() = _state.update {
        it.copy(allFiles = hasAllFiles(), keysOk = fileManager.keysFile().exists())
    }

    private fun hasAllFiles() = Build.VERSION.SDK_INT < Build.VERSION_CODES.R || Environment.isExternalStorageManager()

    private fun log(s: String) = _state.update { it.copy(log = (it.log + s).takeLast(120)) }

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
        else -> "$b B"
    }

    // ------------------------------------------------------------ 1. game files -> .nup

    fun pickGameFiles(uris: List<Uri>) {
        val paths = uris.mapNotNull { pathOf(it, dir = false) }
        if (paths.size < uris.size) log("Some files aren't on the phone storage or SD card, or All files access is off — skipped.")
        if (paths.isEmpty()) return
        val all = (_state.value.gameInputs + paths).distinct()
        _state.update { it.copy(gameInputs = all, gameTitles = emptyList()) }
        viewModelScope.launch {
            val err = withContext(Dispatchers.IO) { NupNative.loadKeys(fileManager.keysFile().absolutePath) }
            if (err.isNotEmpty()) { log("Keys: $err"); return@launch }
            val titles = withContext(Dispatchers.IO) {
                all.flatMap { p ->
                    val r = NupNative.probe(p)
                    if (r.trimStart().startsWith("{")) { log("${File(p).name}: ${JSONObject(r).optString("error")}"); emptyList() }
                    else JSONArray(r).let { a -> (0 until a.length()).map { i -> a.getJSONObject(i) }.map { o ->
                        GameTitle(o.getString("title_id"), o.getString("app_id"), o.getInt("kind"), o.getLong("version"), o.optString("name"), o.optLong("size"), p, o.optString("display_version"))
                    } }
                }
            }
            _state.update { it.copy(gameTitles = titles) }
            if (_state.value.gameOutDir == null) _state.update { it.copy(gameOutDir = File(all.first()).parent) }
        }
    }

    fun clearGame() = _state.update { it.copy(gameInputs = emptyList(), gameTitles = emptyList()) }
    fun pickGameOut(uri: Uri) { pathOf(uri, dir = true)?.let { p -> _state.update { it.copy(gameOutDir = p) } } ?: log("That folder can't be written as a path. Pick one on the phone storage or SD card.") }
    fun setKeepBase(v: Boolean) = _state.update { it.copy(keepBase = v) }
    fun setDeleteInputs(v: Boolean) = _state.update { it.copy(deleteInputs = v) }

    fun startGame() {
        val st = _state.value
        val apps = st.gameTitles.map { it.appId }.distinct()
        if (apps.size != 1) { log(if (apps.isEmpty()) "No game found in those files." else "Those files hold more than one game (${apps.joinToString()}). Pick one game's files."); return }
        val app = apps.single()
        val outDir = st.gameOutDir ?: return
        val out = File(outDir, nupNameFor(st.gameTitles))
        if (out.exists()) { log("${out.name} exists already in that folder."); return }
        val need = st.gameTitles.sumOf { it.size } / 2
        val free = freeAt(outDir)
        if (free in 0 until need) log("⚠ ${human(free)} free; the .nup could need up to ${human(need)}. It stops cleanly if space runs out.")
        launchTool(NupTool.GAME) {
            val tmp = File(context.externalCacheDir ?: context.cacheDir, "nup-unpack").apply { mkdirs() }
            val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 6)
            val poll = viewModelScope.launch { while (isActive) { pollNative(); delay(400) } }
            val err = NupNative.writeNup(out.absolutePath, st.gameInputs.toTypedArray(), app, st.keepBase, 3, st.capMb.toLong() shl 20, threads, tmp.absolutePath)
            poll.cancel()
            tmp.deleteRecursively()
            if (err.isNotEmpty()) error(err)
            log("✓ ${out.name}: ${human(out.length())} (inputs ${human(st.gameInputs.sumOf { File(it).length() })})")
            if (st.deleteInputs) {
                st.gameInputs.forEach { p -> if (File(p).delete()) log("Deleted ${File(p).name}") }
                _state.update { it.copy(gameInputs = emptyList(), gameTitles = emptyList()) }
            }
        }
    }

    /** Peanuts Native's game list says this game/version won't play (null: fine, or not a single game). */
    fun peanutsWarning(st: NupUiState): String? {
        val apps = st.gameTitles.map { it.appId }.distinct()
        if (apps.size != 1) return null
        val upd = st.gameTitles.filter { it.kind == 1 }.maxByOrNull { it.version }
        val ver = upd?.displayVersion ?: st.gameTitles.firstOrNull { it.kind == 0 }?.displayVersion
        return com.nszconverter.nup.PeanutsSupport.warning(context, apps.single(), ver)
    }

    fun previewName(st: NupUiState): String? =
        if (st.gameTitles.isEmpty() || st.gameTitles.map { it.appId }.distinct().size != 1) null else nupNameFor(st.gameTitles)

    /** "Title (Update 1.5.0) + 3 DLCs.nup" from the probed titles. */
    private fun nupNameFor(titles: List<GameTitle>): String {
        val name = titles.firstOrNull { it.kind == 0 && it.name.isNotEmpty() }?.name
            ?: titles.firstOrNull { it.name.isNotEmpty() }?.name ?: titles.first().appId.uppercase()
        val upd = titles.filter { it.kind == 1 }.maxByOrNull { it.version }
        val dlcs = titles.filter { it.kind == 2 }.map { it.titleId.lowercase() }.distinct().size
        return com.nszconverter.nup.NupNaming.fileName(name, upd?.displayVersion, upd?.version, dlcs)
    }

    private fun pollNative() {
        val p = NupNative.progress().split('\t')
        if (p.size == 3) {
            val done = p[1].toLongOrNull() ?: 0; val total = p[2].toLongOrNull() ?: 0
            _state.update { it.copy(phase = stepLabel(p[0]), detail = p[0], progress = if (total > 0) done.toFloat() / total else 0f) }
        }
    }

    private fun stepLabel(step: String) = when {
        step.startsWith("unpack/") -> "Unpacking a solid NSZ"
        step.startsWith("check/") -> "Checking compressed data"
        step.endsWith("/romfs") -> "Writing game data"
        step.endsWith("/exefs") -> "Writing code"
        step == "toc" -> "Finishing"
        step == "probe" -> "Reading files"
        else -> step
    }

    // ------------------------------------------------------------ 2. folder -> .nup

    fun pickFolder(uri: Uri) {
        val p = pathOf(uri, dir = true) ?: run { log("That folder can't be read as a path. Turn on All files access, and pick a folder on the phone storage or SD card."); return }
        _state.update { it.copy(folder = p, folderOutDir = it.folderOutDir ?: File(p).parent) }
        checkFolderResume()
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

    fun startFolder() {
        val st = _state.value
        val src = st.folder ?: return
        val out = folderOut() ?: return
        if (out.absolutePath.startsWith(File(src).absolutePath + "/")) {
            log("Put the .nup outside the folder being packed."); return
        }
        launchTool(NupTool.FOLDER) {
            val r = pyPoll { JSONObject(tools.callAttr("pack_folder", src, out.absolutePath, 3, st.capMb.toLong() shl 20, st.folderDelete, 4).toString()) }
            if (!r.optBoolean("ok")) error(r.optString("error"))
            log("✓ ${out.name}: ${human(r.optLong("bytes"))} from ${human(r.optLong("original"))}${if (r.optBoolean("resumed")) " (resumed)" else ""}")
            if (st.folderDelete) log("The dump folder's files were removed as they were packed.")
            _state.update { it.copy(folderResume = false) }
        }
    }

    // ------------------------------------------------------------ 3. compress a .nup

    fun pickNup(uri: Uri) {
        val p = pathOf(uri, dir = false) ?: run { log("That file can't be read as a path. Turn on All files access, and pick a .nup on the phone storage or SD card."); return }
        if (!p.endsWith(".nup", true)) { log("Pick a .nup file."); return }
        val r = runCatching { tools.callAttr("unfinished", p).toString() }.getOrDefault("")
        _state.update { it.copy(nupFile = p, nupResume = r == "inplace") }
    }

    fun startCompress() {
        val st = _state.value
        val p = st.nupFile ?: return
        val f = File(p)
        launchTool(NupTool.COMPRESS) {
            val inPlace = st.nupResume || freeAt(f.parent ?: p) < f.length() + (256L shl 20)
            log(if (inPlace) "Not enough free space for a second copy: compressing inside the file. Don't open the game until it's done; if it stops, tap Compress again to continue."
                else "Writing a compressed copy, then replacing the original.")
            val r = pyPoll {
                JSONObject(
                    if (inPlace) tools.callAttr("compress_nup_inplace", p, 3, st.capMb.toLong() shl 20, 4).toString()
                    else tools.callAttr("compress_nup", p, p, 3, st.capMb.toLong() shl 20, 4).toString(),
                )
            }
            if (!r.optBoolean("ok")) error(r.optString("error"))
            log("✓ ${f.name}: ${human(r.optLong("before"))} → ${human(r.optLong("after"))}")
            _state.update { it.copy(nupResume = false) }
        }
    }

    // ------------------------------------------------------------ shared

    private suspend fun <T> pyPoll(block: () -> T): T = coroutineScopeIO {
        val poll = viewModelScope.launch {
            while (isActive) {
                runCatching {
                    val o = JSONObject(tools.callAttr("get_progress").toString())
                    val ph = when (o.optString("phase")) { "scan" -> "Reading the folder"; "pack" -> "Packing"; "compress" -> "Compressing"; "finish" -> "Finishing"; "verify" -> "Checking"; else -> "" }
                    _state.update { it.copy(phase = ph, detail = o.optString("detail"), progress = o.optDouble("fraction", 0.0).toFloat()) }
                }
                delay(400)
            }
        }
        try { block() } finally { poll.cancel() }
    }

    private suspend fun <T> coroutineScopeIO(block: suspend () -> T): T = withContext(Dispatchers.IO) { block() }

    private fun launchTool(tool: NupTool, block: suspend () -> Unit) {
        if (_state.value.busy) return
        work = viewModelScope.launch {
            _state.update { it.copy(busy = true, running = tool, phase = "Starting", detail = "", progress = 0f) }
            try {
                withContext(Dispatchers.IO) { block() }
            } catch (e: Exception) {
                log("✗ ${e.message}")
            } finally {
                _state.update { it.copy(busy = false, running = null, phase = "", detail = "", progress = 0f) }
                refresh()
            }
        }
    }

    fun stop() {
        NupNative.cancel()
        runCatching { tools.callAttr("cancel") }
        log("Stopping…")
    }

    fun setCap(mb: Int) = _state.update { it.copy(capMb = mb.coerceIn(8, 256)) }
}
