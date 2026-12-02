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
)

@HiltViewModel
class EdenExportViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val source: EdenSource,
    private val fileManager: FileManager,
    private val prefs: PreferencesRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(EdenUiState())
    val state = _state.asStateFlow()
    private var extraTitleKeys = ""
    private var work: Job? = null

    private val py get() = Python.getInstance().getModule("eden_export")

    init {
        refresh()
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
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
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
                val defaultSel = titles.filter { it.type != "Base" && it.missingNcas == 0 }.map { it.metaId }.toSet()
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

    fun toggle(metaId: String) = _state.update {
        it.copy(selected = if (metaId in it.selected) it.selected - metaId else it.selected + metaId)
    }

    fun selectAll(all: Boolean) = _state.update {
        it.copy(selected = if (all) it.titles.filter { t -> t.missingNcas == 0 }.map { t -> t.metaId }.toSet() else emptySet())
    }

    private suspend fun pollProgress() {
        while (kotlinx.coroutines.currentCoroutineContext().isActive) {
            val p = runCatching { JSONObject(py.callAttr("get_progress").toString()).optDouble("fraction", 0.0).toFloat() }.getOrDefault(0f)
            _state.update { it.copy(progress = p) }
            delay(300)
        }
    }

    fun exportSelected() {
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
                        val name = fileManager.sanitizeFileName(py.callAttr("suggested_name", t.metaId).toString())
                        tree?.findFile(name)?.delete()
                        val doc = tree?.createFile("application/octet-stream", name)
                            ?: error("Can't create file in output folder")
                        val pfd = context.contentResolver.openFileDescriptor(doc.uri, "w")
                            ?: error("Can't open output file")
                        val res = pfd.use { JSONObject(py.callAttr("export_title", t.metaId, it.fd).toString()) }
                        if (!res.optBoolean("ok")) {
                            doc.delete()
                            error(res.optString("error"))
                        }
                        val w = res.optJSONArray("warnings")
                        val warnings = if (w == null) emptyList() else (0 until w.length()).map { w.getString(it) }
                        name to warnings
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
                val p = runCatching { JSONObject(py.callAttr("get_progress").toString()).optDouble("fraction", 0.0).toFloat() }.getOrDefault(0f)
                _state.update { it.copy(progress = p) }
                delay(300)
            }
        }
    }

    override fun onCleared() {
        source.closeAll()
        super.onCleared()
    }
}
