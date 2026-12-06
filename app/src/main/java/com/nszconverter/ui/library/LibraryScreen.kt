package com.nszconverter.ui.library

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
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
)

/** Where Library sends the user: Edit or Compress with this file picked. Taken once by the Repack screen. */
object NupLaunch {
    @Volatile var edit: String? = null
    @Volatile var compress: String? = null
}

class LibraryViewModel(app: android.app.Application) : androidx.lifecycle.AndroidViewModel(app) {
    data class State(val loading: Boolean = false, val games: List<LibGame> = emptyList(), val note: String = "")
    private val _state = MutableStateFlow(State())
    val state = _state.asStateFlow()
    private val ctx: Context get() = getApplication()

    fun load() {
        if (_state.value.loading) return
        _state.update { it.copy(loading = true, note = "Looking in ${FileFinder.summary(ctx)}…") }
        viewModelScope.launch {
            val games = withContext(Dispatchers.IO) { runCatching { scan() }.getOrDefault(emptyList()) }
            _state.update {
                it.copy(loading = false, games = games.sortedBy { g -> g.name.lowercase() },
                    note = if (games.isEmpty()) "No .nup or .nsz files in ${FileFinder.summary(ctx)}. Add the folders your games are in under Settings → Other folders to search." else "")
            }
        }
    }

    private fun storageOf(p: String) = if (p.startsWith("/storage/emulated/")) "Phone storage" else "SD card"

    private fun native(app: String, ver: Long, disp: String): Pair<String, String?> {
        val listed = GameLists.listed(ctx, app)
        return when {
            listed -> GameLists.mismatch(ctx, app, ver.takeIf { it > 0 }, disp.ifEmpty { null })?.let { "mismatch" to it } ?: ("supported" to null)
            GameLists.experimental(ctx, app) -> "experimental" to null
            else -> "unsupported" to null
        }
    }

    private fun scan(): List<LibGame> {
        val out = mutableListOf<LibGame>()
        val tools = Python.getInstance().getModule("nup_tools")
        for (f in FileFinder.nups(ctx)) {
            val r = runCatching { JSONObject(tools.callAttr("library_info", f.absolutePath).toString()) }.getOrNull() ?: continue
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
                val c = runCatching { JSONObject(tools.callAttr("compress_info", f.absolutePath).toString()) }.getOrNull()
                val saved = c?.optLong("saved") ?: 0L
                if (saved < (500L shl 20) && saved < f.length() * 15 / 100) comp = "done"
            }
            val (nat, note) = if (app.isEmpty()) "unsupported" to null else native(app, ver, disp)
            out += LibGame(f.absolutePath, "nup", r.optString("name").ifEmpty { f.nameWithoutExtension }, app, disp, ver,
                pk.count { it.getInt("kind") == 2 }, f.length(), comp, nat, note, storageOf(f.absolutePath), f.parentFile?.name.orEmpty(),
                indexed = com.nszconverter.nup.Kmaps.has(ctx, app, ver))
        }
        // .nsz / .xcz: what's in each file (probed once, cached)
        val keys = File(ctx.filesDir, "keys/prod.keys")
        if (keys.isFile) FileFinder.allTitles(ctx, keys.absolutePath).filter { File(it.file).extension.lowercase() in setOf("nsz", "xcz") }
            .groupBy { it.file }.forEach { (file, ts) ->
                val base = ts.firstOrNull { it.kind == 0 } ?: return@forEach   // update- or DLC-only files aren't games on their own
                val upd = ts.filter { it.kind == 1 }.maxByOrNull { it.version } ?: base.takeIf { it.version > 0 }   // a Kumquat .nsz: update built in
                val disp = upd?.let { it.displayVersion.ifEmpty { "v${it.version}" } }.orEmpty()
                val (nat, note) = native(base.appId, upd?.version ?: 0L, disp)
                val fl = File(file)
                out += LibGame(file, fl.extension.lowercase(), base.name.ifEmpty { fl.nameWithoutExtension }, base.appId.lowercase(), disp, upd?.version ?: 0L,
                    ts.filter { it.kind == 2 }.map { it.titleId }.distinct().size, fl.length(), "na", nat, note, storageOf(file), fl.parentFile?.name.orEmpty())
            }
        return out
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(padding: PaddingValues, onEdit: () -> Unit, onCompress: () -> Unit, vm: LibraryViewModel = viewModel()) {
    val st by vm.state.collectAsStateWithLifecycle()
    val offers by UpdateFinder.found.collectAsStateWithLifecycle()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var filter by rememberSaveable { mutableStateOf("all") }
    LaunchedEffect(Unit) { vm.load() }
    val shown = st.games.filter { g ->
        when (filter) {
            "raw" -> g.compression == "none" || g.compression == "some"
            "version" -> g.native == "mismatch"
            "offers" -> offers.any { it.nup == g.path }
            else -> true
        }
    }
    val add: (UpdateFinder.Found) -> Unit = { f -> UpdateFinder.pending = f; onEdit() }
    val dismiss: (UpdateFinder.Found) -> Unit = { f -> UpdateFinder.dismiss(ctx, f) }
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.padding(padding).fillMaxSize()) {
        val wide = maxWidth >= 720.dp
        Row(Modifier.fillMaxSize()) {
            LazyColumn(Modifier.weight(1f).fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
                item {
                    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Library", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                        if (st.loading) CircularProgressIndicator(Modifier.size(20.dp).padding(end = 4.dp), strokeWidth = 2.dp)
                        else TextButton(onClick = vm::load) { Text("Refresh") }
                    }
                    val total = st.games.sumOf { it.size }
                    if (st.games.isNotEmpty()) Text("${st.games.size} games · ${total.humanBytes()}", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 20.dp))
                    // narrow screens: the offers as one slim bar that opens
                    if (!wide && offers.isNotEmpty()) OffersBar(offers, add, dismiss)
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(filter == "all", { filter = "all" }, { Text("All (${st.games.size})") })
                        FilterChip(filter == "raw", { filter = "raw" }, { Text("Not compressed (${st.games.count { it.compression == "none" || it.compression == "some" }})") })
                        FilterChip(filter == "version", { filter = "version" }, { Text("Other version (${st.games.count { it.native == "mismatch" }})") })
                        FilterChip(filter == "offers", { filter = "offers" }, { Text("Update found (${st.games.count { g -> offers.any { it.nup == g.path } }})") })
                    }
                    if (st.note.isNotEmpty()) Text(st.note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
                }
                items(shown, key = { it.path }) { g ->
                    LibRow(g, offer = offers.firstOrNull { it.nup == g.path },
                        onEdit = { NupLaunch.edit = g.path; onEdit() },
                        onCompress = { NupLaunch.compress = g.path; onCompress() },
                        onOffer = add)
                }
            }
            // wide screens (handhelds in landscape): a side panel, easy to see, easy to fold away
            if (wide && offers.isNotEmpty()) OffersPanel(offers, add, dismiss)
        }
    }
}

