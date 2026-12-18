package com.nszconverter.ui.devices

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.SportsEsports
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nszconverter.R
import com.nszconverter.link.IndexSync
import com.nszconverter.link.Link
import com.nszconverter.link.Peer
import com.nszconverter.link.Transfer
import com.nszconverter.util.GlobalFolders
import com.nszconverter.util.humanBytes
import com.nszconverter.util.durationText

@Composable
private fun okColor(): Color = if (MaterialTheme.colorScheme.background.luminance() < 0.5f) com.nszconverter.ui.theme.LeafCyan else com.nszconverter.ui.theme.LeafCyanDeep

/**
 * Devices: this device, the paired ones (online or not, what to send them), Kumquats nearby to pair, transfers with their games'
 * artwork, and the receiving options. Listens and looks for devices only while open (or a transfer runs).
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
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
    val synced = remember { mutableStateOf(setOf<String>()) }
    var optionsOpen by rememberSaveable { mutableStateOf(false) }
    var logOpen by rememberSaveable { mutableStateOf(false) }
    var byAddress by rememberSaveable { mutableStateOf(false) }

    // indexes: once per visit, with each paired device that shows up (they only ever add); one side starts it
    LaunchedEffect(nearby, peers) {
        if (!com.nszconverter.util.Opts.indexAuto) return@LaunchedEffect
        nearby.filter { n -> peers.any { it.id == n.id } && n.id !in synced.value && Link.myId() < n.id }.forEach { n ->
            synced.value = synced.value + n.id
            syncIndexes(ctx, n.id, n.name)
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
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item { ThisDevice(listening) }

            // ---- transfers first while anything is moving
            val active = transfers.filter { it.state == "running" || it.state == "waiting" }
            if (active.isNotEmpty()) {
                item { SectionTitle(stringResource(R.string.link_transfers)) }
                items(active.reversed(), key = { it.key }) { TransferCard(it) }
            }

            // ---- paired devices
            item { SectionTitle(stringResource(R.string.link_paired)) }
            if (peers.isEmpty()) item { Hint(stringResource(R.string.link_none_paired)) }
            items(peers, key = { "p" + it.id }) { p ->
                PeerCard(p, online = nearby.any { it.id == p.id },
                    onGames = { pickGamesFor = p.id },
                    onFiles = { sendTo = p.id; pickFiles.launch(arrayOf("*/*")) },
                    onFolder = { sendTo = p.id; pickFolder.launch(null) },
                    onIndexes = { syncIndexes(ctx, p.id, p.name) },
                    onForget = { Link.forget(p.id) })
            }

            // ---- nearby, not paired yet
            val unpaired = nearby.filter { n -> peers.none { it.id == n.id } }
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SectionTitle(stringResource(R.string.link_nearby), Modifier.weight(1f))
                    TextButton(onClick = { byAddress = !byAddress }) { Text(stringResource(R.string.link_by_address)) }
                }
            }
            if (unpaired.isEmpty() && peers.none { p -> nearby.any { it.id == p.id } }) item { Searching() }
            items(unpaired, key = { "n" + it.id }) { n ->
                Card(Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        DeviceBadge(Icons.Outlined.SportsEsports, online = true)
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(n.name, style = MaterialTheme.typography.titleMedium)
                            Text(stringResource(R.string.link_not_paired), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Button(onClick = { Link.pair(n.host, n.port) }) { Text(stringResource(R.string.link_pair)) }
                    }
                }
            }
            if (byAddress) item {
                var address by remember { mutableStateOf("") }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(address, { address = it }, label = { Text(stringResource(R.string.link_by_address)) }, singleLine = true,
                        placeholder = { Text("192.168.1.20:${Link.PORT}") }, modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(8.dp))
                    Button(onClick = {
                        val h = address.trim().substringBefore(':'); val port = address.trim().substringAfter(':', "").toIntOrNull() ?: Link.PORT
                        if (h.isNotEmpty()) Link.pair(h, port)
                    }) { Text(stringResource(R.string.link_pair)) }
                }
            }

            // ---- finished transfers
            val finished = transfers.filter { it.state != "running" && it.state != "waiting" }
            if (finished.isNotEmpty()) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SectionTitle(stringResource(R.string.link_recent), Modifier.weight(1f))
                        TextButton(onClick = Link::clearFinished) { Text(stringResource(R.string.link_clear_finished)) }
                    }
                }
                items(finished.reversed(), key = { it.key }) { TransferCard(it) }
            }

            // ---- receiving options, folded
            item {
                Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                    Column(Modifier.padding(16.dp)) {
                        Fold(stringResource(R.string.link_options), optionsOpen) { optionsOpen = !optionsOpen }
                        AnimatedVisibility(optionsOpen) {
                            Column {
                                val o = com.nszconverter.util.Opts
                                if (!GlobalFolders.allFilesAccess()) Text(stringResource(R.string.link_need_all_files), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                                com.nszconverter.ui.settings.Choice(stringResource(R.string.opt_receive), listOf("ask" to stringResource(R.string.opt_receive_ask), "bygame" to stringResource(R.string.opt_receive_bygame)),
                                    o.receive, o::useReceive, if (o.receive == "bygame") stringResource(R.string.opt_receive_bygame_note) else null)
                                com.nszconverter.ui.settings.Choice(stringResource(R.string.opt_exists), listOf("both" to stringResource(R.string.opt_exists_both), "replace" to stringResource(R.string.opt_exists_replace), "skip" to stringResource(R.string.opt_exists_skip)),
                                    o.onExists, o::useOnExists)
                                com.nszconverter.ui.settings.Choice(stringResource(R.string.opt_index_sync), listOf(true to stringResource(R.string.opt_index_auto), false to stringResource(R.string.opt_index_manual)),
                                    o.indexAuto, o::useIndexAuto)
                            }
                        }
                    }
                }
            }

            // ---- what happened, folded to its last line
            if (log.isNotEmpty()) item {
                Column {
                    Fold(stringResource(R.string.link_log) + " (${log.size})", logOpen) { logOpen = !logOpen }
                    (if (logOpen) log.reversed().take(40) else log.takeLast(1)).forEach {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }

    pickGamesFor?.let { id -> GamePickerDialog(onSend = { label, files -> Link.send(id, label, files); pickGamesFor = null }, onDismiss = { pickGamesFor = null }) }

    pairAsk?.let { a ->
        AlertDialog(onDismissRequest = { a.answer.complete(false) },
            icon = { Icon(Icons.Outlined.Lock, null) },
            title = { Text(stringResource(R.string.link_pair_with_1_s, a.name)) },
            text = { Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                Text(a.code, fontSize = 40.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, letterSpacing = 6.sp,
                    color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(vertical = 12.dp))
                Text(stringResource(R.string.link_pair_check_1_s, a.name), style = MaterialTheme.typography.bodyMedium)
            } },
            confirmButton = { Button(onClick = { a.answer.complete(true) }) { Text(stringResource(R.string.link_codes_match)) } },
            dismissButton = { TextButton(onClick = { a.answer.complete(false) }) { Text(stringResource(R.string.link_cancel)) } })
    }

    offerAsk?.let { a ->
        val choices = listOfNotNull(
            GlobalFolders.switch1(ctx)?.let { stringResource(R.string.link_to_switch1) to it },
            GlobalFolders.switch2(ctx)?.let { stringResource(R.string.link_to_switch2) to it },
            GlobalFolders.eden(ctx)?.let { stringResource(R.string.link_to_eden) to it },
            GlobalFolders.extract(ctx)?.let { stringResource(R.string.link_to_extract) to it },
            stringResource(R.string.link_to_downloads) to Link.downloads(),
        )
        AlertDialog(onDismissRequest = {},
            icon = { Icon(Icons.Outlined.ArrowDownward, null) },
            title = { Text(stringResource(R.string.link_offer_1_s, a.peerName)) },
            text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(a.label, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(stringResource(R.string.link_offer_size, a.count, a.total.humanBytes()), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(stringResource(R.string.link_save_to), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 4.dp))
                if (a.kinds.isNotEmpty()) {
                    val names = mapOf("switch1" to stringResource(R.string.link_kind_switch1), "switch2" to stringResource(R.string.link_kind_switch2), "eden" to stringResource(R.string.link_kind_eden))
                    Button(onClick = { a.answer.complete(Link.BY_GAME) }, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.link_by_game))
                            a.kinds.forEach { k -> Text("${names[k] ?: k} → ${Link.gameFolder(k)}", style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        }
                    }
                }
                choices.forEach { (label, path) ->
                    OutlinedButton(onClick = { a.answer.complete(path) }, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.fillMaxWidth()) {
                            Text(label)
                            Text(path, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                TextButton(onClick = { pickDest.launch(null) }) { Text(stringResource(R.string.link_to_other)) }
            } },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { a.answer.complete(null) }) { Text(stringResource(R.string.link_decline)) } })
    }
}

