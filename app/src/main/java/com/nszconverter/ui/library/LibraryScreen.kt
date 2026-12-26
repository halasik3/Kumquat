package com.nszconverter.ui.library

import com.nszconverter.util.fail
import com.nszconverter.util.Tr
import com.nszconverter.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.lazy.grid.items as gridItems
import com.nszconverter.ui.components.readableWidth
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.automirrored.outlined.Sort
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import com.nszconverter.ui.theme.handheldClickable
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.clickable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.chaquo.python.Python
import com.nszconverter.nup.FileFinder
import com.nszconverter.nup.GameIcon
import com.nszconverter.nup.GameLists
import com.nszconverter.nup.UpdateFinder
import com.nszconverter.util.humanBytes
import com.nszconverter.util.ago
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

/** One packed game in the Library: a .nup, or an .nsz / .xcz. */
data class LibGame(
    val path: String,
    val format: String,
    val name: String,
    val appId: String,
    /** The update it holds ("" none) and its number. */
    val update: String,
    val updateVersion: Long,
    val dlc: Int,
    val size: Long,
    /** done / some / none / na (an .nsz: always compressed) / unknown */
    val compression: String,
    /** supported / mismatch / experimental / unsupported */
    val native: String,
    val nativeNote: String?,
    val storage: String,
    val folder: String,
    /** An index of its update exists: later updates go in without the base file. */
    val indexed: Boolean = false,
    /** When the file last changed (sort: Recently changed). */
    val modified: Long = 0,
    /** The same game's other files (another format or copy), shown on this one's tile and page. */
    val files: List<LibGame> = emptyList(),
    /** The fork it plays (or is experimental) in, when that's a fork rather than Peanuts / Banana Native. */
    val fork: String? = null,
) {
    /** This file and the game's others: the .nup first, then .nsz, then game files. */
    val all get() = listOf(this) + files
    /** A game file not packed by Kumquat: .nsp / .xci, shown so it can be built with one tap. */
    val raw get() = format == "nsp" || format == "xci"
}

/** "Show in Library" from History: the file whose page to open. */
object LibraryNav {
    val focus = MutableStateFlow<String?>(null)
    fun open(path: String) { focus.value = path }
}

/**
 * What each .nup holds, remembered until the file changes (path, size, time): the Library then opens almost at once instead of
 * reading every .nup again, and Clean up's summary uses it too. Kept in the app's storage.
 */
object LibCache {
    private val mem = HashMap<String, JSONObject>()
    @Volatile private var loaded = false
    private fun file(ctx: Context) = File(ctx.filesDir, "library-cache.json")
    fun key(f: File) = "${f.absolutePath}|${f.length()}|${f.lastModified()}"

    @Synchronized fun get(ctx: Context, f: File): JSONObject? {
        if (!loaded) { loaded = true; runCatching { JSONObject(file(ctx).readText()).let { o -> o.keys().forEach { k -> mem[k] = o.getJSONObject(k) } } } }
        return mem[key(f)]
    }
    @Synchronized fun put(f: File, v: JSONObject) { mem[key(f)] = v }
    /** Keeps only the files seen in this scan, and writes the cache. */
    @Synchronized fun save(ctx: Context, seen: Set<String>) {
        mem.keys.retainAll(seen)
        runCatching { file(ctx).writeText(JSONObject(mem as Map<*, *>).toString()) }
    }
}

/** Where Library sends the user: Edit or Compress with this file picked. Taken once by the Repack screen. */
object NupLaunch {
    @Volatile var edit: String? = null
    @Volatile var compress: String? = null
    /** A game file opened with Kumquat: Game files with it picked. */
    @Volatile var game: String? = null
    /** Build all: every game file still to build, picked in Game files at once (their updates and DLC found and ticked there). */
    @Volatile var games: List<String>? = null
    /** A .nup to extract: Convert files with it picked, set to a folder. */
    @Volatile var extract: String? = null
}

class LibraryViewModel(app: android.app.Application) : androidx.lifecycle.AndroidViewModel(app) {
    data class State(val loading: Boolean = false, val games: List<LibGame> = emptyList(), val note: String = "")
    private val _state = MutableStateFlow(State())
    val state = _state.asStateFlow()
    private val ctx: Context get() = getApplication()

