package com.nszconverter.ui.home

import com.nszconverter.R
import com.nszconverter.util.fail
import com.nszconverter.util.Tr
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nszconverter.data.prefs.PreferencesRepository
import com.nszconverter.data.repository.ConversionRepository
import com.nszconverter.domain.model.ConversionJob
import com.nszconverter.domain.model.JobStatus
import com.nszconverter.domain.model.KeysStatus
import com.nszconverter.domain.usecase.ObserveJobsUseCase
import com.nszconverter.domain.usecase.StartConversionUseCase
import com.nszconverter.util.FileManager
import com.nszconverter.util.Formats
import com.nszconverter.util.humanBytes
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject

data class HomeUiState(
    val jobs: List<ConversionJob> = emptyList(),
    val keysStatus: KeysStatus = KeysStatus.NotConfigured,
    val outputDirUri: String? = null,
    val pendingPick: List<Uri> = emptyList(),
    val freeBytes: Long = -1,
    val requiredBytes: Long = 0,
    /** NSP / NSZ / XCI / XCZ picks become a .nup instead of their compressed / uncompressed twin. */
    val toNup: Boolean = false,
)

@HiltViewModel
class HomeViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val observeJobs: ObserveJobsUseCase,
    private val startConversion: StartConversionUseCase,
    private val repo: ConversionRepository,
    private val prefs: PreferencesRepository,
    private val fileManager: FileManager,
    private val python: com.nszconverter.data.repository.PythonBridge,
) : ViewModel() {

    private val _pending = MutableStateFlow<List<Uri>>(emptyList())
    private val _keys = MutableStateFlow<KeysStatus>(KeysStatus.NotConfigured)
    private val _toNup = MutableStateFlow(false)
    fun setToNup(v: Boolean) { _toNup.value = v }

    val state = combine(
        observeJobs(),
        prefs.preferences.map { it.defaultOutputUri },
        _pending,
        _keys,
        _toNup,
    ) { jobs, outputUri, pending, keys, toNup ->
        val required = pending.sumOf { uri ->
            val size = fileManager.querySize(uri).coerceAtLeast(0L)
            val name = fileManager.queryDisplayName(uri) ?: ""
            Formats.estimateOutputBytes(name, size)
        }
        val free = outputUri?.let { fileManager.availableTreeBytes(Uri.parse(it)) } ?: fileManager.availableInternalBytes()
        HomeUiState(jobs, keys, outputUri, pending, free, required, toNup)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), HomeUiState())

    init {
        refreshKeys()
        viewModelScope.launch { com.nszconverter.util.KeysChanged.n.collect { refreshKeys() } }
    }

    fun refreshKeys() {
        viewModelScope.launch {
            _keys.value = repo.currentKeysStatus()
        }
    }

    fun onFilesPicked(uris: List<Uri>) {
        val resolver = context.contentResolver
        uris.forEach { uri ->
            runCatching {
                resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        _pending.value = uris
    }

    fun onOutputPicked(uri: Uri) {
        val resolver: ContentResolver = context.contentResolver
        runCatching {
            resolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }
        viewModelScope.launch { prefs.setDefaultOutputUri(uri.toString()) }
    }

    /** "Make .nup" picks whose game isn't on the .nup game lists, waiting for the user's answer. */
    private val _unlisted = MutableStateFlow<List<com.nszconverter.ui.components.Unlisted>>(emptyList())
    val unlisted = _unlisted.asStateFlow()
    fun cancelUnlisted() { _unlisted.value = emptyList() }
    fun answerUnlisted(asNup: Set<String>) { _unlisted.value = emptyList(); startConversions(asNup) }

    /** The game (app id, name) in a file, or null when it can't be read. Blocking. */
    private fun gameIn(f: java.io.File): Triple<String, String, String?>? = runCatching {
        if (com.nszconverter.nup.NupNative.loadKeys(fileManager.keysFile().absolutePath).isNotEmpty()) return null
        val r = com.nszconverter.nup.NupNative.probe(f.absolutePath)
        if (r.trimStart().startsWith("{")) return null
        val a = org.json.JSONArray(r).let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
        val app = a.map { it.getString("app_id") }.distinct().singleOrNull() ?: return null
        val upd = a.filter { it.getInt("kind") == 1 }.maxByOrNull { it.getLong("version") }
        val disp = upd?.optString("display_version")?.ifEmpty { null } ?: a.firstOrNull { it.getInt("kind") == 0 }?.optString("display_version")
        Triple(app.lowercase(), a.firstOrNull { it.optString("name").isNotEmpty() }?.optString("name") ?: app.uppercase(),
            com.nszconverter.nup.GameLists.mismatch(context, app, upd?.getLong("version"), disp))
    }.getOrNull()

    /** [asNup]: "Make .nup" files off the .nup game lists the user still wants as .nup (null: ask first). */
    fun startConversions(asNup: Set<String>? = null) {
        val current = state.value
        val output = current.outputDirUri ?: return
        if (current.pendingPick.isEmpty()) return

        viewModelScope.launch {
            // .nup picks, and any pick when ".nup" is chosen, go to the Repack queue (they need real paths)
            val outDir = fileManager.resolveTreeToDir(Uri.parse(output))?.absolutePath ?: com.nszconverter.util.GlobalFolders.switch1(context)
            val keys = fileManager.keysFile().absolutePath
            val repack = current.pendingPick.filter { uri ->
                val ext = Formats.extensionOf(fileManager.queryDisplayName(uri) ?: "")
                ext == "nup" || (current.toNup && Formats.isSupported("x.$ext"))
            }
            // "Make .nup": a game off the .nup game lists becomes an .nsz / .xcz instead, unless the user says otherwise
            val offList = HashMap<String, String>()   // file path -> game name
            val expList = HashSet<String>()           // of those: experimental (Banana Native profile, not verified)
            val appOf = HashMap<String, String>()     // file path -> app id
            val mismOf = HashMap<String, String>()    // file path -> its profile is for another version
            if (current.toNup) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                for (uri in repack) {
                    if (Formats.extensionOf(fileManager.queryDisplayName(uri) ?: "") == "nup") continue
                    val f = fileManager.resolveDocumentToPath(uri, requireExists = true) ?: continue
                    val (app, game, mism) = gameIn(f) ?: continue
                    if (mism != null) mismOf[f.absolutePath] = mism
                    if (!com.nszconverter.nup.GameLists.listed(context, app) || mism != null) {
                        offList[f.absolutePath] = game
                        appOf[f.absolutePath] = app
                        if (com.nszconverter.nup.GameLists.experimental(context, app)) expList += f.absolutePath
                    }
                }
            }
            if (asNup == null && offList.isNotEmpty()) {
                _unlisted.value = offList.map { (path, game) -> com.nszconverter.ui.components.Unlisted(path, "$game\n${java.io.File(path).name}", path in expList, supported = com.nszconverter.nup.GameLists.listed(context, appOf[path] ?: ""),
                    profiles = com.nszconverter.nup.GameLists.profiles(context, appOf[path] ?: ""), mismatch = mismOf[path]) }
                return@launch
            }
            val skipped = mutableListOf<String>()
            for (uri in repack) {
                val name = fileManager.queryDisplayName(uri) ?: continue
                val file = fileManager.resolveDocumentToPath(uri, requireExists = true)
                if (file == null || outDir == null) {
                    android.widget.Toast.makeText(context, com.nszconverter.util.Tr.s(R.string.msg_1_s_pick_it_and_the, name), android.widget.Toast.LENGTH_LONG).show()
                    continue
                }
                if (file.absolutePath in offList && file.absolutePath !in asNup.orEmpty()) {
                    // off the lists: compress it for Eden instead (an .nsz / .xcz is already that)
                    if (Formats.modeOf(name) == com.nszconverter.util.ConversionMode.COMPRESS)
                        com.nszconverter.tasks.TaskQueue.add("$name → .${Formats.extensionOf(Formats.outputName(name))}", "CONVERT") { convert(uri, name, Uri.parse(output)) }
                    else skipped += name
                    continue
                }
                if (Formats.extensionOf(name) == "nup")
                    com.nszconverter.tasks.TaskQueue.add("$name → .nsz", "CONVERT") { com.nszconverter.tasks.RepackOps.nupToNsz(file, outDir, keys) }
                else
                    com.nszconverter.tasks.TaskQueue.add("$name → .nup", "CONVERT") { com.nszconverter.tasks.RepackOps.toNup(file, outDir, keys, context.externalCacheDir ?: context.cacheDir) }
            }
            // .nsp ⇄ .nsz / .xci ⇄ .xcz: one queue job each, run one after another with the Repack jobs
            for (uri in current.pendingPick - repack.toSet()) {
                val name = fileManager.queryDisplayName(uri) ?: continue
                if (!Formats.isSupported(name)) continue
                com.nszconverter.tasks.TaskQueue.add("$name → .${Formats.extensionOf(Formats.outputName(name))}", "CONVERT") { convert(uri, name, Uri.parse(output)) }
            }
            if (skipped.isNotEmpty()) android.widget.Toast.makeText(context,
                com.nszconverter.util.Tr.s(R.string.msg_kept_as_they_are_already_compressed, skipped.joinToString(", ")), android.widget.Toast.LENGTH_LONG).show()
            _pending.value = emptyList()
        }
    }

    /** Compress or decompress one file into the output folder (a queue job; throws on failure). */
    private suspend fun convert(src: Uri, name: String, outTree: Uri) {
        val log = { l: String -> com.nszconverter.tasks.TaskQueue.log(l) }
        val compress = Formats.modeOf(name) == com.nszconverter.util.ConversionMode.COMPRESS
        val keys = fileManager.keysFile()
        if (!keys.exists() || keys.length() == 0L) fail("prod.keys isn't set up (Settings)", Tr.s(R.string.jobwork_prod_keys_isn_t_set_up))
        python.setupKeys(keys.absolutePath)
        val size = fileManager.querySize(src).coerceAtLeast(0L)
        val direct = fileManager.resolveDocumentToPath(src, requireExists = true)
        val outDir = fileManager.resolveTreeToDir(outTree)
        val work = outDir ?: fileManager.workingOutputDir()
        val need = (if (direct == null) size else 0L) + Formats.estimateOutputBytes(name, size).coerceAtLeast(size) + 256L * 1024 * 1024
        val free = fileManager.availableBytes(work)
        log("${if (compress) "Compressing" else "Decompressing"} $name (${size.humanBytes()})")
        if (free < need) fail("Not enough space in ${work.absolutePath}: needs ${need.humanBytes()}, ${free.humanBytes()} free", Tr.s(R.string.jobwork_not_enough_space_in_1_s, work.absolutePath, need.humanBytes(), free.humanBytes()))
        val id = UUID.randomUUID().toString().take(8)
        val copy = if (direct == null) java.io.File(fileManager.workingOutputDir(), "$id.${Formats.extensionOf(name)}") else null
        val tmp = java.io.File(work, ".nsz_tmp_$id").apply { mkdirs() }
        try {
            val input = direct ?: copy!!.also {
                log(Tr.s(R.string.jobwork_copying_the_file_to_app_storage))
                com.nszconverter.tasks.TaskQueue.progress(0f, com.nszconverter.util.Tr.s(R.string.msg_copying))
                if (!fileManager.copyUriToFile(src, it) || it.length() == 0L) fail("Couldn't read $name", Tr.s(R.string.jobwork_couldn_t_read_1_s, name))
            }
            com.nszconverter.tasks.TaskQueue.progress(0f, if (compress) com.nszconverter.util.Tr.s(R.string.msg_compressing) else com.nszconverter.util.Tr.s(R.string.msg_decompressing))
            val p = prefs.preferences.first()
            val r = if (compress) python.compress(input.absolutePath, tmp.absolutePath, p.compressionLevel,
                com.nszconverter.util.Opts.threadsOr(1, 8), p.verifyIntegrity)
            else python.decompress(input.absolutePath, tmp.absolutePath)
            if (!r.success) {
                r.stderrTail.lines().filter { it.isNotBlank() }.takeLast(30).forEach { log(it) }
                error(r.error.ifEmpty { "nsz failed" })
            }
            val made = java.io.File(r.outputPath)
            if (!made.exists() || made.length() == 0L) fail("nsz didn't write an output file", Tr.s(R.string.jobwork_nsz_didn_t_write_an_output))
            com.nszconverter.tasks.TaskQueue.progress(0.97f, com.nszconverter.util.Tr.s(R.string.msg_saving))
            val outName = fileManager.sanitizeFileName(Formats.outputName(name))
            fileManager.moveOrCopyToTree(made, outTree, outName) ?: fail("Couldn't write to the output folder", Tr.s(R.string.jobwork_couldn_t_write_to_the_output))
            log("✓ $outName (${made.length().humanBytes()}) in %.0f s".format(r.durationSeconds))
            if (p.deleteSourceOnSuccess) {
                val gone = runCatching { androidx.documentfile.provider.DocumentFile.fromSingleUri(context, src)?.delete() == true }.getOrDefault(false)
                log(if (gone) "Deleted the original $name" else "⚠ Couldn't delete the original $name")
            }
        } finally {
            copy?.let { fileManager.cleanupCache(it) }
            fileManager.cleanupDir(tmp)
        }
    }

    fun cancelJob(id: String) = viewModelScope.launch { repo.cancelJob(id) }
    fun deleteJob(id: String) = viewModelScope.launch { repo.deleteJob(id) }
    fun cancelAll() = viewModelScope.launch { repo.cancelAll() }
}