/** What an offer adds, in a few words: "update 2.2.1 + 2 DLC". */
private fun offerText(f: UpdateFinder.Found) = listOfNotNull(
    f.update?.let { "update ${it.displayVersion.ifEmpty { "v${it.version}" }}" }, f.dlc.size.takeIf { it > 0 }?.let { "$it DLC" },
).joinToString(" + ")

@Composable
private fun OfferItem(f: UpdateFinder.Found, add: (UpdateFinder.Found) -> Unit, dismiss: (UpdateFinder.Found) -> Unit) {
    Column(Modifier.padding(vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            GameIcon(f.nup, Modifier.padding(end = 10.dp), size = 36.dp)
            Column(Modifier.weight(1f)) {
                Text(f.game, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                f.update?.let { u -> com.nszconverter.ui.components.PortBadge(f.appId, u.version, u.displayVersion, Modifier.padding(top = 2.dp)) }
            }
        }
        Row {
            TextButton(onClick = { add(f) }) { Text("Add " + offerText(f)) }
            TextButton(onClick = { dismiss(f) }) { Text("Not now") }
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
            Text("‹", style = MaterialTheme.typography.titleLarge)
        } else LazyColumn(Modifier.padding(horizontal = 12.dp)) {
            item {
                Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Found in your folders", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    TextButton(onClick = { open = false }) { Text("Hide ›") }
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
            Text((if (offers.size == 1) "1 update or DLC found" else "${offers.size} updates or DLC found") + if (open) "  ▾" else "  ▸", style = MaterialTheme.typography.titleSmall)
            if (open) offers.forEach { f -> OfferItem(f, add, dismiss) }
        }
    }
}

@Composable
private fun LibRow(g: LibGame, offer: UpdateFinder.Found?, onEdit: () -> Unit, onCompress: () -> Unit, onOffer: (UpdateFinder.Found) -> Unit) {
    Card(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                GameIcon(g.path, Modifier.padding(end = 12.dp), size = 48.dp)
                Column(Modifier.weight(1f)) {
                    Text(g.name, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(
                        listOfNotNull(
                            ".${g.format}", g.update.takeIf { it.isNotEmpty() }?.let { "update $it" } ?: "no update",
                            g.dlc.takeIf { it > 0 }?.let { "$it DLC" }, g.size.humanBytes(),
                        ).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text("${g.storage} · ${g.folder}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            // 🥜 Peanuts Native (Switch 1) / 🍌 Banana Native (Switch 2), ✓ ✗ ~, and the badge for base-free updates
            Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (g.appId.isNotEmpty()) com.nszconverter.ui.components.PortBadge(g.appId, g.updateVersion, g.update.removePrefix("v").takeIf { !it.all(Char::isDigit) })
                if (g.format == "nup" && g.updateVersion > 0) Badge(
                    if (g.indexed) "Indexed" else "Not indexed · needs base",
                    if (g.indexed) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest,
                )
            }
            when (g.compression) {
                "none" -> "Not compressed"
                "some" -> "Partly compressed"
                else -> null
            }?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary) }
            offer?.let { f ->
                Text(
                    "Found in your folders: " + listOfNotNull(f.update?.let { "update ${it.displayVersion.ifEmpty { "v${it.version}" }}" }, f.dlc.size.takeIf { it > 0 }?.let { "$it new DLC" }).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary,
                )
            }
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                if (offer != null) TextButton(onClick = { onOffer(offer) }) {
                    Text("Add " + listOfNotNull(offer.update?.let { "update ${it.displayVersion.ifEmpty { "v${it.version}" }}" }, offer.dlc.size.takeIf { it > 0 }?.let { "$it DLC" }).joinToString(" + "))
                }
                TextButton(onClick = onEdit) { Text("Edit") }
                if (g.format == "nup" && (g.compression == "none" || g.compression == "some")) TextButton(onClick = onCompress) { Text("Compress") }
            }
            Spacer(Modifier.size(0.dp))
        }
    }
}


/** A small rounded label, e.g. whether a .nup's update is indexed (updates then go in without the base file). */
@Composable
private fun Badge(text: String, color: androidx.compose.ui.graphics.Color) {
    androidx.compose.material3.Surface(color = color, shape = androidx.compose.foundation.shape.RoundedCornerShape(50)) {
        Text(text, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp))
    }
}