    fun load() {
        if (_state.value.loading) return
        _state.update { it.copy(loading = true, note = Tr.s(R.string.libwork_looking_in_1_s, FileFinder.summary(ctx))) }
        viewModelScope.launch {
            val games = withContext(Dispatchers.IO) { runCatching { scan() }.getOrDefault(emptyList()) }
            // what a paired device asks for when comparing games (Devices): this device's games as of this scan
            withContext(Dispatchers.IO) { com.nszconverter.link.GameCompare.remember(ctx, games) }
            _state.update {
                it.copy(loading = false, games = games.sortedBy { g -> g.name.lowercase() },
                    note = if (games.isEmpty()) com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_lib_none_in, FileFinder.summary(ctx)) else "")
            }
        }
    }

    private fun storageOf(p: String) = if (p.startsWith("/storage/emulated/")) "Phone storage" else "SD card"

    /** "v65536" stands in when a file names no version text: not a version text to compare with a list (same as the badge). */
    private fun realDisp(d: String) = d.takeIf { it.isNotEmpty() && !it.removePrefix("v").all(Char::isDigit) }

    private fun native(app: String, ver: Long, disp0: String): Pair<String, String?> {
        val disp = realDisp(disp0).orEmpty()
        val listed = GameLists.listed(ctx, app)
        return when {
            listed -> GameLists.mismatch(ctx, app, ver.takeIf { it > 0 }, disp.ifEmpty { null })?.let { "mismatch" to it } ?: ("supported" to null)
            GameLists.experimental(ctx, app) -> "experimental" to null
            else -> "unsupported" to null
        }
    }

    /** The fork behind [native]'s answer, if it's a fork's (null: Peanuts / Banana Native's own list). */
    private fun forkOf(app: String, ver: Long, disp: String, native: String): String? = when (native) {
        "supported" -> GameLists.forkCovering(ctx, app, ver.takeIf { it > 0 }, realDisp(disp))
        "experimental" -> GameLists.experimentalFork(ctx, app)
        else -> null
    }

    private fun scan(): List<LibGame> {
        val out = mutableListOf<LibGame>()
        val tools by lazy { com.nszconverter.util.Py.get().getModule("nup_tools") }
        val seen = HashSet<String>()
        for (f in FileFinder.nups(ctx)) {
            seen += LibCache.key(f)
            val cached = LibCache.get(ctx, f)
            val r = cached ?: runCatching { JSONObject(tools.callAttr("library_info", f.absolutePath).toString()) }.getOrNull() ?: continue
            if (!r.optBoolean("ok")) continue
            val a = r.getJSONArray("packages")
            val pk = (0 until a.length()).map { a.getJSONObject(it) }
            val base = pk.firstOrNull { it.getInt("kind") == 0 } ?: pk.firstOrNull { it.getInt("kind") == 1 }
            val app = base?.getString("title_id")?.let { UpdateFinder.appOf(it) } ?: ""
            val upd = pk.filter { it.getInt("kind") == 1 }.maxByOrNull { it.getLong("version") }
            val ver = upd?.getLong("version") ?: 0L
            val disp = upd?.optString("display_version").orEmpty().ifEmpty { if (upd != null) "v$ver" else "" }
            var comp = when {
                r.optBoolean("unfinished") -> "unknown"
                r.optLong("compressible") == 0L -> "done"
                r.optLong("compressed") > 0 -> "some"
                else -> "none"
            }
            // partly: usually a DLC whose files didn't shrink — only flagged when compressing would really gain (same rule as Compress)
            if (comp == "some") {
                val saved = if (r.has("k_saved")) r.optLong("k_saved") else
                    runCatching { JSONObject(tools.callAttr("compress_info", f.absolutePath).toString()) }.getOrNull()?.optLong("saved") ?: 0L
                r.put("k_saved", saved)
                if (saved < (500L shl 20) && saved < f.length() * 15 / 100) comp = "done"
            }
            if (cached == null && !r.optBoolean("unfinished")) LibCache.put(f, r)
            val (nat, note) = if (app.isEmpty()) "unsupported" to null else native(app, ver, disp)
            out += LibGame(f.absolutePath, "nup", r.optString("name").ifEmpty { f.nameWithoutExtension }, app, disp, ver,
                pk.count { it.getInt("kind") == 2 }, f.length(), comp, nat, note, storageOf(f.absolutePath), f.parentFile?.name.orEmpty(),
                indexed = com.nszconverter.nup.Kmaps.has(ctx, app, ver), modified = f.lastModified(), fork = forkOf(app, ver, disp, nat))
        }
        LibCache.save(ctx, seen)
        // .nsz / .xcz, and game files not built yet (.nsp / .xci): what's in each file (probed once, cached)
        val keys = File(ctx.filesDir, "keys/prod.keys")
        if (keys.isFile) FileFinder.allTitles(ctx, keys.absolutePath).filter { File(it.file).extension.lowercase() in setOf("nsz", "xcz", "nsp", "xci") }
            .groupBy { it.file }.forEach { (file, ts) ->
                val base = ts.firstOrNull { it.kind == 0 } ?: return@forEach   // update- or DLC-only files aren't games on their own
                val upd = ts.filter { it.kind == 1 }.maxByOrNull { it.version } ?: base.takeIf { it.version > 0 }   // a Kumquat .nsz: update built in
                val disp = upd?.let { it.displayVersion.ifEmpty { "v${it.version}" } }.orEmpty()
                val (nat, note) = native(base.appId, upd?.version ?: 0L, disp)
                val fl = File(file)
                out += LibGame(file, fl.extension.lowercase(), base.name.ifEmpty { fl.nameWithoutExtension }, base.appId.lowercase(), disp, upd?.version ?: 0L,
                    ts.filter { it.kind == 2 }.map { it.titleId }.distinct().size, fl.length(), "na", nat, note, storageOf(file), fl.parentFile?.name.orEmpty(),
                    modified = fl.lastModified(), fork = forkOf(base.appId.lowercase(), upd?.version ?: 0L, disp, nat))
            }
        // names for artwork lookups by name (SteamGridDB)
        out.forEach { g -> if (g.appId.isNotEmpty()) com.nszconverter.nup.SteamGrid.rememberName(ctx, g.appId, g.name) }
        // one tile per game: its .nup (else .nsz, else the game file with the newest update) leads, the rest go with it
        val rank = mapOf("nup" to 0, "nsz" to 1, "xcz" to 1, "nsp" to 2, "xci" to 2)
        return out.groupBy { it.appId.ifEmpty { it.path } }.values.map { l ->
            val s = l.sortedWith(compareBy<LibGame>({ rank[it.format] ?: 3 }, { -it.updateVersion }))
            s.first().copy(files = s.drop(1))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(padding: PaddingValues, onEdit: () -> Unit, onCompress: () -> Unit, onBuild: () -> Unit = {}, onConvert: () -> Unit = {}, onSaves: () -> Unit = {}, onDevices: () -> Unit = {}, vm: LibraryViewModel = viewModel()) {
    val st by vm.state.collectAsStateWithLifecycle()
    val offers by UpdateFinder.found.collectAsStateWithLifecycle()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var filter by rememberSaveable { mutableStateOf("all") }
    var sort by rememberSaveable { mutableStateOf("name") }
    var query by rememberSaveable { mutableStateOf("") }
    var searching by rememberSaveable { mutableStateOf(false) }
    var openPath by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { vm.load() }
    // "Show in Library" from History
    val focus by LibraryNav.focus.collectAsStateWithLifecycle()
    LaunchedEffect(focus, st.games) { focus?.let { p -> st.games.firstOrNull { g -> g.all.any { it.path == p } }?.let { openPath = it.path; LibraryNav.focus.value = null } } }

    val add: (UpdateFinder.Found) -> Unit = { f -> UpdateFinder.pending = f; onEdit() }
    // "Not now" hides the offer, with a moment to take it back
    val snack = remember { androidx.compose.material3.SnackbarHostState() }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val dismiss: (UpdateFinder.Found) -> Unit = { f ->
        UpdateFinder.dismiss(ctx, f)
        scope.launch {
            if (snack.showSnackbar(com.nszconverter.util.Tr.s(R.string.msg_hidden_1_s, f.game), actionLabel = com.nszconverter.util.Tr.s(R.string.msg_undo), duration = androidx.compose.material3.SnackbarDuration.Short) ==
                androidx.compose.material3.SnackbarResult.ActionPerformed) UpdateFinder.undismiss(ctx, f)
        }
    }
    st.games.firstOrNull { it.path == openPath }?.let { g ->
        androidx.activity.compose.BackHandler { openPath = null }
        GamePage(g, padding, offer = offers.firstOrNull { o -> g.all.any { it.path == o.nup } }, onBack = { openPath = null },
            onEdit = { p -> NupLaunch.edit = p; onEdit() }, onCompress = { p -> NupLaunch.compress = p; onCompress() }, onOffer = add,
            onBuild = { p -> NupLaunch.game = p; onBuild() }, onExtract = { p -> NupLaunch.extract = p; onConvert() })
        return
    }

    val q = query.trim().lowercase()
    val shown = st.games.filter { g ->
        (q.isEmpty() || g.name.lowercase().contains(q) || g.all.any { File(it.path).name.lowercase().contains(q) }) && when (filter) {
            "unc" -> g.compression == "none" || g.compression == "some"
            "version" -> g.native == "mismatch"
            "offers" -> offers.any { it.nup == g.path }
            "raw" -> g.raw
            else -> true
        }
    }.let { l -> when (sort) { "size" -> l.sortedByDescending { it.size }; "recent" -> l.sortedByDescending { it.modified }; else -> l.sortedBy { it.name.lowercase() } } }
    // Games | Sync (or Saves, with Settings › Other devices on "This device only")
    var tab by rememberSaveable { mutableStateOf(0) }
    Column(Modifier.padding(padding).fillMaxSize()) {
    androidx.compose.material3.TabRow(selectedTabIndex = tab) {
        androidx.compose.material3.Tab(tab == 0, { tab = 0 }, text = { Text(stringResource(R.string.library_tab_games)) })
        androidx.compose.material3.Tab(tab == 1, { tab = 1 }, text = {
            Text(stringResource(if (com.nszconverter.util.Opts.linkEnabled) R.string.library_tab_sync else R.string.saves_title))
        })
    }
    if (tab == 1) { com.nszconverter.ui.saves.SyncPane(onDevices = onDevices); return@Column }
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 720.dp
        Row(Modifier.fillMaxSize()) {
            // one column in portrait, two or more side by side in landscape
            androidx.compose.foundation.lazy.grid.LazyVerticalGrid(
                columns = androidx.compose.foundation.lazy.grid.GridCells.Adaptive(minSize = 340.dp),
                modifier = Modifier.weight(1f).fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp),
            ) {
                item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) { Column {
                    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.library_library), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                        if (st.loading) CircularProgressIndicator(Modifier.size(20.dp).padding(end = 4.dp), strokeWidth = 2.dp)
                        androidx.compose.material3.IconButton(onClick = { searching = !searching; if (!searching) query = "" }) {
                            androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Outlined.Search, stringResource(R.string.ui_search)) }
                        SortMenu(sort) { sort = it }
                        if (!st.loading) androidx.compose.material3.IconButton(onClick = vm::load) {
                            androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Outlined.Refresh, stringResource(R.string.ui_refresh)) }
                    }
                    val total = st.games.sumOf { g -> g.all.sumOf { it.size } }
                    if (st.games.isNotEmpty()) Text(stringResource(R.string.library_1_s_games_2_s, st.games.size, total.humanBytes()), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 20.dp))
                    if (searching) androidx.compose.material3.OutlinedTextField(
                        query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                        placeholder = { Text(stringResource(R.string.library_search_your_games)) }, singleLine = true, shape = MaterialTheme.shapes.extraLarge,
                        leadingIcon = { androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Outlined.Search, null) },
                    )
                    // narrow screens: the offers as one slim bar that opens
                    if (!wide && offers.isNotEmpty()) OffersBar(offers, add, dismiss)
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(filter == "all", { filter = "all" }, { Text(stringResource(R.string.library_all_1_s, st.games.size)) })
                        val files = st.games.count { it.raw }
                        if (files > 0) FilterChip(filter == "raw", { filter = "raw" }, { Text(stringResource(R.string.library_to_build_1_s, files)) })
                        val unc = st.games.count { it.compression == "none" || it.compression == "some" }
                        if (unc > 0) FilterChip(filter == "unc", { filter = "unc" }, { Text(stringResource(R.string.library_not_compressed_1_s, unc)) })
                        val other = st.games.count { it.native == "mismatch" }
                        if (other > 0) FilterChip(filter == "version", { filter = "version" }, { Text(stringResource(R.string.library_other_version_1_s, other)) })
                        val found = st.games.count { g -> offers.any { it.nup == g.path } }
                        if (found > 0) FilterChip(filter == "offers", { filter = "offers" }, { Text(stringResource(R.string.library_update_found_1_s, found)) })
                    }
                    // "To build": all of them into Game files in one go, to look over and build there
                    if (filter == "raw") st.games.filter { it.raw }.takeIf { it.isNotEmpty() }?.let { todo ->
                        androidx.compose.material3.FilledTonalButton(onClick = { NupLaunch.games = todo.map { it.path }; onBuild() },
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) { Text(stringResource(R.string.library_build_all, todo.size)) }
                    }
                    if (st.note.isNotEmpty()) Text(st.note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
                    if (st.games.isEmpty() && !st.loading) LibraryEmpty()
                } }
                gridItems(shown, key = { it.path }) { g ->
                    LibRow(g, offer = offers.firstOrNull { o -> g.all.any { it.path == o.nup } }, onOpen = { openPath = g.path }, onOffer = add,
                        onBuild = { NupLaunch.game = g.path; onBuild() })
                }
            }
            // wide screens (handhelds in landscape): a side panel, easy to see, easy to fold away
            if (wide && offers.isNotEmpty()) OffersPanel(offers, add, dismiss)
        }
        androidx.compose.material3.SnackbarHost(snack, Modifier.align(Alignment.BottomCenter))
    }
    }
}

