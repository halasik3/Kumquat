package com.nszconverter.ui.eden

import com.nszconverter.util.shownMessage
import com.nszconverter.R
import com.nszconverter.util.fail
import com.nszconverter.util.Tr
import com.nszconverter.util.humanBytes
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

/** Where Read Eden found things (shown in step 1). */
data class EdenWhere(val nand: String, val ncas: Int, val keys: String?, val tickets: String?, val ticketSaves: Int, val newFolders: List<String>)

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
    /** Of those, how many Eden has as a personalized ticket (tied to the console it was bought on). */
    val personalizedKeys: Int = 0,
    /** Every NCA of this title in Eden's NAND (its CNMT's own included), for removing it. */
    val ncas: List<String> = emptyList(),
    /** A DLC: the oldest game version (update number) it's made for; 0 none or unknown. */
    val required: Long = 0,
)

/** One update / DLC headed into the .nup; from = "Eden" or the file it's in; metaId set for Eden's. */
data class Pkg(val titleId: String, val kind: Int, val version: Long, val displayVersion: String, val from: String, val metaId: String?)

enum class ItemState { IDLE, QUEUED, RUNNING, DONE, FAILED }

/**
 * Games just built from Eden: what Eden still has of each (game, update, DLC), offered for removal to free space.
 * App-wide, so the question shows on whatever screen is open when the build finishes ([EdenFreeDialog]).
 */
object EdenFreeOffer {
    private val _games = kotlinx.coroutines.flow.MutableStateFlow<List<Pair<String, List<EdenTitle>>>>(emptyList())
    val games = _games.asStateFlow()
    private var remover: ((List<EdenTitle>, String) -> Unit)? = null
    /** Game name → the base game file it was built from (the user's own NSP / NSZ / XCI, now inside the new file too). */
    private val _bases = kotlinx.coroutines.flow.MutableStateFlow<Map<String, String>>(emptyMap())
    val bases = _bases.asStateFlow()

    fun offer(name: String, titles: List<EdenTitle>, baseFile: String?, remove: (List<EdenTitle>, String) -> Unit) {
        remover = remove
        _games.update { l -> l.filter { it.first != name } + (name to titles) }
        _bases.update { m -> if (baseFile != null && java.io.File(baseFile).isFile) m + (name to baseFile) else m - name }
    }

    fun keep() { _games.value = emptyList(); _bases.value = emptyMap() }

    /** [alsoBase]: also delete the chosen games' base game files. */
    fun remove(names: Set<String>, alsoBase: Boolean = false) {
        val chosen = _games.value.filter { it.first in names }.flatMap { it.second }
        val files = if (alsoBase) _bases.value.filterKeys { it in names }.values.distinct() else emptyList()
        _games.value = emptyList(); _bases.value = emptyMap()
        if (chosen.isNotEmpty()) remover?.invoke(chosen, "Remove ${names.size} built game(s) from Eden")
        if (files.isNotEmpty()) com.nszconverter.tasks.TaskQueue.add("Delete ${files.size} base game file(s)", "EDEN") {
            files.forEach { p ->
                val f = java.io.File(p); val size = f.length()
                if (f.delete()) com.nszconverter.tasks.TaskQueue.log("✓ Deleted ${f.name} · freed ${size.humanBytes()}")
                else fail("Couldn't delete ${f.name}", Tr.s(R.string.edenwork_couldn_t_delete_1_s, f.name))
            }
        }
    }
}

