package com.nszconverter.ui.eden

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.chaquo.python.Python
import com.nszconverter.data.eden.EdenProvider
import com.nszconverter.data.eden.EdenSource
import com.nszconverter.data.prefs.PreferencesRepository
import com.nszconverter.data.repository.PythonBridge
import android.os.ParcelFileDescriptor
import java.io.File
import com.nszconverter.nup.NupNaming
import com.nszconverter.nup.NupNative
import com.nszconverter.ui.nup.GameTitle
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
import org.json.JSONObject
import javax.inject.Inject

data class EdenTitle(
    val metaId: String,
    val titleId: String,
    val appId: String,
    val name: String,
    val type: String,
    val version: Int,
    val displayVersion: String,
    val size: Long,
    val missingNcas: Int,
    val missingTitleKeys: Int,
)

enum class ItemState { IDLE, QUEUED, RUNNING, DONE, FAILED }

data class EdenUiState(
    val providers: List<EdenProvider> = emptyList(),
    val sourceUri: Uri? = null,
    val sourceLabel: String? = null,
    val outputUri: String? = null,
    val keysOk: Boolean = false,
    val busy: Boolean = false,
    val status: String = "",
    val progress: Float = 0f,
    val titles: List<EdenTitle> = emptyList(),
    val selected: Set<String> = emptySet(),
    val itemState: Map<String, ItemState> = emptyMap(),
    val log: List<String> = emptyList(),
    val extraTitleKeys: Boolean = false,
    /** Compress each exported NSP to NSZ (what Peanuts Native and Eden read; smallest). */
    val compress: Boolean = true,
    val phase: String = "",
    /** One .nup: the base game file + the selected update/DLC, everything inside (for Peanuts Native). */
    val asNup: Boolean = true,
    val baseFile: String? = null,
    val baseTitles: List<GameTitle> = emptyList(),
    val allFiles: Boolean = true,
) {
    /** The picked base game's title id, in One .nup mode. */
    val baseAppId: String? get() = baseTitles.firstOrNull { it.kind == 0 }?.appId

    /** What the list shows: everything installed, or in One .nup mode only the picked game's update and DLC (nothing before a game is picked). */
    val visibleTitles: List<EdenTitle> get() = when {
        !asNup -> titles
        baseAppId == null -> emptyList()
        else -> titles.filter { it.appId.equals(baseAppId, true) && it.type != "Base" }
    }
}