@Composable
private fun SortMenu(sort: String, onSort: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        androidx.compose.material3.IconButton(onClick = { open = true }) {
            androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.AutoMirrored.Outlined.Sort, stringResource(R.string.ui_sort)) }
        androidx.compose.material3.DropdownMenu(open, { open = false }) {
            listOf("name" to com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_sort_name), "size" to com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_sort_size), "recent" to com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_sort_recent)).forEach { (k, label) ->
                androidx.compose.material3.DropdownMenuItem(text = { Text(label) }, onClick = { onSort(k); open = false },
                    leadingIcon = { if (k == sort) androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Outlined.Check, null) })
            }
        }
    }
}

@Composable
private fun LibraryEmpty() {
    Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Outlined.VideoLibrary, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.size(12.dp))
        Text(stringResource(R.string.library_no_games_here_yet), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.library_your_nup_and_nsz_files_show), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

/** What an offer adds, in a few words: "update 2.2.1 + 2 DLC". */
private fun offerText(f: UpdateFinder.Found) = listOfNotNull(
    f.update?.let { com.nszconverter.util.Tr.s(com.nszconverter.R.string.library_update_1_s, it.displayVersion.ifEmpty { "v${it.version}" }) }, f.dlc.size.takeIf { it > 0 }?.let { com.nszconverter.util.Tr.s(com.nszconverter.R.string.tools_1_s_dlc, it) },
).joinToString(" + ")