data class EdenUiState(
    /** Games off the .nup game lists waiting for the user's answer; [unlistedAll]: asked by "Queue all games". */
    val unlisted: List<com.nszconverter.ui.components.Unlisted> = emptyList(),
    val unlistedAll: Boolean = false,
    /** "Queue all games": the games skipped (no base file), shown under the list. */
    val allSkipped: String? = null,
    /** A message that needs an OK (e.g. why nothing could be queued). */
    val notice: String? = null,
    /** Games whose updates / DLC are in Eden while the game itself is gone (not in Eden, not in the folders): offered for removal. */
    val orphans: List<Pair<String, List<EdenTitle>>> = emptyList(),
    val providers: List<EdenProvider> = emptyList(),
    /** The last read found no title keys file of Eden's: offer to open Eden's app folder for its keys. */
    val keysMissing: Boolean = false,
    /** What the last Read Eden found where: NAND, keys, tickets (null: not found), and Eden's own game folders. */
    val where: EdenWhere? = null,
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
    /** One .nup with the base file: now Build › Files (Eden's updates and DLC ticked in there); this page saves them as files. */
    val asNup: Boolean = false,
    val baseFile: String? = null,
    val baseTitles: List<GameTitle> = emptyList(),
    val allFiles: Boolean = true,
    /** Update / DLC files from outside Eden (NSP / NSZ / XCI / XCZ) to put in the .nup too. */
    val extraTitles: List<GameTitle> = emptyList(),
    /** The Switch 1 games folder from setup: where a .nup goes when no output folder was picked here. */
    val defaultDir: String? = null,
    /** Files mode: a game's update and DLC in one file (true) or one file each. */
    val combine: Boolean = true,
    /** Files mode: remove each title from Eden as soon as its file is written (frees space as it goes). */
    val removeFromEden: Boolean = false,
    /** This game's files found in Download / ROM folders (suggestions). */
    val found: List<GameTitle> = emptyList(),
    val finding: Boolean = false,
) {
    /** Found files worth offering: update / DLC not added yet and newer than what's chosen. */
    val suggestions: List<GameTitle> get() {
        val pk = chosenPackages
        val added = extraTitles.map { it.file }.toSet() + listOfNotNull(baseFile)
        return found.filter { f ->
            f.kind != 0 && f.file !in added && when (f.kind) {
                1 -> f.version > (pk.firstOrNull { it.kind == 1 }?.version ?: -1)
                else -> f.version > (pk.firstOrNull { it.titleId == f.titleId.lowercase() }?.version ?: -1)
            }
        }
    }

    /** Updates and DLC that will go in: Eden's ticked ones + outside files + what the base file holds; for each title the newest wins. */
    val chosenPackages: List<Pkg> get() {
        val app = baseAppId ?: return emptyList()
        val eden = visibleTitles.filter { it.metaId in selected }.map { Pkg(it.titleId.lowercase(), if (it.type == "Update") 1 else 2, it.version.toLong(), it.displayVersion, "Eden", it.metaId) }
        val outside = extraTitles.filter { it.appId.equals(app, true) && it.kind != 0 }.map { Pkg(it.titleId.lowercase(), it.kind, it.version, it.displayVersion, it.file, null) }
        val inBase = baseTitles.filter { it.kind != 0 }.map { Pkg(it.titleId.lowercase(), it.kind, it.version, it.displayVersion, baseFile ?: "", null) }
        // one update per game: the newest of all; DLC: newest per title id
        val all = eden + outside + inBase
        val upd = all.filter { it.kind == 1 }.maxByOrNull { it.version }
        val dlc = all.filter { it.kind == 2 }.groupBy { it.titleId }.values.map { g -> g.maxBy { it.version } }
        return listOfNotNull(upd) + dlc
    }

    /** The picked base game's title id, in One .nup mode. */
    val baseAppId: String? get() = baseTitles.firstOrNull { it.kind == 0 }?.appId

    /** What the list shows: everything installed, or in One .nup mode only the picked game's update and DLC (nothing before a game is picked). */
    val visibleTitles: List<EdenTitle> get() = when {
        !asNup -> titles.filter { it.type != "Base" }       // updates and DLC only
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
        if (com.nszconverter.tasks.TaskQueue.pending("EDEN")) return false   // our own queued removals; read again once they're done
        log("Eden was read again elsewhere — scanning again; tap the button once it's done.", Tr.s(R.string.edenwork_eden_was_read_again_elsewhere_scanning))
        scan()
        return true
    }
    private var work: Job? = null

    private val py get() = com.nszconverter.util.Py.get().getModule("eden_export")

    init {
        viewModelScope.launch { com.nszconverter.util.KeysChanged.n.collect { refreshAccess() } }
    }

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

    /** [en] goes into the job's log (English, for bug reports); [shown] onto the screen, in the app's language. */
    private fun log(en: String, shown: String = en) {
        com.nszconverter.tasks.TaskQueue.log(en)    // inside a queued job: into its log too
        _state.update { it.copy(log = (it.log + shown).takeLast(200)) }
    }

    /** Tapping an Eden app: its folder straight away if picked before, else null (open the picker in it). */
    fun useGranted(p: EdenProvider): Boolean = source.grantedTree(p.authority)?.let { onSourcePicked(it); true } ?: false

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

    /** Eden's game / external content folders from its config, added to Settings → Other folders to search. */
    fun addEdenFolders() {
        val w = _state.value.where ?: return
        w.newFolders.forEach { com.nszconverter.nup.FileFinder.addFolder(context, it) }
        log("Added to the folders Kumquat searches: ${w.newFolders.joinToString(", ") { it.removePrefix("/storage/") }}", Tr.s(R.string.edenwork_added_to_the_folders_kumquat_searches, w.newFolders.joinToString(", ") { it.removePrefix("/storage/") }))
        _state.update { it.copy(where = w.copy(newFolders = emptyList())) }
    }

    /** Eden's app folder picked for its keys only (the NAND stays where it was picked): keep access, read again. */
    fun onKeysFolderPicked(uri: Uri) {
        runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        if (source.providerLabelFor(uri) == null) log("That isn't Eden's app folder — open it from the Eden button so Kumquat can find its keys folder.", Tr.s(R.string.edenwork_that_isn_t_eden_s_app))
        if (_state.value.sourceUri != null) scan()
    }

    fun onTitleKeysPicked(uri: Uri) {
        viewModelScope.launch {
            val text = withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) } }
                    .getOrNull().orEmpty()
            }
            // kept for good (beside prod.keys), so every tool — and the importer — uses them from now on
            val n = withContext(Dispatchers.IO) { com.nszconverter.util.TitleKeys.add(context, text) }
            _state.update { it.copy(extraTitleKeys = true) }
            log("Title keys from ${fileManager.queryDisplayName(uri) ?: "file"}: $n new, ${com.nszconverter.util.TitleKeys.count(context)} kept in Kumquat (Settings → Title keys)", Tr.s(R.string.edenwork_title_keys_from_1_s_2, fileManager.queryDisplayName(uri) ?: "file", n, com.nszconverter.util.TitleKeys.count(context)))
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
        if (com.nszconverter.tasks.TaskQueue.pending("EDEN")) { log("Eden jobs are still in the queue — read Eden again once they're done.", Tr.s(R.string.edenwork_eden_jobs_are_still_in_the)); return }
        if (!fileManager.keysFile().exists()) {
            log("prod.keys isn't set up — add it in Settings first.", Tr.s(R.string.edenwork_prod_keys_isn_t_set_up))
            return
        }
        work?.cancel()
        work = viewModelScope.launch {
            _state.update { it.copy(busy = true, titles = emptyList(), selected = emptySet(), itemState = emptyMap(), status = Tr.s(R.string.edenwork_reading_eden_folder), progress = 0f) }
            try {
                val tree = withContext(Dispatchers.IO) {
                    source.load(uri) { msg -> _state.update { s -> s.copy(status = msg) } }
                }
                scannedGen = source.generation
                log("NAND: ${tree.nandWhere} (${tree.ncaCount} NCAs) · keys: ${tree.titleKeysWhere ?: "not found"} · ticket saves: ${tree.ticketSaves}${tree.ticketsWhere?.let { " ($it)" } ?: ""}", Tr.s(R.string.edenwork_nand_1_s_2_s_ncas, tree.nandWhere, tree.ncaCount, tree.titleKeysWhere ?: "not found", tree.ticketSaves, tree.ticketsWhere?.let { " ($it)" } ?: ""))
                val newFolders = tree.edenFolders.filter { f -> java.io.File(f).isDirectory && f !in com.nszconverter.nup.FileFinder.extraFolders(context) && f !in com.nszconverter.util.GlobalFolders.all(context) }
                _state.update { it.copy(keysMissing = tree.titleKeysWhere == null,
                    where = EdenWhere(tree.nandWhere, tree.ncaCount, tree.titleKeysWhere, tree.ticketsWhere, tree.ticketSaves, newFolders)) }
                if (tree.titleKeysWhere == null) log("⚠ Eden's title keys weren't found. Open your Eden app with its button (Kumquat then reads keys/ in its app folder), or add your title.keys in Settings → Title keys.", Tr.s(R.string.edenwork_eden_s_title_keys_weren_t))
                val req = JSONObject(tree.requestJson)
                val own = com.nszconverter.util.TitleKeys.text(context)
                if (own.isNotBlank() || extraTitleKeys.isNotBlank()) req.put("title_keys", req.optString("title_keys") + "\n" + own + "\n" + extraTitleKeys)

                _state.update { it.copy(status = Tr.s(R.string.edenwork_reading_nca_headers)) }
                val poll = launch { pollProgress() }
                val res = withContext(Dispatchers.IO) {
                    JSONObject(py.callAttr("scan", req.toString(), fileManager.keysFile().absolutePath).toString())
                }
                poll.cancel()
                if (!res.optBoolean("ok")) {
                    log("Scan failed: ${res.optString("error")}", Tr.s(R.string.edenwork_scan_failed_1_s, res.optString("error")))
                    _state.update { it.copy(status = Tr.s(R.string.edenwork_scan_failed)) }
                    return@launch
                }
                log("Title keys readable: ${res.optInt("title_keys")} (common tickets: ${res.optInt("common_tickets")}, personalized tickets Kumquat can't use: ${res.optInt("personalized_tickets")})", Tr.s(R.string.edenwork_title_keys_readable_1_s_common, res.optInt("title_keys"), res.optInt("common_tickets"), res.optInt("personalized_tickets")))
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
                        personalizedKeys = o.optJSONArray("personalized")?.length() ?: 0,
                        ncas = o.optJSONArray("ncas")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty(),
                        required = o.optLong("required"),
                    )
                }
                com.nszconverter.nup.DlcNeeds.remember(context, titles.filter { it.type == "DLC" }.map { Triple(it.titleId, it.version.toLong(), it.required) })
                val warn = res.optJSONArray("warnings")
                if (warn != null) for (i in 0 until warn.length()) log("⚠ ${warn.getString(i)}")
                val st0 = _state.value.copy(titles = titles)
                val defaultSel = st0.visibleTitles.filter { it.type != "Base" && it.missingNcas == 0 }.map { it.metaId }.toSet()
                _state.update {
                    it.copy(
                        titles = titles,
                        selected = defaultSel,
                        status = Tr.s(R.string.edenwork_1_s_installed_title_s_found, titles.size),
                    )
                }
            } catch (e: Exception) {
                log("Error: ${e.message}", Tr.s(R.string.edenwork_error_1_s, e.shownMessage()))
                _state.update { it.copy(status = Tr.s(R.string.edenwork_error)) }
            } finally {
                _state.update { it.copy(busy = false, progress = 0f) }
            }
        }
    }

    fun setCompress(v: Boolean) = _state.update { it.copy(compress = v) }
    fun setCombine(v: Boolean) = _state.update { it.copy(combine = v) }
    fun setRemoveFromEden(v: Boolean) = _state.update { it.copy(removeFromEden = v) }

    fun setAsNup(v: Boolean) = _state.update {
        val n = it.copy(asNup = v, allFiles = hasAllFiles())
        // keep only what the new mode shows
        n.copy(selected = n.selected.intersect(n.visibleTitles.map { t -> t.metaId }.toSet()))
    }

    private fun hasAllFiles() = android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.R || android.os.Environment.isExternalStorageManager()

    fun refreshAccess() = _state.update { it.copy(allFiles = hasAllFiles(), keysOk = fileManager.keysFile().exists(), defaultDir = com.nszconverter.util.GlobalFolders.switch1(context)) }

    /** The base game's NSP/NSZ/XCI/XCZ (Eden keeps only updates and DLC installed). */
    fun pickBaseFile(uri: Uri) {
        val f = fileManager.resolveDocumentToPath(uri, requireExists = false)
        if (f == null || !f.isFile) { log("That file can't be read as a path. Turn on All files access, and pick a file on the phone storage or SD card.", Tr.s(R.string.edenwork_that_file_can_t_be_read)); return }
        viewModelScope.launch {
            val titles = withContext(Dispatchers.IO) {
                val err = NupNative.loadKeys(fileManager.keysFile().absolutePath)
                if (err.isNotEmpty()) { log("Keys: $err", Tr.s(R.string.edenwork_keys_1_s, err)); return@withContext emptyList() }
                val r = NupNative.probe(f.absolutePath)
                if (r.trimStart().startsWith("{")) { log("${f.name}: ${JSONObject(r).optString("error")}"); emptyList() }
                else org.json.JSONArray(r).let { a -> (0 until a.length()).map { i -> a.getJSONObject(i) }.map { o ->
                    GameTitle(o.getString("title_id"), o.getString("app_id"), o.getInt("kind"), o.getLong("version"), o.optString("name"), o.optLong("size"), f.absolutePath, o.optString("display_version"), required = o.optLong("required"))
                } }
            }
            if (titles.none { it.kind == 0 }) { log("${f.name} has no base game in it.", Tr.s(R.string.edenwork_1_s_has_no_base_game, f.name)); return@launch }
            val newApp = titles.first { it.kind == 0 }.appId
            _state.update { it.copy(baseFile = f.absolutePath, baseTitles = titles, extraTitles = it.extraTitles.filter { e -> e.appId.equals(newApp, true) }, found = emptyList()) }
            findFiles()
            // tick this game's updates and DLC
            val app = titles.first { it.kind == 0 }.appId
            _state.update { s -> s.copy(selected = s.titles.filter { t -> t.appId.equals(app, true) && t.type != "Base" && t.missingNcas == 0 }.map { t -> t.metaId }.toSet()) }
        }
    }

    private suspend fun probeFile(f: File): List<GameTitle> = withContext(Dispatchers.IO) {
        val err = NupNative.loadKeys(fileManager.keysFile().absolutePath)
        if (err.isNotEmpty()) { log("Keys: $err", Tr.s(R.string.edenwork_keys_1_s, err)); return@withContext emptyList() }
        val r = NupNative.probe(f.absolutePath)
        if (r.trimStart().startsWith("{")) { log("${f.name}: ${JSONObject(r).optString("error")}"); emptyList() }
        else org.json.JSONArray(r).let { a -> (0 until a.length()).map { i -> a.getJSONObject(i) }.map { o ->
            GameTitle(o.getString("title_id"), o.getString("app_id"), o.getInt("kind"), o.getLong("version"), o.optString("name"), o.optLong("size"), f.absolutePath, o.optString("display_version"), required = o.optLong("required"))
        } }
    }

    /** Update / DLC files from outside Eden (a newer update, DLC Eden doesn't have) to go in the .nup too. */
    fun addExtraFiles(uris: List<Uri>) {
        val files = uris.mapNotNull { u ->
            val f = fileManager.resolveDocumentToPath(u, requireExists = false)
            if (f == null || !f.isFile) { log("Skipped ${f?.name ?: fileManager.queryDisplayName(u) ?: "a file"}: can't be read where it is — pick it from the phone storage / SD card in the picker (not Downloads or Recent)${if (!hasAllFiles()) ", and allow All files access" else ""}.", Tr.s(R.string.edenwork_skipped_1_s_can_t_be, f?.name ?: fileManager.queryDisplayName(u) ?: "a file", if (!hasAllFiles()) ", and allow All files access" else "")); null } else f
        }
        addExtraPaths(files)
    }

    fun addFound(file: String) = addExtraPaths(listOf(File(file)))

    fun addFinderFolder(uri: Uri) {
        val d = fileManager.resolveTreeToDir(uri) ?: run { log("That folder can't be searched — pick one on the phone storage or SD card.", Tr.s(R.string.edenwork_that_folder_can_t_be_searched)); return }
        com.nszconverter.nup.FileFinder.addFolder(context, d.absolutePath)
        findFiles()
    }

    fun finderFolders() = com.nszconverter.nup.FileFinder.summary(context)

    /** Look through Download / ROM folders for this game's files (suggestions only). */
    fun findFiles() {
        val app = _state.value.baseAppId ?: return
        if (!hasAllFiles()) return
        viewModelScope.launch {
            _state.update { it.copy(finding = true) }
            val f = withContext(Dispatchers.IO) { runCatching { com.nszconverter.nup.FileFinder.find(context, fileManager.keysFile().absolutePath, app) }.getOrDefault(emptyList()) }
            _state.update { it.copy(found = f, finding = false) }
            val n = _state.value.suggestions.map { it.file }.distinct().size
            if (n > 0) log("Found $n file(s) for this game in your folders — tap Add to put them in.", Tr.s(R.string.edenwork_found_1_s_file_s_for, n))
        }
    }

    private fun addExtraPaths(files: List<File>) {
        val app = _state.value.baseAppId ?: run { log("Pick the base game file first.", Tr.s(R.string.edenwork_pick_the_base_game_file_first)); return }
        viewModelScope.launch {
            val add = mutableListOf<GameTitle>()
            for (f in files) {
                val label = f.name
                val ts = probeFile(f)
                if (ts.isEmpty()) { log("$label: no game found in it", Tr.s(R.string.edenwork_1_s_no_game_found_in, label)); continue }
                val mine = ts.filter { it.appId.equals(app, true) && it.kind != 0 }
                if (mine.isEmpty()) {
                    log(if (ts.any { it.appId.equals(app, true) }) "$label: only the base game — nothing to add" else "$label: belongs to another game (${ts.first().name.ifEmpty { ts.first().appId }}) — skipped",
                        if (ts.any { it.appId.equals(app, true) }) com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_e_only_base, label) else com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_e_other_game, label, ts.first().name.ifEmpty { ts.first().appId }))
                    continue
                }
                mine.forEach { t -> log("+ $label: ${if (t.kind == 1) "update" else "DLC"} ${t.displayVersion.ifEmpty { "" }} (v${t.version})",
                    "+ $label: ${if (t.kind == 1) com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_update_lc) else "DLC"} ${t.displayVersion.ifEmpty { "" }} (v${t.version})") }
                add += mine
            }
            _state.update { s -> s.copy(extraTitles = (s.extraTitles + add).distinctBy { it.file + "|" + it.titleId + "|" + it.version }) }
            _state.value.let { s ->
                val keep = s.chosenPackages
                s.extraTitles.filter { e -> keep.none { it.from == e.file && it.titleId == e.titleId.lowercase() } }.forEach { e ->
                    log("Note: ${File(e.file).name} won't be used — a newer ${if (e.kind == 1) "update" else "copy of that DLC"} is already chosen.", Tr.s(R.string.edenwork_note_1_s_won_t_be, File(e.file).name, if (e.kind == 1) "update" else "copy of that DLC"))
                }
            }
        }
    }

    fun removeExtraFile(file: String) = _state.update { s -> s.copy(extraTitles = s.extraTitles.filter { it.file != file }) }

    /** Peanuts Native's game list says the .nup of the current choice won't play, or null. */
    fun peanutsWarning(st: EdenUiState = _state.value): String? {
        val base = st.baseTitles.firstOrNull { it.kind == 0 } ?: return null
        val upd = st.chosenPackages.firstOrNull { it.kind == 1 }
        return com.nszconverter.nup.GameLists.warning(context, base.appId, upd?.version, upd?.displayVersion ?: base.displayVersion)
    }

    /** The .nup's name for the current choice, or null when it can't be made yet. */
    fun nupName(st: EdenUiState = _state.value): String? {
        val base = st.baseTitles.firstOrNull { it.kind == 0 } ?: return null
        val chosen = st.visibleTitles.filter { it.metaId in st.selected }
        val title = base.name.ifEmpty { chosen.firstOrNull { it.name.isNotEmpty() }?.name ?: base.appId.uppercase() }
        val pk = st.chosenPackages
        val upd = pk.firstOrNull { it.kind == 1 }
        return NupNaming.fileName(title, upd?.displayVersion, upd?.version, pk.count { it.kind == 2 })
    }

    /** Export the selected update/DLC as plain NSPs next to the output, then build one .nup with the base file; the NSPs are removed after. */
    fun cancelUnlisted() = _state.update { it.copy(unlisted = emptyList()) }
    fun answerUnlisted(asNup: Set<String>) {
        val all = _state.value.unlistedAll
        _state.update { it.copy(unlisted = emptyList()) }
        if (all) queuePlans(asNup) else exportAsNup(asNup)
    }

    private fun listed(app: String) = com.nszconverter.nup.GameLists.listed(context, app)

    /** [asNup]: as in NupViewModel.startGame — null asks first when the game isn't on the .nup game lists. */
    fun exportAsNup(asNup: Set<String>? = null) {
        if (staleScan()) return
        val st = _state.value
        val outUri = st.outputUri
        val baseFile = st.baseFile ?: run { log("Pick the base game file first.", Tr.s(R.string.edenwork_pick_the_base_game_file_first)); return }
        val base = st.baseTitles.firstOrNull { it.kind == 0 } ?: return
        val pk = st.chosenPackages
        val picked0 = st.visibleTitles.filter { it.metaId in st.selected }
        val keyless = picked0.filter { it.missingTitleKeys > 0 }
        keyless.forEach { log("Leaving out Eden's ${it.type} ${it.displayVersion.ifEmpty { "v${it.version}" }} — ${noKeyReason(it)}", Tr.s(R.string.edenwork_leaving_out_eden_s_1_s, it.type, it.displayVersion.ifEmpty { "v${it.version}" }, noKeyReason(it))) }
        val picked = picked0 - keyless.toSet()
        val todo = picked.filter { t -> pk.any { it.metaId == t.metaId } }
        picked.filter { it !in todo }.forEach { log("Skipping Eden's ${it.type} ${it.displayVersion.ifEmpty { "v${it.version}" }} — a newer one from a file is used.", Tr.s(R.string.edenwork_skipping_eden_s_1_s_2, it.type, it.displayVersion.ifEmpty { "v${it.version}" })) }
        val extraFiles = pk.mapNotNull { p -> p.from.takeIf { p.metaId == null && it != baseFile } }.distinct()
        val other = todo.filter { !it.appId.equals(base.appId, true) }
        if (other.isNotEmpty()) { log("Selected items of another game (${other.first().name.ifEmpty { other.first().appId }}) — untick them; a .nup holds one game.", Tr.s(R.string.edenwork_selected_items_of_another_game_1, other.first().name.ifEmpty { other.first().appId })); return }
        val outDir = (outUri?.let { fileManager.resolveTreeToDir(Uri.parse(it)) } ?: st.defaultDir?.let { File(it) }?.takeIf { outUri == null })
            ?: run { log("For a .nup, choose an output folder on the phone storage or SD card.", Tr.s(R.string.edenwork_for_a_nup_choose_an_output)); return }
        val name = nupName(st) ?: return
        val app = base.appId.lowercase()
        val updPk = pk.firstOrNull { it.kind == 1 }
        val mism = com.nszconverter.nup.GameLists.mismatch(context, app, updPk?.version, updPk?.displayVersion ?: base.displayVersion)
        val ask = !listed(app) || mism != null
        if (asNup == null && ask) {
            _state.update { it.copy(unlisted = listOf(com.nszconverter.ui.components.Unlisted(app, base.name.ifEmpty { app.uppercase() }, com.nszconverter.nup.GameLists.experimental(context, app),
                supported = listed(app), profiles = com.nszconverter.nup.GameLists.profiles(context, app), mismatch = mism)), unlistedAll = false) }
            return
        }
        val nsz = ask && app !in asNup.orEmpty()
        val out = File(outDir, if (nsz) ".$name.tmp" else name)
        if (!nsz && out.exists()) { log("$name exists already in that folder.", Tr.s(R.string.edenwork_1_s_exists_already_in_that, name)); return }
        com.nszconverter.tasks.SpaceGuard.check(mapOf(outDir.absolutePath to edenNeed(todo, listOf(baseFile) + extraFiles, nsz)), listOf(name)) {
            queueNup(name, out, outDir, baseFile, base.appId, todo, extraFiles, nsz)
            // ready for the next game: pick its base file and queue it too
            _state.update { it.copy(baseFile = null, baseTitles = emptyList(), extraTitles = emptyList(), found = emptyList()) }
            log("Added to the queue: ${if (nsz) name.removeSuffix(".nup") + ".nsz" else name}", Tr.s(R.string.edenwork_added_to_the_queue_1_s, if (nsz) name.removeSuffix(".nup") + ".nsz" else name))
        }
    }

    /** One game's .nup as a queued job: its updates / DLC taken out of Eden, then packed with the base file. */
    private fun queueNup(name: String, out: File, outDir: File, baseFile: String, appId: String, todo: List<EdenTitle>, extraFiles: List<String>, nsz: Boolean = false) {
        // nsz: a game off the .nup lists — the .nup is a hidden step, turned into one Eden .nsz and removed
        com.nszconverter.tasks.TaskQueue.add(if (nsz) name.removeSuffix(".nup") + " → .nsz" else name, "EDEN") { kotlinx.coroutines.coroutineScope {
            com.nszconverter.tasks.TaskQueue.tag(appId, if (nsz) null else out.absolutePath)
            _state.update { s -> s.copy(busy = true, itemState = s.itemState + todo.associate { it.metaId to ItemState.QUEUED }) }
            val tmp = fileManager.scratchFor(outDir, "eden_tmp")   // not among your games, where ROM frontends would list the temp files
            com.nszconverter.util.TempDirs.note(context, tmp.absolutePath)
            val nsps = mutableListOf<File>()
            try {
                for ((n, t) in todo.withIndex()) {
                    _state.update { s -> s.copy(itemState = s.itemState + (t.metaId to ItemState.RUNNING), status = Tr.s(R.string.edenwork_step_1_2_taking_1_s, n + 1, todo.size, t.type, t.displayVersion.ifEmpty { "v${t.version}" }), progress = 0f, phase = "exporting") }
                    val poll = launch { pollProgress() }
                    val f = File(tmp, fileManager.sanitizeFileName(py.callAttr("suggested_name", t.metaId).toString()))
                    val res = withContext(Dispatchers.IO) {
                        ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE)
                            .use { JSONObject(py.callAttr("export_title", t.metaId, it.fd).toString()) }
                    }
                    poll.cancel()
                    if (!res.optBoolean("ok")) { _state.update { s -> s.copy(itemState = s.itemState + (t.metaId to ItemState.FAILED)) }; error("${t.type} ${t.titleId}: ${res.optString("error")}") }
                    res.warningList().forEach { log("⚠ $it") }
                    if (res.warningList().any { it.startsWith("no title key") })
                        error("${t.type} ${t.displayVersion.ifEmpty { "v${t.version}" }}: ${noKeyReason(t)}")
                    nsps += f
                }
                _state.update { it.copy(status = Tr.s(R.string.edenwork_step_2_2_building_1_s, name), progress = 0f, phase = "packing") }
                val poll = launch {
                    while (isActive) {
                        val p = NupNative.progress().split('\t')
                        if (p.size == 3) {
                            val d = p[1].toLongOrNull() ?: 0; val t = p[2].toLongOrNull() ?: 0
                            _state.update { it.copy(progress = if (t > 0) d.toFloat() / t else 0f) }; com.nszconverter.tasks.Progress.native()?.let { (f, l) -> com.nszconverter.tasks.TaskQueue.progress(f, l) }
                        }
                        delay(400)
                    }
                }
                val err = withContext(Dispatchers.IO) {
                    val k = NupNative.loadKeys(fileManager.keysFile().absolutePath)
                    if (k.isNotEmpty()) return@withContext k
                    val unpack = File(context.externalCacheDir ?: context.cacheDir, "nup-unpack").apply { mkdirs() }
                    val threads = com.nszconverter.util.Opts.threadsOr(2, 6)
                    NupNative.writeNup(out.absolutePath, (listOf(baseFile) + extraFiles + nsps.map { it.absolutePath }).toTypedArray(), appId, false, com.nszconverter.util.Opts.nupLevel, 64L shl 20, threads, unpack.absolutePath)
                        .also { unpack.deleteRecursively() }
                }
                poll.cancel()
                if (err.isNotEmpty()) error(err)
                // the update's index (seconds; files without an update are skipped): later updates need no base file for this .nup
                if (!nsz) withContext(Dispatchers.IO) {
                    (extraFiles + nsps.map { it.absolutePath }).forEach { com.nszconverter.nup.Kmaps.make(context, it) }
                    com.nszconverter.nup.BaseGaps.make(context, baseFile)   // the base's bytes outside its files, kept inside the app
                }
                val inSize = (listOf(baseFile) + extraFiles).sumOf { File(it).length() } + nsps.sumOf { it.length() }
                var outSize = out.length()
                if (nsz) {
                    log("Building a .nsz for Eden instead of the .nup (not supported — no game profile for native play — or experimental and set to .nsz)", Tr.s(R.string.edenwork_building_a_nsz_for_eden_instead))
                    _state.update { it.copy(status = Tr.s(R.string.edenwork_building_the_nsz), progress = 0f, phase = "converting") }
                    try { outSize = withContext(Dispatchers.IO) { com.nszconverter.tasks.RepackOps.nupToNsz(out, com.nszconverter.util.GlobalFolders.nszOut(context, outDir.absolutePath), fileManager.keysFile().absolutePath) } }
                    finally { out.delete() }
                }
                _state.update { s -> s.copy(itemState = s.itemState + todo.associate { it.metaId to ItemState.DONE }) }
                if (!nsz) log("✓ $name · ${out.length().humanSize()}")
                com.nszconverter.tasks.TaskQueue.sizes(inSize, outSize)
                // everything Eden has of this game is now in the file: offer to free that space
                val inEden = _state.value.titles.filter { it.appId.equals(appId, true) }
                if (inEden.isNotEmpty()) EdenFreeOffer.offer(if (nsz) name.removeSuffix(".nup") + ".nsz" else name, inEden, baseFile) { l, title -> removeFromEden(l, title) }
                _state.update { it.copy(status = Tr.s(R.string.edenwork_done_1_s, name)) }
            } catch (e: Exception) {
                log("✗ ${e.message}")
                _state.update { it.copy(status = Tr.s(R.string.edenwork_failed)) }
                throw e
            } finally {
                withContext(Dispatchers.IO) { nsps.forEach { it.delete() }; if (nsz) out.delete(); if (tmp.list().isNullOrEmpty()) tmp.delete() }
                _state.update { it.copy(busy = false, progress = 0f, phase = "") }
            }
        } }
        log("Added to the queue: $name", Tr.s(R.string.edenwork_added_to_the_queue_1_s, name))
    }

    /**
     * Every game with updates / DLC in Eden whose base file is in your folders (Switch 1 games folder,
     * Clean up's folders, Download): one .nup job each. Games without a base file found are listed.
     */
    /** A game "Queue all games" found a base file for: what its job will be. */
    /** An update a game could be built with: from Eden, from a file in your folders, or inside the base file. */
    private data class UpdOpt(val version: Long, val display: String, val from: String, val eden: EdenTitle? = null, val file: String? = null)

    /** A game "Queue all games" found a base file for: its DLC, and the updates to choose from (newest first). */
    private data class AllPlan(
        val app: String, val gameName: String, val base: GameTitle,
        val edenDlc: List<EdenTitle>, val fileDlc: List<String>, val dlcCount: Int,
        /** The update offered (newest matching the native profile, else the newest), and one picked from disk instead. */
        val offered: UpdOpt?, val picked: UpdOpt? = null,
        /** Eden's updates / DLC of this game that can't go in, with why. */
        val leftOut: List<String> = emptyList(),
    )
    private var allPlans: List<AllPlan> = emptyList()
    private var allOutDir: File? = null

    /**
     * Every game with updates / DLC in Eden whose base file is in your folders: one job each. The base files are found
     * first, with the update / DLC files next to them; each game is offered its newest update that matches its native
     * game profile (else the newest), the others to pick instead, .nup or .nsz, or skip — before anything is queued.
     */
    fun queueAllGames() {
        if (staleScan()) return
        val st = _state.value
        val outUri = st.outputUri
        val outDir = (outUri?.let { fileManager.resolveTreeToDir(Uri.parse(it)) } ?: st.defaultDir?.let { File(it) }?.takeIf { outUri == null })
            ?: run { log("Choose an output folder on the phone storage or SD card first.", Tr.s(R.string.edenwork_choose_an_output_folder_on_the)); return }
        val keyless = st.titles.filter { it.type != "Base" && it.missingNcas == 0 && it.missingTitleKeys > 0 }
        keyless.forEach { log("${it.name.ifEmpty { it.appId.uppercase() }}: ${it.type} ${it.displayVersion.ifEmpty { "v${it.version}" }} left out — ${noKeyReason(it)}", Tr.s(R.string.edenwork_1_s_2_s_3_s, it.name.ifEmpty { it.appId.uppercase() }, it.type, it.displayVersion.ifEmpty { "v${it.version}" }, noKeyReason(it))) }
        val broken = st.titles.filter { it.type != "Base" && it.missingNcas > 0 }
        // per game: what can't go in and why, shown in the popup next to the game (or in its list of games left out)
        val leftOut = (keyless.map { it to shortNoKey(it) } + broken.map { it to com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_e_missing_ncas, it.missingNcas) })
            .groupBy({ it.first.appId.lowercase() }, { (t, why) -> "${t.type} ${t.displayVersion.ifEmpty { "v${t.version}" }}: $why" })
        val byGame = st.titles.filter { it.type != "Base" && it.missingNcas == 0 && it.missingTitleKeys == 0 }.groupBy { it.appId.lowercase() }
        val nameOf = st.titles.groupBy { it.appId.lowercase() }.mapValues { (k, l) -> l.firstOrNull { it.name.isNotEmpty() }?.name ?: k.uppercase() }
        val unbuildable = leftOut.filterKeys { it !in byGame }.map { (app, why) -> "${nameOf[app]}: ${why.joinToString("; ")}" }
        if (byGame.isEmpty()) {
            log(if (keyless.isNotEmpty()) "Nothing to build: Eden's updates / DLC have no title key Kumquat can read (see above)." else "Eden has no updates or DLC installed.",
                if (keyless.isNotEmpty()) com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_e_nothing_nokey) else com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_e_nothing_installed))
            if (unbuildable.isNotEmpty()) _state.update { it.copy(notice = Tr.s(R.string.edenwork_nothing_can_be_built_n) + unbuildable.joinToString("\n") { "• $it" } + "\n\n" + com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_e_missing_keys_hint)) }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(finding = true) }
            val plans = mutableListOf<AllPlan>()
            val skipped = mutableListOf<String>()
            val orphans = mutableListOf<Pair<String, List<EdenTitle>>>()
            for ((app, todo) in byGame) {
                val gameName = todo.firstOrNull { it.name.isNotEmpty() }?.name ?: app.uppercase()
                val found = withContext(Dispatchers.IO) { runCatching { com.nszconverter.nup.FileFinder.find(context, fileManager.keysFile().absolutePath, app) }.getOrDefault(emptyList()) }
                // the original game (version 0); a base with a version is a Kumquat .nsz with an update built in — Eden's updates don't patch onto that
                val base = found.filter { it.kind == 0 && it.version == 0L }.minByOrNull { File(it.file).length() }
                if (base == null) {
                    skipped += "$gameName: " + (if (found.any { it.kind == 0 }) com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_e_only_built) else com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_e_no_base))
                    // the game itself is gone: no file of it in the folders and no base installed in Eden
                    if (found.none { it.kind == 0 } && st.titles.none { it.type == "Base" && it.appId.equals(app, true) })
                        orphans += gameName to st.titles.filter { it.type != "Base" && it.appId.equals(app, true) }
                    log(if (found.any { it.kind == 0 }) "$gameName: only a file with an update already built in (a Kumquat .nsz) found — skipped; the original NSP / NSZ / XCI is needed."
                        else "$gameName: Eden has its update / DLC, but no base game file is in your folders — skipped.",
                        if (found.any { it.kind == 0 }) com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_e_only_built_log, gameName)
                        else com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_e_no_base_log, gameName))
                    continue
                }
                val inBase = found.filter { it.file == base.file && it.kind == 1 }.maxByOrNull { it.version }
                // files of only updates / only DLC of this game, besides the base file
                val byFile = found.filter { it.file != base.file && it.kind != 0 }.groupBy { it.file }
                val fileUpd = byFile.filter { (_, t) -> t.all { it.kind == 1 } }.map { (f, t) -> t.maxBy { it.version }.let { UpdOpt(it.version, it.displayVersion, com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_e_from_file, File(f).name), file = f) } }
                val edenUpd = todo.filter { it.type == "Update" }.map { UpdOpt(it.version.toLong(), it.displayVersion, "Eden", eden = it) }
                // an update inside the base file can't be left out: only ones at least as new can be chosen
                val floor = inBase?.version ?: 0L
                val opts = (edenUpd + fileUpd + listOfNotNull(inBase?.let { UpdOpt(it.version, it.displayVersion, "inside the base file") }))
                    .filter { it.version >= floor }.sortedByDescending { it.version }.distinctBy { it.version to it.from }
                val fit = opts.indexOfFirst { listed(app) && com.nszconverter.nup.GameLists.mismatch(context, app, it.version, it.display.ifEmpty { null }) == null }
                // DLC: Eden's, and DLC-only files; per DLC the newest
                val dlcFiles = byFile.filter { (_, t) -> t.all { it.kind == 2 } }
                val edenDlc = todo.filter { it.type == "DLC" }
                val keepFile = dlcFiles.filter { (_, t) -> t.all { d -> edenDlc.none { it.titleId.equals(d.titleId, true) && it.version.toLong() >= d.version } } }.keys.toList()
                val fileIds = dlcFiles.filterKeys { it in keepFile }.values.flatten().map { it.titleId.lowercase() }.toSet()
                val keepEden = edenDlc.filter { it.titleId.lowercase() !in fileIds }
                val inBaseDlc = found.filter { it.file == base.file && it.kind == 2 }.map { it.titleId.lowercase() }
                val dlcCount = (keepEden.map { it.titleId.lowercase() } + fileIds + inBaseDlc).distinct().size
                plans += AllPlan(app, base.name.ifEmpty { gameName }, base, keepEden, keepFile, dlcCount, opts.getOrNull(if (fit >= 0) fit else 0), leftOut = leftOut[app].orEmpty())
            }
            _state.update { it.copy(finding = false) }
            allPlans = plans; allOutDir = outDir
            _state.update { it.copy(orphans = orphans) }   // asked after the queue question (or right away when nothing is to be built)
            val notBuilt = skipped + unbuildable
            if (plans.isEmpty()) {
                log("No game added: none of Eden's games has its base file in your folders.", Tr.s(R.string.edenwork_no_game_added_none_of_eden))
                _state.update { it.copy(notice = Tr.s(R.string.edenwork_nothing_can_be_built_n) + notBuilt.joinToString("\n") { "• $it" }) }
                return@launch
            }
            // every game found is listed for a yes before anything is queued: update, .nup / .nsz, or skip
            val ask = plans.map { askFor(it) }
            _state.update { it.copy(unlisted = ask, unlistedAll = true,
                allSkipped = if (notBuilt.isEmpty()) null else com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_e_cant_build) + "\n" + notBuilt.joinToString("\n") { "• $it" } +
                    (if (keyless.isNotEmpty()) "\n\n" + com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_e_missing_keys) else "")) }
        }
    }

    fun dismissNotice() = _state.update { it.copy(notice = null) }

    fun keepOrphans() = _state.update { it.copy(orphans = emptyList()) }

    /** Remove the chosen leftover games' updates / DLC from Eden — as a queue job, after the builds before it. */
    fun removeOrphans(games: Set<String>) {
        val chosen = _state.value.orphans.filter { it.first in games }.flatMap { it.second }
        _state.update { it.copy(orphans = emptyList()) }
        removeFromEden(chosen, "Remove leftovers of ${games.size} game(s) from Eden")
    }


    private fun removeFromEden(chosen: List<EdenTitle>, title: String) {
        if (chosen.isEmpty()) return
        com.nszconverter.tasks.TaskQueue.add(title, "EDEN") {
            val keep = _state.value.titles.filter { t -> chosen.none { it.metaId == t.metaId } }.flatMap { it.ncas }.map { it.lowercase() }.toSet()
            val ids = chosen.flatMap { it.ncas }.map { it.lowercase() }.filter { it !in keep }.distinct()
            val n = withContext(Dispatchers.IO) { source.deleteNcasKeepOpen(ids) }
            // one line per item, for History → Clean up
            chosen.forEach { t -> log("From Eden: ${t.name.ifEmpty { t.appId }} ${t.type} ${t.displayVersion.ifEmpty { "v${t.version}" }} · ${t.size.humanSize()}", Tr.s(R.string.edenwork_from_eden_1_s_2_s, t.name.ifEmpty { t.appId }, t.type, t.displayVersion.ifEmpty { "v${t.version}" }, t.size.humanSize())) }
            if (n == ids.size) log("✓ Removed from Eden — Freed about ${chosen.sumOf { it.size }.humanSize()}", Tr.s(R.string.edenwork_removed_from_eden_freed_about_1, chosen.sumOf { it.size }.humanSize()))
            else fail("Removed $n of ${ids.size} files from Eden — is Eden closed?", Tr.s(R.string.edenwork_removed_1_s_of_2_s, n, ids.size))
            _state.update { s -> s.copy(titles = s.titles.filter { t -> chosen.none { it.metaId == t.metaId } }) }
        }
    }

    /** [noKeyReason] in a few words, for the popup. */
    private fun shortNoKey(t: EdenTitle) =
        if (t.personalizedKeys > 0) com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_e_personal_short)
        else com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_e_no_key_short)

    /** Why a title can't be decrypted, and what to do. */
    private fun noKeyReason(t: EdenTitle) =
        if (t.personalizedKeys > 0) "its ticket in Eden is personalized (tied to the console it was bought on), so Kumquat can't read its title key. Add your console's title.keys in Settings → Title keys, then Read Eden again."
        else "Kumquat can't find its title key (if Eden's NAND is on an SD card, Eden's keys folder isn't next to it). Add your title.keys in Settings → Title keys, then Read Eden again."

    private fun updLabel(app: String, u: UpdOpt): String {
        val ok = listed(app) && com.nszconverter.nup.GameLists.mismatch(context, app, u.version, u.display.ifEmpty { null }) == null
        return "${u.display.ifEmpty { "v${u.version}" }} · ${u.from}" + if (ok) " · " + com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_e_matches) else ""
    }

    /** A game of "Queue all games" as the popup shows it: index 0 the offered update, 1 the one picked from disk. */
    private fun askFor(p: AllPlan): com.nszconverter.ui.components.Unlisted {
        // index 0: the offered update (or none), 1: the one picked from disk
        val us: List<UpdOpt?> = if (p.offered == null && p.picked == null) emptyList() else listOf(p.offered) + listOfNotNull(p.picked)
        fun note(u: UpdOpt?) = com.nszconverter.nup.GameLists.mismatch(context, p.app, u?.version, u?.display?.ifEmpty { null } ?: p.base.displayVersion)
        return com.nszconverter.ui.components.Unlisted(p.app, p.gameName,
            experimental = com.nszconverter.nup.GameLists.experimental(context, p.app), supported = listed(p.app),
            profiles = com.nszconverter.nup.GameLists.profiles(context, p.app),
            updates = us.map { u -> u?.let { updLabel(p.app, it) } ?: "no update" }, updateNotes = us.map { note(it) },
            defaultUpdate = 0, mismatch = note(p.offered), canSkip = true, canPickUpdate = true, leftOut = p.leftOut)
    }

    /** "Pick from disk" in the popup: an update file of this game, used for it instead of the offered one. */
    fun pickUpdateFor(app: String, uri: Uri) {
        val path = fileManager.resolveDocumentToPath(uri, requireExists = true)?.absolutePath
            ?: run { log("That file can't be read as a path. Pick one on the phone storage or SD card, with All files access on.", Tr.s(R.string.edenwork_that_file_can_t_be_read_2)); return }
        val plan = allPlans.firstOrNull { it.app == app } ?: return
        viewModelScope.launch {
            val t = probeFile(File(path))
            val u = t.filter { it.kind == 1 && it.appId.equals(app, true) }.maxByOrNull { it.version }
            when {
                u == null -> log("${File(path).name}: no update of ${plan.gameName} in it.", Tr.s(R.string.edenwork_1_s_no_update_of_2, File(path).name, plan.gameName))
                t.any { it.kind == 0 || !it.appId.equals(app, true) } -> log("${File(path).name}: holds more than an update of ${plan.gameName} — pick an update file.", Tr.s(R.string.edenwork_1_s_holds_more_than_an, File(path).name, plan.gameName))
                else -> {
                    val p2 = plan.copy(picked = UpdOpt(u.version, u.displayVersion, com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_e_from_disk, File(path).name), file = path))
                    allPlans = allPlans.map { if (it.app == app) p2 else it }
                    _state.update { s -> s.copy(unlisted = s.unlisted.map { if (it.key == app) askFor(p2) else it }) }
                }
            }
        }
    }

    /** Queue the games from [queueAllGames]'s answer: [asNup] built as .nup (else .nsz), [upd] the update chosen per game, [skip] left out. */
    fun queuePlans(asNup: Set<String>, upd: Map<String, Int> = emptyMap(), skip: Set<String> = emptySet()) {
        _state.update { it.copy(unlisted = emptyList()) }
        val outDir = allOutDir ?: return
        val jobs = mutableListOf<Pair<String, () -> Unit>>()
        var need = 0L
        for (p in allPlans) {
            if (p.app in skip) { log("${p.gameName}: skipped.", Tr.s(R.string.edenwork_1_s_skipped, p.gameName)); continue }
            val u = if ((upd[p.app] ?: 0) == 1 && p.picked != null) p.picked else p.offered
            val name = NupNaming.fileName(p.gameName, u?.display?.ifEmpty { null }, u?.version, p.dlcCount)
            val nsz = p.app !in asNup
            val out = File(outDir, if (nsz) ".$name.tmp" else name)
            if (!nsz && out.exists()) { log("$name exists already — skipped.", Tr.s(R.string.edenwork_1_s_exists_already_skipped, name)); continue }
            // the chosen update only: Eden's other updates stay out, a file's goes in as an extra file.
            // DLC made for a newer game version than that update would stop the game starting: they stay out (Eden keeps them)
            val uv = u?.version ?: 0L
            val edenDlc = p.edenDlc.filter { d -> (d.required > uv).also { if (it) log("${p.gameName}: DLC ${d.titleId} stays out — it needs update v${d.required} or newer, this build has ${if (uv > 0) "v$uv" else "none"}.", Tr.s(R.string.edenwork_1_s_dlc_2_s_stays, p.gameName, d.titleId, d.required, if (uv > 0) "v$uv" else "none")) }.not() }
            val fileDlc = p.fileDlc.filter { f ->
                val ts = runCatching { com.nszconverter.nup.FileFinder.titlesOf(f) }.getOrDefault(emptyList())
                val tooNew = ts.isNotEmpty() && ts.all { it.kind == 2 && it.required > uv }
                if (tooNew) log("${p.gameName}: ${File(f).name} stays out — its DLC needs a newer update than ${if (uv > 0) "v$uv" else "none"}.", Tr.s(R.string.edenwork_1_s_2_s_stays_out, p.gameName, File(f).name, if (uv > 0) "v$uv" else "none"))
                !tooNew
            }
            val todo = edenDlc + listOfNotNull(u?.eden)
            val extra = fileDlc + listOfNotNull(u?.file)
            jobs += name to { queueNup(name, out, outDir, p.base.file, p.base.appId, todo, extra, nsz) }
            need += edenNeed(todo, listOf(p.base.file) + extra, nsz)
        }
        allPlans = emptyList()
        if (jobs.isEmpty()) { log("No game added.", Tr.s(R.string.edenwork_no_game_added)); return }
        com.nszconverter.tasks.SpaceGuard.check(mapOf(outDir.absolutePath to need), jobs.map { it.first }) {
            jobs.forEach { it.second() }
            log("${jobs.size} game(s) added to the queue.", Tr.s(R.string.edenwork_1_s_game_s_added_to, jobs.size))
        }
    }

    /**
     * Space one Eden game's job could need in its output folder at most: its Eden content taken out as files
     * first, then the .nup (up to everything that goes in), and for a .nsz a second copy until the .nup goes.
     */
    private fun edenNeed(todo: List<EdenTitle>, files: List<String>, nsz: Boolean): Long {
        val eden = todo.sumOf { it.size }
        val all = eden + files.distinct().sumOf { File(it).length() }
        return eden + all * (if (nsz) 2 else 1)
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
            _state.update { it.copy(progress = p) }; com.nszconverter.tasks.TaskQueue.progress(p, com.nszconverter.util.Tr.s(R.string.msg_taking_it_out_of_eden))
            delay(300)
        }
    }

    fun exportSelected() {
        if (staleScan()) return
        val st = _state.value
        val out = st.outputUri ?: return
        val todo = st.visibleTitles.filter { it.metaId in st.selected }
        if (todo.isEmpty()) return
        // one file per game (its update and DLC together), or one per title — each its own job in the queue
        val groups: List<List<EdenTitle>> = if (st.combine) todo.groupBy { it.appId.lowercase() }.values.map { g -> g.sortedBy { it.type != "Update" } }
            else todo.map { listOf(it) }
        _state.update { s -> s.copy(itemState = s.itemState + todo.associate { it.metaId to ItemState.QUEUED }) }
        for (g in groups) {
            val nspName = fileManager.sanitizeFileName(groupName(g))
            val title = (if (st.compress) nspName.removeSuffix(".nsp") + ".nsz" else nspName) + if (st.removeFromEden) " (and remove from Eden)" else ""
            com.nszconverter.tasks.TaskQueue.add(title, "EDEN") {
                _state.update { s -> s.copy(itemState = s.itemState + g.associate { it.metaId to ItemState.RUNNING }) }
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        if (st.compress) exportCompressed(g, nspName, Uri.parse(out)) else exportPlain(g, nspName, DocumentFile.fromTreeUri(context, Uri.parse(out)))
                    }
                }
                result.onSuccess { (name, warnings) ->
                    log("✓ $name")
                    warnings.forEach { log("⚠ $it") }
                    _state.update { s -> s.copy(itemState = s.itemState + g.associate { it.metaId to ItemState.DONE }) }
                    if (st.removeFromEden && warnings.isEmpty()) {
                        // its NCAs, minus any another title still installed in Eden uses
                        val keep = _state.value.titles.filter { t -> g.none { it.metaId == t.metaId } }.flatMap { it.ncas }.map { it.lowercase() }.toSet()
                        val ids = g.flatMap { it.ncas }.map { it.lowercase() }.filter { it !in keep }.distinct()
                        val n2 = withContext(Dispatchers.IO) { source.deleteNcasKeepOpen(ids) }
                        if (n2 == ids.size) log("  removed from Eden — freed about ${g.sumOf { it.size }.humanSize()}. In Eden, add the output folder as an External Content folder so it finds it.", Tr.s(R.string.edenwork_removed_from_eden_freed_about_1_2, g.sumOf { it.size }.humanSize()))
                        else log("  ⚠ removed $n2 of ${ids.size} of its files from Eden — is Eden closed?", Tr.s(R.string.edenwork_removed_1_s_of_2_s_2, n2, ids.size))
                        _state.update { s -> s.copy(titles = s.titles.filter { t -> g.none { it.metaId == t.metaId } }, selected = s.selected - g.map { it.metaId }.toSet()) }
                    } else if (st.removeFromEden) log("  kept in Eden: the file has warnings, check it first", Tr.s(R.string.edenwork_kept_in_eden_the_file_has))
                }.onFailure { e ->
                    _state.update { s -> s.copy(itemState = s.itemState + g.associate { it.metaId to ItemState.FAILED }) }
                    throw e
                }
            }
            log("Added to the queue: $title", Tr.s(R.string.edenwork_added_to_the_queue_1_s, title))
        }
    }

    /** One title: Eden's own naming. A game's titles together: "Title [app id] (Update x) + n DLCs [Update + DLC].nsp". */
    private fun groupName(g: List<EdenTitle>): String {
        if (g.size == 1) return py.callAttr("suggested_name", g[0].metaId).toString()
        val upd = g.firstOrNull { it.type == "Update" }
        val dlcs = g.count { it.type == "DLC" }
        val title = g.firstOrNull { it.name.isNotEmpty() }?.name ?: g[0].appId.uppercase()
        val what = listOfNotNull(upd?.let { "Update ${it.displayVersion.ifEmpty { "v${it.version}" }}" }, if (dlcs > 0) "$dlcs DLC${if (dlcs > 1) "s" else ""}" else null).joinToString(" + ")
        return "$title [${g[0].appId.uppercase()}] ($what).nsp"
    }

    /** Write the NSP straight into the output folder. */
    private fun exportPlain(g: List<EdenTitle>, name: String, tree: DocumentFile?): Pair<String, List<String>> {
        tree?.findFile(name)?.delete()
        val doc = tree?.createFile("application/octet-stream", name) ?: fail("Can't create file in output folder", Tr.s(R.string.edenwork_can_t_create_file_in_output))
        val pfd = context.contentResolver.openFileDescriptor(doc.uri, "w") ?: fail("Can't open output file", Tr.s(R.string.edenwork_can_t_open_output_file))
        val res = pfd.use { JSONObject(py.callAttr("export_titles", org.json.JSONArray(g.map { it.metaId }).toString(), it.fd).toString()) }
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
    private suspend fun exportCompressed(g: List<EdenTitle>, nspName: String, treeUri: Uri): Pair<String, List<String>> {
        val root = fileManager.resolveTreeToDir(treeUri) ?: fileManager.workingOutputDir()
        val tmp = fileManager.scratchFor(root, "eden_tmp")
        com.nszconverter.util.TempDirs.note(context, tmp.absolutePath)
        val nsp = File(tmp, nspName)
        try {
            val res = ParcelFileDescriptor.open(
                nsp,
                ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE,
            ).use { JSONObject(py.callAttr("export_titles", org.json.JSONArray(g.map { it.metaId }).toString(), it.fd).toString()) }
            if (!res.optBoolean("ok")) error(res.optString("error"))
            val warnings = res.warningList()

            val p = prefs.preferences.first()
            val threads = com.nszconverter.util.Opts.threadsOr(1, 8)
            val c = python.compress(nsp.absolutePath, tmp.absolutePath, p.compressionLevel, threads, p.verifyIntegrity)
            nsp.delete()
            if (!c.success) fail("NSZ compression failed: ${c.error}", Tr.s(R.string.edenwork_nsz_compression_failed_1_s, c.error))
            val nsz = File(c.outputPath)
            val nszName = nspName.removeSuffix(".nsp") + ".nsz"
            DocumentFile.fromTreeUri(context, treeUri)?.findFile(nszName)?.delete()
            fileManager.moveOrCopyToTree(nsz, treeUri, nszName) ?: fail("Couldn't move ${nsz.name} to the output folder", Tr.s(R.string.edenwork_couldn_t_move_1_s_to, nsz.name))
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
        // queued Eden jobs still read through these files
        if (!com.nszconverter.tasks.TaskQueue.busy) source.closeAll()
        super.onCleared()
    }
}