@HiltViewModel
class EdenExportViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val source: EdenSource,
    private val fileManager: FileManager,
    private val prefs: PreferencesRepository,
    private val python: PythonBridge,
) : ViewModel() {

    private val _state = MutableStateFlow(EdenUiState())
    val state = _state.asStateFlow()
    private var extraTitleKeys = ""
    private var scannedGen = -1

    /** Another screen (Clean up) re-read Eden since our scan: scan again first. */
    private fun staleScan(): Boolean {
        if (scannedGen == source.generation) return false
        log("Eden was read again elsewhere — scanning again; tap the button once it's done.")
        scan()
        return true
    }
    private var work: Job? = null

    private val py get() = Python.getInstance().getModule("eden_export")

    init {
        refresh()
        viewModelScope.launch(Dispatchers.IO) { com.nszconverter.nup.GameLists.refreshAll(context) }
        viewModelScope.launch {
            val p = prefs.preferences.first()
            _state.update { it.copy(outputUri = p.defaultOutputUri) }
        }
    }

    fun refresh() {
        viewModelScope.launch {
            val providers = withContext(Dispatchers.IO) { source.detectProviders() }
            _state.update { it.copy(providers = providers, keysOk = fileManager.keysFile().exists()) }
        }
    }

    private fun log(msg: String) = _state.update { it.copy(log = (it.log + msg).takeLast(200)) }

    fun onSourcePicked(uri: Uri) {
        runCatching {
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }
        // remembered for Clean up (removing what was exported from Eden)
        context.getSharedPreferences("eden", Context.MODE_PRIVATE).edit().putString("tree", uri.toString()).apply()
        val label = source.providerLabelFor(uri) ?: uri.authority
        _state.update { it.copy(sourceUri = uri, sourceLabel = label) }
        scan()
    }

    fun onTitleKeysPicked(uri: Uri) {
        viewModelScope.launch {
            val text = withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) } }
                    .getOrNull().orEmpty()
            }
            extraTitleKeys += "\n" + text
            _state.update { it.copy(extraTitleKeys = true) }
            log("Added title keys from ${fileManager.queryDisplayName(uri) ?: "file"}")
            if (_state.value.sourceUri != null) scan()
        }
    }

    fun onOutputPicked(uri: Uri) {
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }
        viewModelScope.launch { prefs.setDefaultOutputUri(uri.toString()) }
        _state.update { it.copy(outputUri = uri.toString()) }
    }

    fun scan() {
        val uri = _state.value.sourceUri ?: return
        if (!fileManager.keysFile().exists()) {
            log("prod.keys isn't set up — add it in Settings first.")
            return
        }
        work?.cancel()
        work = viewModelScope.launch {
            _state.update { it.copy(busy = true, titles = emptyList(), selected = emptySet(), itemState = emptyMap(), status = "Reading Eden folder…", progress = 0f) }
            try {
                val tree = withContext(Dispatchers.IO) {
                    source.load(uri) { msg -> _state.update { s -> s.copy(status = msg) } }
                }
                scannedGen = source.generation
                log("${tree.ncaCount} NCAs in ${tree.registeredPath}; title keys file: ${if (tree.titleKeysFound) "found" else "not found"}; ticket saves: ${tree.ticketSaves}")
                val req = JSONObject(tree.requestJson)
                if (extraTitleKeys.isNotBlank()) req.put("title_keys", req.optString("title_keys") + "\n" + extraTitleKeys)

                _state.update { it.copy(status = "Reading NCA headers…") }
                val poll = launch { pollProgress() }
                val res = withContext(Dispatchers.IO) {
                    JSONObject(py.callAttr("scan", req.toString(), fileManager.keysFile().absolutePath).toString())
                }
                poll.cancel()
                if (!res.optBoolean("ok")) {
                    log("Scan failed: ${res.optString("error")}")
                    _state.update { it.copy(status = "Scan failed") }
                    return@launch
                }
                val arr = res.getJSONArray("titles")
                val titles = (0 until arr.length()).map { i ->
                    val o = arr.getJSONObject(i)
                    EdenTitle(
                        metaId = o.getString("meta_id"),
                        titleId = o.getString("title_id"),
                        appId = o.getString("app_id"),
                        name = o.optString("name"),
                        type = o.getString("type"),
                        version = o.optInt("version"),
                        displayVersion = o.optString("display_version"),
                        size = o.optLong("size"),
                        missingNcas = o.getJSONArray("missing").length(),
                        missingTitleKeys = o.getJSONArray("missing_titlekeys").length(),
                    )
                }
                val warn = res.optJSONArray("warnings")
                if (warn != null) for (i in 0 until warn.length()) log("⚠ ${warn.getString(i)}")
                val st0 = _state.value.copy(titles = titles)
                val defaultSel = st0.visibleTitles.filter { it.type != "Base" && it.missingNcas == 0 }.map { it.metaId }.toSet()
                _state.update {
                    it.copy(
                        titles = titles,
                        selected = defaultSel,
                        status = "${titles.size} installed title(s) found",
                    )
                }
            } catch (e: Exception) {
                log("Error: ${e.message}")
                _state.update { it.copy(status = "Error") }
            } finally {
                _state.update { it.copy(busy = false, progress = 0f) }
            }
        }
    }

    fun setCompress(v: Boolean) = _state.update { it.copy(compress = v) }

    fun setAsNup(v: Boolean) = _state.update {
        val n = it.copy(asNup = v, allFiles = hasAllFiles())
        // keep only what the new mode shows
        n.copy(selected = n.selected.intersect(n.visibleTitles.map { t -> t.metaId }.toSet()))
    }

    private fun hasAllFiles() = android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.R || android.os.Environment.isExternalStorageManager()

    fun refreshAccess() = _state.update { it.copy(allFiles = hasAllFiles(), keysOk = fileManager.keysFile().exists()) }

    /** The base game's NSP/NSZ/XCI/XCZ (Eden keeps only updates and DLC installed). */
    fun pickBaseFile(uri: Uri) {
        val f = fileManager.resolveDocumentToPath(uri, requireExists = false)
        if (f == null || !f.isFile) { log("That file can't be read as a path. Turn on All files access, and pick a file on the phone storage or SD card."); return }
        viewModelScope.launch {
            val titles = withContext(Dispatchers.IO) {
                val err = NupNative.loadKeys(fileManager.keysFile().absolutePath)
                if (err.isNotEmpty()) { log("Keys: $err"); return@withContext emptyList() }
                val r = NupNative.probe(f.absolutePath)
                if (r.trimStart().startsWith("{")) { log("${f.name}: ${JSONObject(r).optString("error")}"); emptyList() }
                else org.json.JSONArray(r).let { a -> (0 until a.length()).map { i -> a.getJSONObject(i) }.map { o ->
                    GameTitle(o.getString("title_id"), o.getString("app_id"), o.getInt("kind"), o.getLong("version"), o.optString("name"), o.optLong("size"), f.absolutePath, o.optString("display_version"))
                } }
            }
            if (titles.none { it.kind == 0 }) { log("${f.name} has no base game in it."); return@launch }
            _state.update { it.copy(baseFile = f.absolutePath, baseTitles = titles) }
            // tick this game's updates and DLC
            val app = titles.first { it.kind == 0 }.appId
            _state.update { s -> s.copy(selected = s.titles.filter { t -> t.appId.equals(app, true) && t.type != "Base" && t.missingNcas == 0 }.map { t -> t.metaId }.toSet()) }
        }
    }

    /** Peanuts Native's game list says the .nup of the current choice won't play, or null. */
    fun peanutsWarning(st: EdenUiState = _state.value): String? {
        val base = st.baseTitles.firstOrNull { it.kind == 0 } ?: return null
        val chosen = st.visibleTitles.filter { it.metaId in st.selected }
        data class U(val v: Long, val d: String)
        val upd = (chosen.filter { it.type == "Update" }.map { U(it.version.toLong(), it.displayVersion) } +
            st.baseTitles.filter { it.kind == 1 }.map { U(it.version, it.displayVersion) }).maxByOrNull { it.v }
        return com.nszconverter.nup.GameLists.warning(context, base.appId, upd?.v, upd?.d ?: base.displayVersion)
    }

    /** The .nup's name for the current choice, or null when it can't be made yet. */
    fun nupName(st: EdenUiState = _state.value): String? {
        val base = st.baseTitles.firstOrNull { it.kind == 0 } ?: return null
        val chosen = st.visibleTitles.filter { it.metaId in st.selected }
        val title = base.name.ifEmpty { chosen.firstOrNull { it.name.isNotEmpty() }?.name ?: base.appId.uppercase() }
        data class U(val v: Long, val d: String)
        val upd = (chosen.filter { it.type == "Update" }.map { U(it.version.toLong(), it.displayVersion) } +
            st.baseTitles.filter { it.kind == 1 }.map { U(it.version, it.displayVersion) }).maxByOrNull { it.v }
        val dlcs = (chosen.filter { it.type == "DLC" }.map { it.titleId.lowercase() } +
            st.baseTitles.filter { it.kind == 2 }.map { it.titleId.lowercase() }).distinct().size
        return NupNaming.fileName(title, upd?.d, upd?.v, dlcs)
    }

    /** Export the selected update/DLC as plain NSPs next to the output, then build one .nup with the base file; the NSPs are removed after. */
    fun exportAsNup() {
        if (staleScan()) return
        val st = _state.value
        val outUri = st.outputUri ?: return
        val baseFile = st.baseFile ?: run { log("Pick the base game file first."); return }
        val base = st.baseTitles.firstOrNull { it.kind == 0 } ?: return
        val todo = st.visibleTitles.filter { it.metaId in st.selected }
        val other = todo.filter { !it.appId.equals(base.appId, true) }
        if (other.isNotEmpty()) { log("Selected items of another game (${other.first().name.ifEmpty { other.first().appId }}) — untick them; a .nup holds one game."); return }
        val outDir = fileManager.resolveTreeToDir(Uri.parse(outUri))
            ?: run { log("For a .nup, choose an output folder on the phone storage or SD card."); return }
        val name = nupName(st) ?: return
        val out = File(outDir, name)
        if (out.exists()) { log("$name exists already in that folder."); return }
        work = viewModelScope.launch {
            _state.update { s -> s.copy(busy = true, itemState = s.itemState + todo.associate { it.metaId to ItemState.QUEUED }) }
            val tmp = File(outDir, ".eden_tmp").apply { mkdirs() }
            val nsps = mutableListOf<File>()
            try {
                for ((n, t) in todo.withIndex()) {
                    _state.update { s -> s.copy(itemState = s.itemState + (t.metaId to ItemState.RUNNING), status = "Step 1/2 · taking ${n + 1}/${todo.size} out of Eden: ${t.type} ${t.displayVersion.ifEmpty { "v${t.version}" }}", progress = 0f, phase = "exporting") }
                    val poll = launch { pollProgress() }
                    val f = File(tmp, fileManager.sanitizeFileName(py.callAttr("suggested_name", t.metaId).toString()))
                    val res = withContext(Dispatchers.IO) {
                        ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE)
                            .use { JSONObject(py.callAttr("export_title", t.metaId, it.fd).toString()) }
                    }
                    poll.cancel()
                    if (!res.optBoolean("ok")) { _state.update { s -> s.copy(itemState = s.itemState + (t.metaId to ItemState.FAILED)) }; error("${t.type} ${t.titleId}: ${res.optString("error")}") }
                    res.warningList().forEach { log("⚠ $it") }
                    nsps += f
                }
                _state.update { it.copy(status = "Step 2/2 · building $name", progress = 0f, phase = "packing") }
                val poll = launch {
                    while (isActive) {
                        val p = NupNative.progress().split('\t')
                        if (p.size == 3) {
                            val d = p[1].toLongOrNull() ?: 0; val t = p[2].toLongOrNull() ?: 0
                            _state.update { it.copy(progress = if (t > 0) d.toFloat() / t else 0f) }
                        }
                        delay(400)
                    }
                }
                val err = withContext(Dispatchers.IO) {
                    val k = NupNative.loadKeys(fileManager.keysFile().absolutePath)
                    if (k.isNotEmpty()) return@withContext k
                    val unpack = File(context.externalCacheDir ?: context.cacheDir, "nup-unpack").apply { mkdirs() }
                    val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 6)
                    NupNative.writeNup(out.absolutePath, (listOf(baseFile) + nsps.map { it.absolutePath }).toTypedArray(), base.appId, false, 3, 64L shl 20, threads, unpack.absolutePath)
                        .also { unpack.deleteRecursively() }
                }
                poll.cancel()
                if (err.isNotEmpty()) error(err)
                _state.update { s -> s.copy(itemState = s.itemState + todo.associate { it.metaId to ItemState.DONE }) }
                log("✓ $name · ${out.length().humanSize()}")
                _state.update { it.copy(status = "Done: $name") }
            } catch (e: Exception) {
                log("✗ ${e.message}")
                _state.update { it.copy(status = "Failed") }
            } finally {
                withContext(Dispatchers.IO) { nsps.forEach { it.delete() }; if (tmp.list().isNullOrEmpty()) tmp.delete() }
                _state.update { it.copy(busy = false, progress = 0f, phase = "") }
            }
        }
    }

    private fun Long.humanSize(): String = when {
        this >= 1L shl 30 -> "%.2f GB".format(this / (1L shl 30).toDouble())
        else -> "%.0f MB".format(this / (1L shl 20).toDouble())
    }

    fun toggle(metaId: String) = _state.update {
        it.copy(selected = if (metaId in it.selected) it.selected - metaId else it.selected + metaId)
    }

    fun selectAll(all: Boolean) = _state.update {
        it.copy(selected = if (all) it.visibleTitles.filter { t -> t.missingNcas == 0 }.map { t -> t.metaId }.toSet() else emptySet())
    }

    private suspend fun pollProgress() {
        while (kotlinx.coroutines.currentCoroutineContext().isActive) {
            val p = runCatching { JSONObject(py.callAttr("get_progress").toString()).optDouble("fraction", 0.0).toFloat() }.getOrDefault(0f)
            _state.update { it.copy(progress = p) }
            delay(300)
        }
    }

    fun exportSelected() {
        if (staleScan()) return
        val st = _state.value
        val out = st.outputUri ?: return
        val todo = st.titles.filter { it.metaId in st.selected }
        if (todo.isEmpty()) return
        work = viewModelScope.launch {
            _state.update { s -> s.copy(busy = true, itemState = s.itemState + todo.associate { it.metaId to ItemState.QUEUED }) }
            val tree = DocumentFile.fromTreeUri(context, Uri.parse(out))
            var ok = 0
            for ((n, t) in todo.withIndex()) {
                _state.update { s -> s.copy(itemState = s.itemState + (t.metaId to ItemState.RUNNING), status = "Exporting ${n + 1}/${todo.size}: ${t.name.ifEmpty { t.titleId }} ${t.type}", progress = 0f) }
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        val nspName = fileManager.sanitizeFileName(py.callAttr("suggested_name", t.metaId).toString())
                        if (st.compress) exportCompressed(t, nspName, Uri.parse(out)) else exportPlain(t, nspName, tree)
                    }
                }
                result.onSuccess { (name, warnings) ->
                    ok++
                    log("✓ $name")
                    warnings.forEach { log("⚠ $it") }
                    _state.update { s -> s.copy(itemState = s.itemState + (t.metaId to ItemState.DONE)) }
                }.onFailure { e ->
                    log("✗ ${t.titleId} ${t.type}: ${e.message}")
                    _state.update { s -> s.copy(itemState = s.itemState + (t.metaId to ItemState.FAILED)) }
                }
            }
            _state.update { it.copy(busy = false, progress = 0f, status = "Exported $ok of ${todo.size}") }
        }
        // progress poller for the whole export run
        viewModelScope.launch {
            while (work?.isActive == true) {
                val (phase, frac) = python.compressProgress()
                val p = if (phase != "idle") frac
                else runCatching { JSONObject(py.callAttr("get_progress").toString()).optDouble("fraction", 0.0).toFloat() }.getOrDefault(0f)
                _state.update { it.copy(progress = p, phase = if (phase != "idle") phase else "exporting") }
                delay(300)
            }
        }
    }

    /** Write the NSP straight into the output folder. */
    private fun exportPlain(t: EdenTitle, name: String, tree: DocumentFile?): Pair<String, List<String>> {
        tree?.findFile(name)?.delete()
        val doc = tree?.createFile("application/octet-stream", name) ?: error("Can't create file in output folder")
        val pfd = context.contentResolver.openFileDescriptor(doc.uri, "w") ?: error("Can't open output file")
        val res = pfd.use { JSONObject(py.callAttr("export_title", t.metaId, it.fd).toString()) }
        if (!res.optBoolean("ok")) {
            doc.delete()
            error(res.optString("error"))
        }
        return name to res.warningList()
    }

    /**
     * Write the NSP to a temp folder, compress it with nsz (block mode, level and
     * verify from Settings) and move the .nsz into the output folder. The temp
     * folder sits inside the output folder when that is a real path (so the move
     * is a rename), else in the app's external cache.
     */
    private suspend fun exportCompressed(t: EdenTitle, nspName: String, treeUri: Uri): Pair<String, List<String>> {
        val root = fileManager.resolveTreeToDir(treeUri) ?: fileManager.workingOutputDir()
        val tmp = File(root, ".eden_tmp").apply { mkdirs() }
        val nsp = File(tmp, nspName)
        try {
            val res = ParcelFileDescriptor.open(
                nsp,
                ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE,
            ).use { JSONObject(py.callAttr("export_title", t.metaId, it.fd).toString()) }
            if (!res.optBoolean("ok")) error(res.optString("error"))
            val warnings = res.warningList()

            val p = prefs.preferences.first()
            val threads = Runtime.getRuntime().availableProcessors().coerceIn(1, 8)
            val c = python.compress(nsp.absolutePath, tmp.absolutePath, p.compressionLevel, threads, p.verifyIntegrity)
            nsp.delete()
            if (!c.success) error("NSZ compression failed: ${c.error}")
            val nsz = File(c.outputPath)
            val nszName = nspName.removeSuffix(".nsp") + ".nsz"
            DocumentFile.fromTreeUri(context, treeUri)?.findFile(nszName)?.delete()
            fileManager.moveOrCopyToTree(nsz, treeUri, nszName) ?: error("Couldn't move ${nsz.name} to the output folder")
            nsz.delete()
            return nszName to warnings
        } finally {
            nsp.delete()
            runCatching { if (tmp.list().isNullOrEmpty()) tmp.delete() }
        }
    }

    private fun JSONObject.warningList(): List<String> {
        val w = optJSONArray("warnings") ?: return emptyList()
        return (0 until w.length()).map { w.getString(it) }
    }

    override fun onCleared() {
        source.closeAll()
        super.onCleared()
    }
}