@Composable
private fun OfferItem(f: UpdateFinder.Found, add: (UpdateFinder.Found) -> Unit, dismiss: (UpdateFinder.Found) -> Unit) {
    Column(Modifier.padding(vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            GameIcon(f.nup, Modifier.padding(end = 10.dp), size = 36.dp, game = f.appId)
            Column(Modifier.weight(1f)) {
                Text(f.game, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                f.update?.let { u -> com.nszconverter.ui.components.PortBadge(f.appId, u.version, u.displayVersion, Modifier.padding(top = 2.dp)) }
            }
        }
        Row {
            TextButton(onClick = { add(f) }) { Text(stringResource(R.string.library_add) + offerText(f)) }
            TextButton(onClick = { dismiss(f) }) { Text(stringResource(R.string.library_not_now)) }
        }
    }
}

@Composable
private fun OffersPanel(offers: List<UpdateFinder.Found>, add: (UpdateFinder.Found) -> Unit, dismiss: (UpdateFinder.Found) -> Unit) {
    var open by rememberSaveable { mutableStateOf(true) }
    androidx.compose.material3.Surface(
        color = MaterialTheme.colorScheme.primaryContainer, shape = androidx.compose.foundation.shape.RoundedCornerShape(topStart = 20.dp, bottomStart = 20.dp),
        modifier = Modifier.padding(vertical = 8.dp).then(if (open) Modifier.width(300.dp) else Modifier.width(52.dp)).fillMaxSize(),
    ) {
        if (!open) Column(Modifier.handheldClickable(MaterialTheme.shapes.medium) { open = true }.padding(vertical = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            androidx.compose.material3.Badge { Text("${offers.size}") }
            Spacer(Modifier.size(8.dp))
            androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.AutoMirrored.Outlined.KeyboardArrowLeft, stringResource(R.string.ui_show))
        } else LazyColumn(Modifier.padding(horizontal = 12.dp)) {
            item {
                Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.library_found_in_your_folders), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    androidx.compose.material3.IconButton(onClick = { open = false }) {
                        androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.AutoMirrored.Outlined.KeyboardArrowRight, stringResource(R.string.ui_hide)) }
                }
            }
            items(offers, key = { it.id }) { f -> OfferItem(f, add, dismiss) }
        }
    }
}

