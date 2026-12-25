package com.nszconverter.ui.devices

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material.icons.outlined.Search
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nszconverter.R
import com.nszconverter.link.Link
import com.nszconverter.link.OutFile
import com.nszconverter.ui.theme.handheldClickable
import com.nszconverter.util.humanBytes

/**
 * "Send to…": the paired devices, each marked when it's on this network (devices are looked for while this is open).
 * Picking one starts the transfer; it then shows on the Devices screen and in a notification.
 */
@Composable
fun SendToDeviceDialog(label: String, files: List<OutFile>, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    DisposableEffect(Unit) { Link.init(ctx); Link.start(); onDispose { Link.stop() } }
    val peers by Link.peers.collectAsState()
    val nearby by Link.nearby.collectAsState()
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.link_send_to)) },
        text = { Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("$label · ${files.sumOf { it.size }.humanBytes()}", style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (peers.isEmpty()) Text(stringResource(R.string.link_send_none_paired), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            peers.forEach { p ->
                val online = nearby.any { it.id == p.id }
                OutlinedButton(onClick = { Link.send(p.id, label, files); onDismiss() }, enabled = online, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.fillMaxWidth()) {
                        Text(p.name)
                        Text(if (online) stringResource(R.string.link_online) else stringResource(R.string.link_not_seen), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        } },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.link_cancel)) } })
}

/** The Library's games as artwork tiles to tick and send (every file of each game: .nup, .nsz, game files). */
@Composable
fun GamePickerDialog(peerId: String, peerName: String, onSend: (String, List<OutFile>) -> Unit, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val vm: com.nszconverter.ui.library.LibraryViewModel = androidx.lifecycle.viewmodel.compose.viewModel()
    val st by vm.state.collectAsState()
    LaunchedEffect(Unit) { if (st.games.isEmpty()) vm.load() }
    // the other device's games (as of its last Library scan), to mark or hide what it already has
    var theirs by remember { mutableStateOf<Map<String, com.nszconverter.link.GameCompare.Entry>?>(null) }
    var theirsNote by remember { mutableStateOf<String?>(com.nszconverter.util.Tr.s(R.string.link_there_reading, peerName)) }
    LaunchedEffect(peerId) {
        runCatching { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.nszconverter.link.GameCompare.theirs(peerId) } }
            .onSuccess { (list, at) ->
                theirs = list.associateBy { it.app }
                theirsNote = com.nszconverter.util.Tr.s(R.string.cmp_as_of, peerName,
                    java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT).format(java.util.Date(at)))
            }
            .onFailure { e ->
                theirsNote = when (e.message) {
                    "no-library" -> com.nszconverter.util.Tr.s(R.string.cmp_no_library, peerName)
                    "old-version" -> com.nszconverter.util.Tr.s(R.string.cmp_old_version, peerName)
                    else -> com.nszconverter.util.Tr.s(R.string.cmp_failed, peerName, e.message ?: e.javaClass.simpleName)
                }
            }
    }
    val prefs = remember { ctx.getSharedPreferences("settings", android.content.Context.MODE_PRIVATE) }
    var hide by remember { mutableStateOf(prefs.getBoolean("send_hide_there", true)) }
    var hideOlder by remember { mutableStateOf(prefs.getBoolean("send_hide_older", true)) }
    var query by remember { mutableStateOf("") }
    var chosen by remember { mutableStateOf(mapOf<String, String>()) }
    var picked by remember { mutableStateOf(setOf<String>()) }
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        androidx.compose.material3.Surface(Modifier.fillMaxWidth(0.94f).fillMaxHeight(0.9f), shape = MaterialTheme.shapes.extraLarge) {
            GamePickerContent(
                loading = st.loading, games = st.games, peerName = peerName, theirs = theirs, theirsNote = theirsNote,
                hide = hide, onHide = { hide = it; prefs.edit().putBoolean("send_hide_there", it).apply() },
                hideOlder = hideOlder, onHideOlder = { hideOlder = it; prefs.edit().putBoolean("send_hide_older", it).apply() },
                query = query, onQuery = { query = it },
                chosen = chosen, onChoose = { g, f -> chosen = chosen + (g to f); picked = picked + g },
                picked = picked, onPicked = { picked = it }, onDismiss = onDismiss, onSend = onSend,
            )
        }
    }
}

private val FORMAT_ORDER = listOf("nup", "nsz", "nsp", "xci")

/** The file sent for a game unless another is chosen: the one with the newest update; of those, the .nup, else .nsz, else the game file. */
fun defaultSendFile(g: com.nszconverter.ui.library.LibGame) =
    g.all.sortedWith(compareBy({ -it.updateVersion }, { FORMAT_ORDER.indexOf(it.format).let { i -> if (i < 0) 9 else i } })).first()

/** The other device already has this game with the same or a newer update, in any format (it can convert there). */
fun alreadyThere(f: com.nszconverter.ui.library.LibGame, t: com.nszconverter.link.GameCompare.Entry?) =
    t != null && t.version >= f.updateVersion