private fun syncIndexes(ctx: android.content.Context, id: String, name: String) = Link.runAsync {
    runCatching { IndexSync.run(ctx, id) }
        .onSuccess { (got, sent) -> if (got > 0 || sent > 0) Link.log(ctx.getString(R.string.link_index_synced, name, got, sent)) }
        .onFailure { Link.log(ctx.getString(R.string.link_index_failed, name, it.message ?: "")) }
}

@Composable
private fun SectionTitle(text: String, modifier: Modifier = Modifier) =
    Text(text, style = MaterialTheme.typography.titleMedium, modifier = modifier.padding(top = 4.dp))

@Composable
private fun Hint(text: String) = Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun Fold(title: String, open: Boolean, onToggle: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        IconButton(onClick = onToggle) { Icon(if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null) }
    }
}

/** A device's round badge, with a dot: cyan when it's on this network. */
@Composable
private fun DeviceBadge(icon: ImageVector, online: Boolean, size: Int = 52) {
    Box {
        Box(Modifier.size(size.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size((size * 0.52f).dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
        }
        Box(Modifier.align(Alignment.BottomEnd).size(14.dp).background(MaterialTheme.colorScheme.surface, CircleShape).padding(2.dp)
            .background(if (online) okColor() else MaterialTheme.colorScheme.outline, CircleShape))
    }
}

/** This device: its name (editable), that it's visible, its address, and that only paired devices get in. */
@Composable
private fun ThisDevice(listening: String?) {
    var editing by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf(Link.myName()) }
    val pulse = rememberInfiniteTransition(label = "visible")
    val s by pulse.animateFloat(1f, 1.18f, infiniteRepeatable(tween(1400), RepeatMode.Reverse), label = "s")
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Row(Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(contentAlignment = Alignment.Center) {
                if (listening != null) Box(Modifier.size(64.dp).scale(s).border(2.dp, okColor().copy(alpha = 0.5f), CircleShape))
                Box(Modifier.size(64.dp).background(MaterialTheme.colorScheme.primary, CircleShape), contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.PhoneAndroid, null, Modifier.size(32.dp), tint = MaterialTheme.colorScheme.onPrimary)
                }
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                if (editing) Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(name, { name = it }, singleLine = true, modifier = Modifier.weight(1f), label = { Text(stringResource(R.string.link_this_device)) })
                    IconButton(onClick = { Link.setMyName(name); name = Link.myName(); editing = false }) { Icon(Icons.Outlined.Check, stringResource(R.string.link_save)) }
                    IconButton(onClick = { name = Link.myName(); editing = false }) { Icon(Icons.Outlined.Close, stringResource(R.string.link_cancel)) }
                } else Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(Link.myName(), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    IconButton(onClick = { editing = true }) { Icon(Icons.Outlined.Edit, stringResource(R.string.link_this_device), Modifier.size(18.dp)) }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Wifi, null, Modifier.size(16.dp), tint = if (listening != null) okColor() else MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.width(6.dp))
                    Text(if (listening != null) stringResource(R.string.link_visible_1_s, listening) else stringResource(R.string.link_starting),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Lock, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.link_encrypted), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

/** A paired device: online or not, and what to send it (games first). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PeerCard(p: Peer, online: Boolean, onGames: () -> Unit, onFiles: () -> Unit, onFolder: () -> Unit, onIndexes: () -> Unit, onForget: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                DeviceBadge(Icons.Outlined.SportsEsports, online)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(p.name, style = MaterialTheme.typography.titleMedium)
                    Text(if (online) stringResource(R.string.link_online) else stringResource(R.string.link_not_seen), style = MaterialTheme.typography.bodySmall,
                        color = if (online) okColor() else MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, null) }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.link_sync_indexes)) }, onClick = { menu = false; onIndexes() }, enabled = online)
                        DropdownMenuItem(text = { Text(stringResource(R.string.link_forget)) }, onClick = { menu = false; onForget() })
                    }
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onGames, enabled = online) {
                    Icon(Icons.Outlined.SportsEsports, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.link_send_games))
                }
                FilledTonalButton(onClick = onFiles, enabled = online) {
                    Icon(Icons.Outlined.InsertDriveFile, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.link_send_other))
                }
                FilledTonalButton(onClick = onFolder, enabled = online) {
                    Icon(Icons.Outlined.Folder, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.link_send_folder))
                }
            }
        }
    }
}

/** Looking for other Kumquats: a small pulse while nothing is found. */
@Composable
private fun Searching() {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        Spacer(Modifier.width(12.dp))
        Hint(stringResource(R.string.link_none_nearby))
    }
}

/** A transfer: the game's artwork (or the direction), progress with speed and time left, or how it ended. */
@Composable
private fun TransferCard(t: Transfer) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            if (t.art.isNotEmpty() || t.game.isNotEmpty()) com.nszconverter.nup.GameIcon(t.art.ifEmpty { null }, size = 56.dp, game = t.game.ifEmpty { null })
            else Box(Modifier.size(56.dp).background(MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.shapes.medium), contentAlignment = Alignment.Center) {
                Icon(if (t.sending) Icons.Outlined.ArrowUpward else Icons.Outlined.ArrowDownward, null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(t.label, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text((if (t.sending) "→ " else "← ") + t.peer + (if (t.files > 1) " · ${t.files}" else ""), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                when (t.state) {
                    "running" -> {
                        val f = if (t.total > 0) t.done.toFloat() / t.total else 0f
                        LinearProgressIndicator(progress = { f }, modifier = Modifier.fillMaxWidth().height(6.dp))
                        val left = if (t.speed > 0) (t.total - t.done) / t.speed else -1
                        Text(listOfNotNull("${(f * 100).toInt()}%", "${t.done.humanBytes()} / ${t.total.humanBytes()}",
                            t.speed.takeIf { it > 0 }?.let { "${it.humanBytes()}/s" }, left.takeIf { it >= 0 }?.let { stringResource(R.string.link_left_1_s, (it * 1000).durationText()) }).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    "waiting" -> Text(stringResource(R.string.link_waiting), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    "done" -> Text("✓ " + stringResource(R.string.link_done_1_s, t.note), style = MaterialTheme.typography.bodySmall, color = okColor(), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    "declined" -> Text(stringResource(R.string.link_declined_1_s, t.note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
                    else -> Text(stringResource(R.string.link_failed_1_s, t.note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}