@Composable
private fun OffersBar(offers: List<UpdateFinder.Found>, add: (UpdateFinder.Found) -> Unit, dismiss: (UpdateFinder.Found) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    androidx.compose.material3.Surface(
        color = MaterialTheme.colorScheme.primaryContainer, shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
    ) {
        Column(Modifier.handheldClickable(MaterialTheme.shapes.medium) { open = !open }.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Text(com.nszconverter.ui.components.plural(R.plurals.library_offers_found, offers.size) + if (open) "  ▾" else "  ▸", style = MaterialTheme.typography.titleSmall)
            if (open) offers.forEach { f -> OfferItem(f, add, dismiss) }
        }
    }
}

@Composable
private fun LibRow(g: LibGame, offer: UpdateFinder.Found?, onOpen: () -> Unit, onOffer: (UpdateFinder.Found) -> Unit, onBuild: () -> Unit) {
    Card(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).handheldClickable(MaterialTheme.shapes.medium) { onOpen() },
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                GameIcon(g.path, Modifier.padding(end = 12.dp), size = 48.dp, game = g.appId)
                Column(Modifier.weight(1f)) {
                    Text(g.name, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(
                        listOfNotNull(
                            g.update.takeIf { it.isNotEmpty() } ?: if (g.raw) stringResource(R.string.library_base_game) else stringResource(R.string.library_no_update),
                            g.dlc.takeIf { it > 0 }?.let { stringResource(R.string.library_1_s_dlc, it) }, "· ${g.size.humanBytes()}", if (g.format != "nup") "· .${g.format}" else null,
                        ).joinToString(" "),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        // the formats this game is here in: ".nup + .nsp"; a game only as a game file is "not built"
                        val formats = g.all.map { ".${it.format}" }.distinct()
                        if (g.raw) Badge(formats.joinToString(" + ") + stringResource(R.string.library_not_built), MaterialTheme.colorScheme.tertiaryContainer)
                        else if (formats.size > 1) Badge(formats.joinToString(" + "), MaterialTheme.colorScheme.surfaceContainerHighest)
                        if (g.appId.isNotEmpty()) com.nszconverter.ui.components.PortBadge(g.appId, g.updateVersion, g.update.removePrefix("v").takeIf { !it.all(Char::isDigit) })
                        if (g.format == "nup" && g.updateVersion > 0 && g.indexed) Badge(stringResource(R.string.library_indexed), MaterialTheme.colorScheme.secondaryContainer)
                        when (g.compression) { "none" -> com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_not_compressed_cap); "some" -> com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_partly_compressed_cap); else -> null }
                            ?.let { Badge(it, MaterialTheme.colorScheme.tertiaryContainer) }
                    }
                }
            }
            offer?.let { f ->
                TextButton(onClick = { onOffer(f) }, contentPadding = PaddingValues(horizontal = 0.dp)) { Text(stringResource(R.string.library_add) + offerText(f)) }
            }
            if (g.raw) TextButton(onClick = onBuild, contentPadding = PaddingValues(horizontal = 0.dp)) { Text(stringResource(R.string.library_build)) }
        }
    }
}