/** The picker's content, apart from where its games come from (also drawn by the screenshot test). One tile per game. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun GamePickerContent(
    loading: Boolean, games: List<com.nszconverter.ui.library.LibGame>, peerName: String,
    theirs: Map<String, com.nszconverter.link.GameCompare.Entry>?, theirsNote: String?,
    hide: Boolean, onHide: (Boolean) -> Unit, hideOlder: Boolean, onHideOlder: (Boolean) -> Unit,
    query: String, onQuery: (String) -> Unit,
    chosen: Map<String, String>, onChoose: (String, String) -> Unit,
    picked: Set<String>, onPicked: (Set<String>) -> Unit,
    onDismiss: () -> Unit, onSend: (String, List<OutFile>) -> Unit,
) {
    fun fileOf(g: com.nszconverter.ui.library.LibGame) = g.all.firstOrNull { it.path == chosen[g.path] } ?: defaultSendFile(g)
    fun thereOf(g: com.nszconverter.ui.library.LibGame) = theirs?.get(g.appId.lowercase())
    val sorted = remember(games) { games.sortedBy { it.name.lowercase() } }
    // hidden: the other device has the game with the same or a newer update, or (second switch) with an older one
    fun hides(g: com.nszconverter.ui.library.LibGame) = thereOf(g)?.let { alreadyThere(fileOf(g), it) || hideOlder } == true
    val hiddenN = sorted.count { it.path !in picked && hides(it) }
    val shown = sorted.filter { g ->
        (query.isBlank() || g.name.contains(query.trim(), ignoreCase = true)) &&
            !(hide && g.path !in picked && hides(g))
    }
    Column(Modifier.padding(16.dp)) {
        Text(stringResource(R.string.link_send_games_to, peerName), style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(8.dp))
        @Composable fun Controls() = Column {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                androidx.compose.material3.OutlinedTextField(query, onQuery, Modifier.weight(1f), singleLine = true,
                    placeholder = { Text(stringResource(R.string.ui_search)) },
                    leadingIcon = { androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Outlined.Search, null) })
                val allOn = shown.isNotEmpty() && shown.all { it.path in picked }
                TextButton(enabled = shown.isNotEmpty(), onClick = { onPicked(if (allOn) picked - shown.map { it.path }.toSet() else picked + shown.map { it.path }) }) {
                    Text(stringResource(if (allOn) R.string.link_select_none else R.string.link_select_all))
                }
            }
            if (theirs != null) Row(Modifier.fillMaxWidth().handheldClickable(MaterialTheme.shapes.small) { onHide(!hide) }.padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.link_hide_there, peerName, hiddenN), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                androidx.compose.material3.Switch(hide, onCheckedChange = null)
            }
            if (theirs != null && hide) Row(Modifier.fillMaxWidth().handheldClickable(MaterialTheme.shapes.small) { onHideOlder(!hideOlder) }
                .padding(start = 16.dp, top = 2.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.link_hide_older, peerName), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                androidx.compose.material3.Switch(hideOlder, onCheckedChange = null)
            }
            theirsNote?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Box(Modifier.weight(1f)) {
            when {
                loading && games.isEmpty() -> Text(stringResource(R.string.link_loading_library))
                games.isEmpty() -> Text(stringResource(R.string.link_library_empty))
                shown.isEmpty() -> Column { Controls()
                    Text(stringResource(if (query.isNotBlank()) R.string.link_none_match else R.string.link_all_there, peerName),
                        color = MaterialTheme.colorScheme.onSurfaceVariant) }
                else -> androidx.compose.foundation.lazy.grid.LazyVerticalGrid(androidx.compose.foundation.lazy.grid.GridCells.Adaptive(116.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    item(key = "controls", span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) { Controls() }
                    items(shown.size, key = { shown[it].path }) { i ->
                        val g = shown[i]
                        val f = fileOf(g)
                        val there = thereOf(g)
                        val on = g.path in picked
                        Column(Modifier.handheldClickable(MaterialTheme.shapes.medium) { onPicked(if (on) picked - g.path else picked + g.path) }.padding(4.dp)) {
                            androidx.compose.foundation.layout.BoxWithConstraints {
                                val side = maxWidth
                                com.nszconverter.nup.GameIcon(f.path, size = side, game = g.appId)
                                if (on) Box(Modifier.size(side).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.25f), androidx.compose.foundation.shape.RoundedCornerShape(side / 5)))
                                Checkbox(checked = on, onCheckedChange = null, modifier = Modifier.align(Alignment.TopEnd))
                            }
                            Text(g.name, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            // more than one file: which one goes
                            if (g.all.size > 1) androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier.padding(vertical = 2.dp)) {
                                g.all.forEach { o ->
                                    val sel = o.path == f.path
                                    val dup = g.all.count { it.format == o.format } > 1
                                    Text(".${o.format}" + if (dup) " " + o.update.ifEmpty { o.size.humanBytes() } else "",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (sel) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.background(if (sel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.shapes.small)
                                            .handheldClickable(MaterialTheme.shapes.small) { onChoose(g.path, o.path) }.padding(horizontal = 6.dp, vertical = 2.dp))
                                }
                            }
                            Text(listOfNotNull(if (g.all.size > 1) null else ".${f.format}", f.update.takeIf { it.isNotEmpty() },
                                if (f.dlc > 0) "${f.dlc} DLC" else null, f.size.humanBytes()).joinToString(" · "),
                                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                            if (there != null) Text(when {
                                alreadyThere(f, there) -> stringResource(R.string.link_there_has, peerName)
                                there.update.isEmpty() -> stringResource(R.string.link_there_no_update, peerName)
                                else -> stringResource(R.string.link_there_older, peerName, there.update)
                            }, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary, maxLines = 2)
                        }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.link_cancel)) }
            val chosenGames = sorted.filter { it.path in picked }
            val files = chosenGames.map { fileOf(it) }
            androidx.compose.material3.Button(enabled = files.isNotEmpty(), onClick = {
                val out = chosenGames.zip(files).map { (g, f) -> com.nszconverter.link.outFileOf(f.path, f.format, g.appId) }
                onSend(if (chosenGames.size == 1) chosenGames[0].name else LocalLabel.games(chosenGames.size), out)
            }) { Text(stringResource(R.string.link_send_n, files.size, files.sumOf { it.size }.humanBytes())) }
        }
    }
}

private object LocalLabel {
    fun games(n: Int) = com.nszconverter.util.Tr.s(R.string.link_n_games, n)
}
