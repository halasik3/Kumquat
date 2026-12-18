package com.nszconverter.ui.devices

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nszconverter.R
import com.nszconverter.link.Link
import com.nszconverter.link.IndexSync
import com.nszconverter.util.GlobalFolders
import com.nszconverter.util.humanBytes
import java.io.File

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun DevicesScreen(padding: PaddingValues, onBack: () -> Unit) {
    val ctx = LocalContext.current
    DisposableEffect(Unit) { Link.init(ctx); Link.start(); onDispose { Link.stop() } }
    val nearby by Link.nearby.collectAsState()
    val peers by Link.peers.collectAsState()
    val pairAsk by Link.pairAsk.collectAsState()
    val offerAsk by Link.offerAsk.collectAsState()
    val transfers by Link.transfers.collectAsState()
    val log by Link.log.collectAsState()
    val listening by Link.listening.collectAsState()
    var sendTo by remember { mutableStateOf<String?>(null) }
    var pickGamesFor by remember { mutableStateOf<String?>(null) }
    var name by remember { mutableStateOf(Link.myName()) }
    var address by remember { mutableStateOf("") }
    val synced = remember { mutableStateOf(setOf<String>()) }

    // indexes: once per visit, with each paired device that shows up (they only ever add)
    LaunchedEffect(nearby, peers) {
        if (!com.nszconverter.util.Opts.indexAuto) return@LaunchedEffect
        nearby.filter { n -> peers.any { it.id == n.id } && n.id !in synced.value && Link.myId() < n.id }.forEach { n ->
            synced.value = synced.value + n.id
            Link.runAsync {
                runCatching { IndexSync.run(ctx, n.id) }
                    .onSuccess { (got, sent) -> if (got > 0 || sent > 0) Link.log(ctx.getString(R.string.link_index_synced, n.name, got, sent)) }
                    .onFailure { Link.log(ctx.getString(R.string.link_index_failed, n.name, it.message ?: "")) }
            }
        }
    }

    val pickFiles = rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        val id = sendTo ?: return@rememberLauncherForActivityResult
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        val files = Link.filesOfUris(ctx, uris)
        Link.send(id, if (files.size == 1) files[0].path else ctx.getString(R.string.link_n_files, files.size), files)
    }
    val pickFolder = rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()) { uri ->
        val id = sendTo ?: return@rememberLauncherForActivityResult
        uri ?: return@rememberLauncherForActivityResult
        val files = Link.filesOfTree(ctx, uri)
        if (files.isEmpty()) { Link.log(ctx.getString(R.string.link_folder_empty)); return@rememberLauncherForActivityResult }
        Link.send(id, files[0].path.substringBefore('/'), files)
    }
    val pickDest = rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()) { uri ->
        val ask = Link.offerAsk.value ?: return@rememberLauncherForActivityResult
        val path = uri?.let { GlobalFolders.treeToPath(it) }
        if (path != null) ask.answer.complete(path)
    }

    Column(Modifier.fillMaxSize().padding(padding)) {
        TopAppBar(title = { Text(stringResource(R.string.link_title)) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null) } })
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(stringResource(R.string.link_guide), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.link_this_device)) }, singleLine = true,
                            modifier = Modifier.fillMaxWidth(), trailingIcon = { TextButton(onClick = { Link.setMyName(name) }, enabled = name.trim() != Link.myName()) { Text(stringResource(R.string.link_save)) } })
                        Text(listening?.let { stringResource(R.string.link_address_1_s, it) } ?: stringResource(R.string.link_starting),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (!GlobalFolders.allFilesAccess()) Text(stringResource(R.string.link_need_all_files), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        val o = com.nszconverter.util.Opts
                        com.nszconverter.ui.settings.Choice(stringResource(R.string.opt_receive), listOf("ask" to stringResource(R.string.opt_receive_ask), "bygame" to stringResource(R.string.opt_receive_bygame)),
                            o.receive, o::useReceive, if (o.receive == "bygame") stringResource(R.string.opt_receive_bygame_note) else null)
                        com.nszconverter.ui.settings.Choice(stringResource(R.string.opt_exists), listOf("both" to stringResource(R.string.opt_exists_both), "replace" to stringResource(R.string.opt_exists_replace), "skip" to stringResource(R.string.opt_exists_skip)),
                            o.onExists, o::useOnExists)
                        com.nszconverter.ui.settings.Choice(stringResource(R.string.opt_index_sync), listOf(true to stringResource(R.string.opt_index_auto), false to stringResource(R.string.opt_index_manual)),
                            o.indexAuto, o::useIndexAuto)
                    }
                }
            }
            item { Text(stringResource(R.string.link_paired), style = MaterialTheme.typography.titleSmall) }
            if (peers.isEmpty()) item { Text(stringResource(R.string.link_none_paired), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            items(peers, key = { "p" + it.id }) { p ->
                val online = nearby.any { it.id == p.id }
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(p.name, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                            Text(if (online) stringResource(R.string.link_online) else stringResource(R.string.link_not_seen), style = MaterialTheme.typography.labelSmall,
                                color = if (online) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            androidx.compose.material3.Button(onClick = { pickGamesFor = p.id }) { Text(stringResource(R.string.link_send_games)) }
                            OutlinedButton(onClick = { sendTo = p.id; pickFiles.launch(arrayOf("*/*")) }) { Text(stringResource(R.string.link_send_other)) }
                            OutlinedButton(onClick = { sendTo = p.id; pickFolder.launch(null) }) { Text(stringResource(R.string.link_send_folder)) }
                            OutlinedButton(onClick = {
                                Link.runAsync {
                                    runCatching { IndexSync.run(ctx, p.id) }
                                        .onSuccess { (got, sent) -> Link.log(ctx.getString(R.string.link_index_synced, p.name, got, sent)) }
                                        .onFailure { Link.log(ctx.getString(R.string.link_index_failed, p.name, it.message ?: "")) }
                                }
                            }) { Text(stringResource(R.string.link_sync_indexes)) }
                            TextButton(onClick = { Link.forget(p.id) }) { Text(stringResource(R.string.link_forget)) }
                        }
                    }
                }
            }
            val unpaired = nearby.filter { n -> peers.none { it.id == n.id } }
            item { Text(stringResource(R.string.link_nearby), style = MaterialTheme.typography.titleSmall) }
            if (unpaired.isEmpty() && peers.none { p -> nearby.any { it.id == p.id } }) item { Text(stringResource(R.string.link_none_nearby), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            items(unpaired, key = { "n" + it.id }) { n ->
                Card(Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(n.name, style = MaterialTheme.typography.titleSmall)
                            Text("${n.host}:${n.port}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        OutlinedButton(onClick = { Link.pair(n.host, n.port) }) { Text(stringResource(R.string.link_pair)) }
                    }
                }
            }
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(address, { address = it }, label = { Text(stringResource(R.string.link_by_address)) }, singleLine = true,
                        placeholder = { Text("192.168.1.20:${Link.PORT}") }, modifier = Modifier.weight(1f))
                    TextButton(onClick = {
                        val h = address.trim().substringBefore(':'); val port = address.trim().substringAfter(':', "").toIntOrNull() ?: Link.PORT
                        if (h.isNotEmpty()) Link.pair(h, port)
                    }) { Text(stringResource(R.string.link_pair)) }
                }
            }
            if (transfers.isNotEmpty()) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.link_transfers), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                        TextButton(onClick = Link::clearFinished) { Text(stringResource(R.string.link_clear_finished)) }
                    }
                }
                items(transfers.reversed(), key = { it.key }) { t ->
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text((if (t.sending) "→ " else "← ") + t.peer + ": " + t.label, style = MaterialTheme.typography.titleSmall)
                            if (t.state == "running") {
                                LinearProgressIndicator(progress = { if (t.total > 0) t.done.toFloat() / t.total else 0f }, modifier = Modifier.fillMaxWidth())
                                Text("${t.done.humanBytes()} / ${t.total.humanBytes()}" + (if (t.speed > 0) " · ${t.speed.humanBytes()}/s" else ""), style = MaterialTheme.typography.bodySmall)
                            } else Text(when (t.state) {
                                "waiting" -> stringResource(R.string.link_waiting)
                                "done" -> stringResource(R.string.link_done_1_s, t.note)
                                "declined" -> stringResource(R.string.link_declined_1_s, t.note)
                                else -> stringResource(R.string.link_failed_1_s, t.note)
                            }, style = MaterialTheme.typography.bodySmall,
                                color = if (t.state == "failed") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            if (log.isNotEmpty()) {
                item { Text(stringResource(R.string.link_log), style = MaterialTheme.typography.titleSmall) }
                items(log.reversed().take(30)) { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }

    pickGamesFor?.let { id ->
        GamePickerDialog(onSend = { label, files -> Link.send(id, label, files); pickGamesFor = null }, onDismiss = { pickGamesFor = null })
    }

    pairAsk?.let { a ->
        AlertDialog(onDismissRequest = { a.answer.complete(false) },
            title = { Text(stringResource(R.string.link_pair_with_1_s, a.name)) },
            text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(a.code, style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
                Text(stringResource(R.string.link_pair_check_1_s, a.name), style = MaterialTheme.typography.bodyMedium)
            } },
            confirmButton = { TextButton(onClick = { a.answer.complete(true) }) { Text(stringResource(R.string.link_codes_match)) } },
            dismissButton = { TextButton(onClick = { a.answer.complete(false) }) { Text(stringResource(R.string.link_cancel)) } })
    }

    offerAsk?.let { a ->
        val downloads = Link.downloads()
        val choices = listOfNotNull(
            GlobalFolders.switch1(ctx)?.let { stringResource(R.string.link_to_switch1) to it },
            GlobalFolders.switch2(ctx)?.let { stringResource(R.string.link_to_switch2) to it },
            GlobalFolders.eden(ctx)?.let { stringResource(R.string.link_to_eden) to it },
            GlobalFolders.extract(ctx)?.let { stringResource(R.string.link_to_extract) to it },
            stringResource(R.string.link_to_downloads) to downloads,
        )
        AlertDialog(onDismissRequest = {},
            title = { Text(stringResource(R.string.link_offer_1_s, a.peerName)) },
            text = { Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("${a.label} · ${a.count} · ${a.total.humanBytes()}", style = MaterialTheme.typography.bodyMedium)
                Text(stringResource(R.string.link_save_to), style = MaterialTheme.typography.labelLarge)
                // game files: each into its own game folder here
                if (a.kinds.isNotEmpty()) {
                    val names = mapOf("switch1" to stringResource(R.string.link_kind_switch1), "switch2" to stringResource(R.string.link_kind_switch2), "eden" to stringResource(R.string.link_kind_eden))
                    androidx.compose.material3.Button(onClick = { a.answer.complete(Link.BY_GAME) }, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.link_by_game))
                            a.kinds.forEach { k -> Text("${names[k] ?: k} → ${Link.gameFolder(k)}", style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) }
                        }
                    }
                }
                choices.forEach { (label, path) ->
                    OutlinedButton(onClick = { a.answer.complete(path) }, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.fillMaxWidth()) {
                            Text(label)
                            Text(path, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                        }
                    }
                }
                OutlinedButton(onClick = { pickDest.launch(null) }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.link_to_other)) }
            } },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { a.answer.complete(null) }) { Text(stringResource(R.string.link_decline)) } })
    }
}