/** One game's page: what's inside (with DLC names), what it plays in, its actions, and everything that happened to it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GamePage(g: LibGame, padding: PaddingValues, offer: UpdateFinder.Found?, onBack: () -> Unit, onEdit: (String) -> Unit, onCompress: (String) -> Unit, onOffer: (UpdateFinder.Found) -> Unit, onBuild: (String) -> Unit, onExtract: (String) -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val c = MaterialTheme.colorScheme
    // what's inside: the .nup's packages (with sizes), or the .nsz's titles
    val inside by androidx.compose.runtime.produceState<List<Triple<Int, String, String>>?>(null, g.path) {
        value = withContext(Dispatchers.IO) { runCatching { insideOf(ctx, g) }.getOrDefault(emptyList()) }
    }
    val history by androidx.compose.runtime.produceState<List<com.nszconverter.tasks.LogStore.Entry>>(emptyList(), g.path) {
        value = withContext(Dispatchers.IO) {
            val names = g.all.map { File(it.path).name.lowercase() }
            com.nszconverter.tasks.LogStore.entries(ctx).filter { e ->
                (g.appId.isNotEmpty() && e.game == g.appId) || g.all.any { it.path == e.output } ||
                    com.nszconverter.tasks.LogStore.lines(e).any { l -> val ll = l.lowercase(); names.any { ll.contains(it) } }
            }
        }
    }
    val dlcNames by com.nszconverter.nup.DlcNames.names.collectAsStateWithLifecycle()
    var sending by remember { mutableStateOf<LibGame?>(null) }
    sending?.let { f ->
        com.nszconverter.ui.devices.SendToDeviceDialog(File(f.path).name, listOf(com.nszconverter.link.outFileOf(f.path, f.format, f.appId))) { sending = null }
    }
    LaunchedEffect(inside) { inside?.filter { it.first == 2 }?.map { it.second }?.let { com.nszconverter.nup.DlcNames.request(ctx, it) } }
    androidx.compose.material3.Scaffold(
        modifier = Modifier.padding(padding),
        topBar = {
            androidx.compose.material3.TopAppBar(
                title = { Text(g.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { androidx.compose.material3.IconButton(onClick = onBack) {
                    androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.ui_back)) } },
            )
        },
    ) { inner ->
        LazyColumn(Modifier.padding(inner).readableWidth(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = c.surfaceContainer), shape = MaterialTheme.shapes.large) {
                    Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        GameIcon(g.path, size = 88.dp, game = g.appId)
                        Spacer(Modifier.size(16.dp))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(portWords(g), style = MaterialTheme.typography.titleSmall,
                                color = when (g.native) { "supported" -> c.primary; "mismatch" -> c.error; else -> c.onSurface })
                            Text(listOfNotNull(g.size.humanBytes(), when { g.raw -> stringResource(R.string.library_game_file_not_compressed); g.compression == "none" -> stringResource(R.string.library_not_compressed); g.compression == "some" -> stringResource(R.string.library_partly_compressed); else -> stringResource(R.string.library_compressed) },
                                stringResource(R.string.library_indexed_2).takeIf { g.indexed }).joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                            if (g.appId.isNotEmpty()) ArtworkButtons(g.appId, g.name, g.path)
                        }
                    }
                }
            }
            offer?.let { f -> item {
                androidx.compose.material3.FilledTonalButton(onClick = { onOffer(f) }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.library_add) + offerText(f) + stringResource(R.string.library_found_in_your_folders_2)) }
            } }
            // another version than the profile's and no file of the right one found: say what to look for (the offer above appears once there is one)
            if (g.native == "mismatch" && offer?.matchesProfile != true) item {
                Text(stringResource(R.string.library_mismatch_no_file, g.nativeNote ?: stringResource(R.string.m_another_version)),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            item {
                Text(stringResource(R.string.library_inside), style = MaterialTheme.typography.titleMedium)
                val list = inside
                if (list == null) CircularProgressIndicator(Modifier.padding(8.dp).size(20.dp), strokeWidth = 2.dp)
                else {
                    val (dlc, rest) = list.partition { it.first == 2 }
                    rest.forEach { (k, id, info) -> InsideRow(if (k == 0) stringResource(R.string.library_base_game_2) else stringResource(R.string.library_update), info) }
                    var open by rememberSaveable { mutableStateOf(dlc.size <= 4) }
                    if (dlc.isNotEmpty()) {
                        Row(Modifier.fillMaxWidth().handheldClickable(MaterialTheme.shapes.small) { open = !open }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(R.string.library_dlc_1_s, dlc.size), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                            Text(if (open) "▴" else "▾", color = c.onSurfaceVariant)
                        }
                        if (open) dlc.forEach { (_, id, info) -> InsideRow(com.nszconverter.nup.DlcNames.label(dlcNames, id, g.name), info, indent = true) }
                    }
                    if (list.isEmpty()) Text(stringResource(R.string.library_couldn_t_read_what_s_inside), style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
                }
            }
            // every file of this game, each with what can be done with it
            item {
                Text(if (g.files.isEmpty()) stringResource(R.string.library_file) else stringResource(R.string.library_files), style = MaterialTheme.typography.titleMedium)
                g.all.forEach { f ->
                    Card(Modifier.fillMaxWidth().padding(top = 6.dp), colors = CardDefaults.cardColors(containerColor = c.surfaceContainer), shape = MaterialTheme.shapes.medium) {
                        Column(Modifier.padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 2.dp)) {
                            Text(File(f.path).name, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(listOfNotNull(".${f.format}", f.update.takeIf { it.isNotEmpty() }?.let { stringResource(R.string.library_update_1_s, it) }, f.size.humanBytes(), "${f.storage} · ${f.folder}").joinToString(" · "),
                                style = MaterialTheme.typography.labelSmall, color = c.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
                            androidx.compose.foundation.layout.FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                // a game file: build it (its update and DLC in your folders are found and ticked)
                                if (f.raw) TextButton(onClick = { onBuild(f.path) }) { Text(stringResource(R.string.library_build_nup_nsz)) }
                                else TextButton(onClick = { onEdit(f.path) }) { Text(stringResource(R.string.library_edit)) }
                                if (f.format == "nup" && (f.compression == "none" || f.compression == "some")) TextButton(onClick = { onCompress(f.path) }) { Text(stringResource(R.string.library_compress)) }
                                if (f.format == "nup") TextButton(onClick = { onExtract(f.path) }) { Text(stringResource(R.string.library_extract)) }
                                // every file read back against its stored hash, as a queued job (it can take minutes for a big game)
                                if (f.format == "nup") TextButton(onClick = {
                                    val file = File(f.path)
                                    com.nszconverter.tasks.TaskQueue.add(com.nszconverter.util.Tr.s(R.string.check_task, file.name), "CONVERT") { com.nszconverter.tasks.RepackOps.check(file, ctx.applicationContext) }
                                    android.widget.Toast.makeText(ctx, com.nszconverter.util.Tr.s(R.string.check_queued), android.widget.Toast.LENGTH_SHORT).show()
                                }) { Text(stringResource(R.string.check_file)) }
                                // damaged files found by Check: from this device's other copies of the game, or a paired device's
                                if (f.format == "nup") {
                                    val tasksNow by com.nszconverter.tasks.TaskQueue.tasks.collectAsStateWithLifecycle()
                                    val damaged = remember(f.path, tasksNow) { com.nszconverter.link.NupRepair.damaged(ctx, File(f.path)) }
                                    val peers by com.nszconverter.link.Link.peers.collectAsStateWithLifecycle()
                                    var pick by remember { mutableStateOf(false) }
                                    if (damaged != null) Box {
                                        TextButton(onClick = { pick = true }) { Text(stringResource(R.string.repair_button)) }
                                        androidx.compose.material3.DropdownMenu(pick, { pick = false }) {
                                            androidx.compose.material3.DropdownMenuItem(text = { Text(stringResource(R.string.repair_from_here)) }, onClick = {
                                                pick = false
                                                val file = File(f.path)
                                                com.nszconverter.tasks.TaskQueue.add(com.nszconverter.util.Tr.s(R.string.repair_task, file.name), "CONVERT") {
                                                    com.nszconverter.tasks.RepackOps.repairHere(file, ctx.applicationContext, g.appId)
                                                }
                                                android.widget.Toast.makeText(ctx, com.nszconverter.util.Tr.s(R.string.check_queued), android.widget.Toast.LENGTH_SHORT).show()
                                            })
                                            if (com.nszconverter.util.Opts.linkEnabled) peers.forEach { p ->
                                                androidx.compose.material3.DropdownMenuItem(text = { Text(stringResource(R.string.repair_from, p.name)) }, onClick = {
                                                    pick = false
                                                    val file = File(f.path)
                                                    com.nszconverter.tasks.TaskQueue.add(com.nszconverter.util.Tr.s(R.string.repair_task, file.name), "CONVERT") {
                                                        com.nszconverter.tasks.RepackOps.repair(file, ctx.applicationContext, p.id, p.name, g.appId)
                                                    }
                                                    android.widget.Toast.makeText(ctx, com.nszconverter.util.Tr.s(R.string.check_queued), android.widget.Toast.LENGTH_SHORT).show()
                                                })
                                            }
                                        }
                                    }
                                }
                                if (com.nszconverter.util.Opts.linkEnabled) TextButton(onClick = { sending = f }) { Text(stringResource(R.string.link_send)) }
                            }
                        }
                    }
                }
            }
            if (history.isNotEmpty()) item {
                Text(stringResource(R.string.library_history), style = MaterialTheme.typography.titleMedium)
                history.take(20).forEach { e ->
                    Row(Modifier.padding(vertical = 3.dp)) {
                        Text(if (e.failed) "✗" else if (e.cleanup) "🗑" else "✓", color = if (e.failed) c.error else c.primary, modifier = Modifier.width(24.dp))
                        Column(Modifier.weight(1f)) {
                            Text(e.title, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(e.finished.ago(), style = MaterialTheme.typography.labelSmall, color = c.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun InsideRow(label: String, info: String, indent: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(start = if (indent) 12.dp else 0.dp, top = 4.dp, bottom = 4.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(info, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Pick an image as the game's artwork, or go back to its own (or the one found online). */
