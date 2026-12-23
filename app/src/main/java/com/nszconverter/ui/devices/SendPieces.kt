package com.nszconverter.ui.devices

import androidx.compose.foundation.layout.Arrangement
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
fun GamePickerDialog(onSend: (String, List<OutFile>) -> Unit, onDismiss: () -> Unit) {
    val vm: com.nszconverter.ui.library.LibraryViewModel = androidx.lifecycle.viewmodel.compose.viewModel()
    val st by vm.state.collectAsState()
    LaunchedEffect(Unit) { if (st.games.isEmpty()) vm.load() }
    val files = remember(st.games) { st.games.flatMap { g -> g.all.map { g.name to it } } }
    var picked by remember { mutableStateOf(setOf<String>()) }
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        androidx.compose.material3.Surface(Modifier.fillMaxWidth(0.94f).fillMaxHeight(0.9f), shape = MaterialTheme.shapes.extraLarge) {
            GamePickerContent(st.loading, files, picked, { p -> picked = if (p in picked) picked - p else picked + p }, onDismiss, onSend)
        }
    }
}

/** The picker's content, apart from where its games come from (also drawn by the screenshot test). */
@Composable
fun GamePickerContent(loading: Boolean, files: List<Pair<String, com.nszconverter.ui.library.LibGame>>, picked: Set<String>,
                      onToggle: (String) -> Unit, onDismiss: () -> Unit, onSend: (String, List<OutFile>) -> Unit) {
            Column(Modifier.padding(16.dp)) {
                Text(stringResource(R.string.link_pick_games), style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(8.dp))
                Box(Modifier.weight(1f)) {
                    when {
                        loading && files.isEmpty() -> Text(stringResource(R.string.link_loading_library))
                        files.isEmpty() -> Text(stringResource(R.string.link_library_empty))
                        else -> androidx.compose.foundation.lazy.grid.LazyVerticalGrid(androidx.compose.foundation.lazy.grid.GridCells.Adaptive(132.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(files.size, key = { files[it].second.path }) { i ->
                                val (name, f) = files[i]
                                val on = f.path in picked
                                Column(Modifier.handheldClickable(MaterialTheme.shapes.medium) { onToggle(f.path) }.padding(4.dp)) {
                                    Box {
                                        com.nszconverter.nup.GameIcon(f.path, size = 124.dp, game = f.appId)
                                        if (on) Box(Modifier.size(124.dp).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.35f), MaterialTheme.shapes.medium))
                                        Checkbox(checked = on, onCheckedChange = null, modifier = Modifier.align(Alignment.TopEnd))
                                    }
                                    Text(name, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    Text(listOfNotNull(".${f.format}", f.update.takeIf { it.isNotEmpty() }, if (f.dlc > 0) "${f.dlc} DLC" else null, f.size.humanBytes()).joinToString(" · "),
                                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss) { Text(stringResource(R.string.link_cancel)) }
                    val chosen = files.filter { it.second.path in picked }
                    androidx.compose.material3.Button(enabled = chosen.isNotEmpty(), onClick = {
                        val out = chosen.map { (_, f) -> com.nszconverter.link.outFileOf(f.path, f.format, f.appId) }
                        onSend(if (chosen.size == 1) chosen[0].first else LocalLabel.games(chosen.size), out)
                    }) { Text(stringResource(R.string.link_send_n, chosen.size, chosen.sumOf { it.second.size }.humanBytes())) }
                }
            }
}

private object LocalLabel {
    fun games(n: Int) = com.nszconverter.util.Tr.s(R.string.link_n_games, n)
}