@Composable
private fun ArtworkButtons(appId: String, name: String, path: String) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var finding by remember { mutableStateOf(false) }
    if (finding) ArtworkSearchDialog(appId, name) { finding = false }
    val ch by com.nszconverter.nup.GameIcons.changed.collectAsStateWithLifecycle()
    val custom = remember(appId, ch) { com.nszconverter.nup.GameIcons.customFile(ctx, appId).isFile }
    val pick = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch(Dispatchers.IO) {
            if (!com.nszconverter.nup.GameIcons.setCustom(ctx, appId, uri)) withContext(Dispatchers.Main) {
                android.widget.Toast.makeText(ctx, com.nszconverter.util.Tr.s(R.string.art_failed), android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(0.dp)) {
        TextButton(onClick = { pick.launch("image/*") }, contentPadding = PaddingValues(horizontal = 0.dp, vertical = 0.dp)) {
            Text(stringResource(if (custom) R.string.art_change else R.string.art_pick), style = MaterialTheme.typography.labelMedium)
        }
        if (com.nszconverter.nup.SteamGrid.enabled(ctx)) TextButton(onClick = { finding = true }, contentPadding = PaddingValues(start = 12.dp)) {
            Text(stringResource(R.string.art_find), style = MaterialTheme.typography.labelMedium)
        }
        if (custom) TextButton(onClick = { com.nszconverter.nup.GameIcons.removeCustom(ctx, appId) }, contentPadding = PaddingValues(start = 12.dp)) {
            Text(stringResource(R.string.art_remove), style = MaterialTheme.typography.labelMedium)
        }
    }
    // the artwork shown (picked or found) into the .nup itself, so it goes wherever the file goes (Peanuts reads it there too)
    var saving by remember { mutableStateOf(false) }
    val shown = remember(appId, ch) { com.nszconverter.nup.GameIcons.shownFile(ctx, appId).takeIf { it.isFile } }
    // only when it would change something: artwork you picked, or found artwork for a .nup that has none of its own
    val ownIcon by androidx.compose.runtime.produceState<Boolean?>(null, path, ch) {
        value = if (!path.endsWith(".nup", true)) null else withContext(Dispatchers.IO) {
            runCatching {
                val tmp = java.io.File(ctx.cacheDir, "own-icon.tmp")
                JSONObject(com.nszconverter.util.Py.get().getModule("nup_tools").callAttr("nup_icon", path, tmp.absolutePath).toString())
                    .optBoolean("found").also { tmp.delete() }
            }.getOrNull()
        }
    }
    if (path.endsWith(".nup", true) && shown != null && (custom || ownIcon == false)) TextButton(enabled = !saving, contentPadding = PaddingValues(horizontal = 0.dp, vertical = 0.dp), onClick = {
        saving = true
        scope.launch {
            val err = withContext(Dispatchers.IO) {
                runCatching {
                    val ed = com.nszconverter.util.Py.get().getModule("nup_edit")
                    var r = JSONObject(ed.callAttr("set_icon", path, shown.absolutePath).toString())
                    // an earlier edit of this file was left unfinished: that's done now, so the artwork goes in next
                    if (r.optBoolean("ok") && r.optBoolean("resumed")) r = JSONObject(ed.callAttr("set_icon", path, shown.absolutePath).toString())
                    if (r.optBoolean("ok")) null else r.optString("error", "?")
                }.getOrElse { it.message ?: "?" }
            }
            saving = false
            com.nszconverter.nup.GameIcons.bump()
            android.widget.Toast.makeText(ctx, if (err == null) com.nszconverter.util.Tr.s(R.string.art_saved) else com.nszconverter.util.Tr.s(R.string.art_save_failed, err), android.widget.Toast.LENGTH_SHORT).show()
        }
    }) { Text(stringResource(if (saving) R.string.art_saving else R.string.art_save_into), style = MaterialTheme.typography.labelMedium) }
}

/** Search SteamGridDB by name (filled in from the game's), pick a game, then pick one of its pictures. */
@Composable
private fun ArtworkSearchDialog(appId: String, name: String, onDone: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var term by remember { mutableStateOf(com.nszconverter.nup.SteamGrid.searchTerm(name)) }
    var busy by remember { mutableStateOf(false) }
    var games by remember { mutableStateOf<List<com.nszconverter.nup.SteamGrid.Game>?>(null) }
    var picked by remember { mutableStateOf<com.nszconverter.nup.SteamGrid.Game?>(null) }
    var images by remember { mutableStateOf<List<com.nszconverter.nup.SteamGrid.Image>?>(null) }
    fun search() { busy = true; picked = null; images = null
        scope.launch { games = withContext(Dispatchers.IO) { com.nszconverter.nup.SteamGrid.search(ctx, term.trim()) }; busy = false } }
    LaunchedEffect(Unit) { if (term.length >= 2) search() }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDone,
        title = { Text(stringResource(R.string.art_find_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (picked == null) {
                    androidx.compose.material3.OutlinedTextField(term, { term = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                        trailingIcon = { TextButton(onClick = { search() }, enabled = !busy && term.isNotBlank()) { Text(stringResource(R.string.art_search)) } })
                    when {
                        busy -> androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth())
                        games?.isEmpty() == true -> Text(stringResource(R.string.art_none_found), style = MaterialTheme.typography.bodySmall)
                    }
                    androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max = 320.dp)) {
                        items(games.orEmpty().size) { i -> val gm = games!![i]
                            Text(gm.name, Modifier.fillMaxWidth().clickable {
                                picked = gm; busy = true
                                scope.launch { images = withContext(Dispatchers.IO) { com.nszconverter.nup.SteamGrid.images(ctx, gm.id) }; busy = false }
                            }.padding(vertical = 10.dp), style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                } else {
                    Text(picked!!.name, style = MaterialTheme.typography.titleSmall)
                    when {
                        busy -> androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth())
                        images?.isEmpty() == true -> Text(stringResource(R.string.art_no_pictures), style = MaterialTheme.typography.bodySmall)
                    }
                    androidx.compose.foundation.lazy.grid.LazyVerticalGrid(androidx.compose.foundation.lazy.grid.GridCells.Fixed(3),
                        Modifier.heightIn(max = 360.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(images.orEmpty().size) { i -> val im = images!![i]
                            val bmp by androidx.compose.runtime.produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, im.thumb) {
                                value = withContext(Dispatchers.IO) { com.nszconverter.nup.SteamGrid.download(im.thumb)?.let { android.graphics.BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() } }
                            }
                            Box(Modifier.aspectRatio(1f).clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.surfaceContainerHighest).clickable(enabled = !busy) {
                                busy = true
                                scope.launch {
                                    val ok = withContext(Dispatchers.IO) { com.nszconverter.nup.SteamGrid.download(im.url)?.let { com.nszconverter.nup.GameIcons.setCustom(ctx, appId, it) } == true }
                                    busy = false
                                    if (ok) onDone() else android.widget.Toast.makeText(ctx, com.nszconverter.util.Tr.s(R.string.art_failed), android.widget.Toast.LENGTH_SHORT).show()
                                }
                            }, contentAlignment = Alignment.Center) {
                                bmp?.let { androidx.compose.foundation.Image(it, null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop) }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDone) { Text(stringResource(R.string.art_close)) } },
        dismissButton = { if (picked != null) TextButton(onClick = { picked = null; images = null }) { Text(stringResource(R.string.art_back)) } },
    )
}

/** What a game plays in, in words. */
private fun portWords(g: LibGame): String {
    val port = g.fork ?: if (g.appId.startsWith("04")) "Banana Native" else "Peanuts Native"
    return when (g.native) {
        "supported" -> com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_plays_in, port)
        "mismatch" -> com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_profile_for, port, g.nativeNote ?: com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_another_version))
        "experimental" -> com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_experimental_in, port)
        else -> com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_no_profile, port)
    }
}

/** (kind, title id, "1.2.0 · 3.1 GB") per package / title. */
private fun insideOf(ctx: Context, g: LibGame): List<Triple<Int, String, String>> =
    if (g.format == "nup") {
        val r = JSONObject(com.nszconverter.util.Py.get().getModule("nup_edit").callAttr("describe", g.path).toString())
        val a = r.getJSONArray("packages")
        (0 until a.length()).map { a.getJSONObject(it) }.map { o ->
            val v = o.optString("display_version").ifEmpty { "v${o.getLong("version")}" }
            Triple(o.getInt("kind"), o.getString("title_id"), listOfNotNull(v.takeIf { o.getInt("kind") != 2 }, o.optLong("size").takeIf { it > 0 }?.humanBytes()).joinToString(" · "))
        }
    } else FileFinder.titlesOf(g.path).map { t ->
        Triple(t.kind, t.titleId, listOfNotNull(t.displayVersion.ifEmpty { "v${t.version}" }.takeIf { t.kind != 2 }, t.size.takeIf { it > 0 }?.humanBytes()).joinToString(" · "))
    }

/** A small rounded label, e.g. whether a .nup's update is indexed (updates then go in without the base file). */
@Composable
private fun Badge(text: String, color: androidx.compose.ui.graphics.Color) {
    androidx.compose.material3.Surface(color = color, shape = androidx.compose.foundation.shape.RoundedCornerShape(50)) {
        Text(text, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp))
    }
}
