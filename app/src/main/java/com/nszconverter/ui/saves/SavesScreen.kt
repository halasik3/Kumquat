package com.nszconverter.ui.saves

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nszconverter.R
import com.nszconverter.link.Link
import com.nszconverter.ui.theme.handheldClickable
import com.nszconverter.util.humanBytes

/** Kumquat's cyan for "fine", orange stays for what needs you (the main colour is orange). */
@Composable
private fun okColor(): Color = if (MaterialTheme.colorScheme.background.luminance() < 0.5f) com.nszconverter.ui.theme.LeafCyan else com.nszconverter.ui.theme.LeafCyanDeep

/** A save version's colour: copies with the same letter and colour are identical. */
@Composable
private fun letterColor(i: Int): Color = when (i % 5) {
    0 -> okColor()
    1 -> MaterialTheme.colorScheme.primary
    2 -> com.nszconverter.ui.theme.LeafRed
    3 -> Color(0xFFB388FF)
    else -> Color(0xFF7CD992)
}

/**
 * Saves: one card per game with every copy of its save — Eden and the native player on this device, and the same on each paired
 * device with Saves open. Copies with the same letter are identical; "Use this one" makes a copy the save everywhere (each replaced
 * copy backed up first). Underneath: the first sync of a game is always by hand; a save changed on one side only goes by itself
 * (Sync by itself), only while this screen is open.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SavesScreen(padding: PaddingValues, onBack: () -> Unit, vm: SavesViewModel = hiltViewModel()) =
    SavesBody(vm, Modifier.padding(padding), onBack, embedded = false)

/**
 * The Library's Sync tab: the paired devices as a compact strip on top (DevicesStrip), then the saves. With Settings › Other devices
 * on "This device only", only this device's saves.
 */
@Composable
fun SyncPane(onDevices: () -> Unit, vm: SavesViewModel = hiltViewModel()) =
    SavesBody(vm, Modifier, null, embedded = true) { com.nszconverter.ui.devices.DevicesStrip(onDevices) }

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun SavesBody(vm: SavesViewModel, outer: Modifier, onBack: (() -> Unit)?, embedded: Boolean, top: @Composable () -> Unit = {}) {
    val st by vm.state.collectAsStateWithLifecycle()
    val pickEden = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { it?.let(vm::setEden) }
    val pickNative = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { it?.let(vm::setNativeRoot) }
    LaunchedEffect(Unit) { vm.load() }
    val amber = MaterialTheme.colorScheme.tertiary
    val ctx = LocalContext.current
    // paired devices can ask for saves only while this screen is open here
    DisposableEffect(vm) {
        Link.init(ctx); Link.start(); Link.saveHost = vm
        onDispose { if (Link.saveHost === vm) Link.saveHost = null; Link.stop() }
    }
    val linked = com.nszconverter.util.Opts.linkEnabled
    val peersAll by Link.peers.collectAsStateWithLifecycle()
    val peers = if (linked) peersAll else emptyList()
    val nearby by Link.nearby.collectAsStateWithLifecycle()
    val online = nearby.map { it.id }.toSet()
    val compared = remember { mutableStateOf(setOf<String>()) }
    // a paired device with Saves open shows up: compare once per visit; each side passes on by itself what changed on it
    LaunchedEffect(nearby, peers, st.busy) {
        if (st.busy || !linked) return@LaunchedEffect
        nearby.filter { n -> peers.any { it.id == n.id } && n.id !in compared.value }.forEach { n ->
            compared.value = compared.value + n.id
            vm.compareWith(n.id, n.name, auto = true)
        }
    }
    val configured = st.edenUri != null && !st.edenMissing || st.nativeRoot != null
    var setupOpen by rememberSaveable { mutableStateOf(false) }
    var optionsOpen by rememberSaveable { mutableStateOf(false) }
    var logOpen by rememberSaveable { mutableStateOf(false) }
    // merged only when the saves, the paired devices or who's online change (not on every redraw)
    val games = remember(st.rows, st.cross, peers, online) { vm.games(st, peers, online) }
    val onlineNames = peers.filter { it.id in online }.associate { it.id to it.name }
    val working = st.busy || st.crossBusy != null

    val list: @Composable (PaddingValues) -> Unit = { inner ->
        LazyColumn(Modifier.fillMaxSize().padding(inner), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // in the Library's Sync tab: the devices strip, and the saves' own heading with refresh
            if (embedded) {
                item { top() }
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.saves_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        if (!working) IconButton(onClick = { vm.load(); compared.value = emptySet() }) { Icon(Icons.Outlined.Refresh, stringResource(R.string.ui_refresh)) }
                        else CircularProgressIndicator(Modifier.padding(12.dp).size(20.dp), strokeWidth = 2.dp)
                    }
                }
            }
            // ---- where the saves are: a summary once set, the pickers when opened (or not set yet)
            item {
                Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().handheldClickable(MaterialTheme.shapes.small) { setupOpen = !setupOpen }) {
                            Column(Modifier.weight(1f)) {
                                Text(stringResource(R.string.saves_setup_title), style = MaterialTheme.typography.titleSmall)
                                Text("Eden · " + (st.edenWhere ?: if (st.edenMissing) stringResource(R.string.saves_eden_not_found) else stringResource(R.string.saves_eden_not_set)) +
                                    (st.users.firstOrNull { it.id == st.user }?.name?.takeIf { it.isNotEmpty() }?.let { " · $it" } ?: ""),
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(stringResource(R.string.saves_native_short) + " · " + (st.nativeRoot ?: stringResource(R.string.saves_native_not_set)),
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Icon(if (setupOpen || !configured) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null)
                        }
                        // before anything happens: an older Banana with this whole folder picked for one game deletes every save in it
                        if (st.nativeStray.isEmpty()) Text("⚠ " + stringResource(R.string.saves_banana_warning), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        // a game's save straight in the native folder: an older Banana that clears this whole folder when it saves
                        if (st.nativeStray.isNotEmpty()) Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(stringResource(R.string.saves_stray_title), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onErrorContainer)
                                Text(stringResource(R.string.saves_stray_body, st.nativeStray.joinToString(", ")), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
                            }
                        }
                        // the native folder isn't set: the tip stays in view even with the card folded (Eden alone folds it)
                        if (st.nativeRoot == null && configured && !setupOpen) {
                            Text(stringResource(R.string.saves_native_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            FilledTonalButton(onClick = { pickNative.launch(null) }, enabled = !working, modifier = Modifier.heightIn(min = 44.dp)) { Text(stringResource(R.string.saves_pick_folder)) }
                        }
                        AnimatedVisibility(setupOpen || !configured) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                                Text(stringResource(R.string.saves_what_intro), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    st.providers.forEach { p ->
                                        OutlinedButton(onClick = { if (!vm.useGranted(p)) pickEden.launch(p.rootUri) }, enabled = !working, modifier = Modifier.heightIn(min = 44.dp)) {
                                            Text(stringResource(R.string.saves_use_1_s, p.label))
                                        }
                                    }
                                    FilledTonalButton(onClick = { pickNative.launch(null) }, enabled = !working, modifier = Modifier.heightIn(min = 44.dp)) {
                                        Text(if (st.nativeRoot == null) stringResource(R.string.saves_pick_folder) else stringResource(R.string.saves_change_folder) + " · " + stringResource(R.string.saves_native_short))
                                    }
                                }
                                Text(stringResource(R.string.saves_native_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                if (st.users.size > 1) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    st.users.forEach { u -> FilterChip(selected = u.id == st.user, onClick = { vm.setUser(u.id) }, enabled = !working, label = { Text(u.name.ifEmpty { u.id.take(8) }) }) }
                                }
                            }
                        }
                    }
                }
            }
            // ---- paired devices: who's here, and sync options
            item {
                Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(if (embedded || !linked) R.string.saves_options else R.string.saves_x_title), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                            Text(if (st.autoSync) stringResource(R.string.saves_auto_on) else stringResource(R.string.saves_auto_off), style = MaterialTheme.typography.labelMedium,
                                color = if (st.autoSync) okColor() else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (!embedded && linked && peers.isEmpty()) Text(stringResource(R.string.saves_x_none), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (!embedded && linked) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            peers.forEach { p ->
                                val on = p.id in online
                                Row(Modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.shapes.large).padding(start = 12.dp, end = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.size(10.dp).background(if (on) okColor() else MaterialTheme.colorScheme.outline, CircleShape))
                                    Spacer(Modifier.width(8.dp))
                                    Column(Modifier.padding(vertical = 6.dp)) {
                                        Text(p.name, style = MaterialTheme.typography.labelLarge)
                                        Text(if (on) stringResource(R.string.link_online) else stringResource(R.string.saves_x_hint, p.name), style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    if (st.crossBusy == p.id) CircularProgressIndicator(Modifier.padding(12.dp).size(18.dp), strokeWidth = 2.dp)
                                    else IconButton(onClick = { vm.compareWith(p.id, p.name, auto = false) }, enabled = on && !working) { Icon(Icons.Outlined.Refresh, stringResource(R.string.saves_x_compare)) }
                                }
                            }
                        }
                        // games whose copies differ (first time, or both changed): the newest of each everywhere, in one tap
                        val newest = vm.newestToUse(games)
                        if (newest.size > 1) {
                            FilledTonalButton(onClick = { vm.useCopies(newest, onlineNames) }, enabled = !working) { Text(stringResource(R.string.saves_use_newest_all, newest.size)) }
                            Text(stringResource(R.string.saves_use_newest_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        // the two "copy what's missing" buttons
                        val missing = vm.missingHere(st)
                        val missingX = peers.filter { it.id in online }.map { it to vm.missingWith(it.id, st) }.filter { it.second.isNotEmpty() }
                        if (missing.isNotEmpty() || missingX.isNotEmpty()) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (missing.isNotEmpty()) FilledTonalButton(onClick = vm::syncMissingHere, enabled = !working) { Text(stringResource(R.string.saves_missing_here, missing.size)) }
                                missingX.forEach { (p, l) -> FilledTonalButton(onClick = { vm.syncMissingWith(p.id, p.name) }, enabled = !working) { Text(stringResource(R.string.saves_missing_with, p.name, l.size)) } }
                            }
                            Text(stringResource(R.string.saves_missing_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        HorizontalDivider()
                        Row(Modifier.fillMaxWidth().handheldClickable(MaterialTheme.shapes.small) { optionsOpen = !optionsOpen }, verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(R.string.saves_options), style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f).padding(vertical = 6.dp))
                            Icon(if (optionsOpen) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null)
                        }
                        AnimatedVisibility(optionsOpen) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(stringResource(R.string.saves_auto_sync), style = MaterialTheme.typography.bodyMedium)
                                        Text(stringResource(R.string.saves_auto_sync_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    Switch(checked = st.autoSync, onCheckedChange = vm::setAutoSync)
                                }
                                if (st.autoSync) Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(stringResource(R.string.saves_first_newest), style = MaterialTheme.typography.bodyMedium)
                                        Text(stringResource(R.string.saves_first_newest_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    Switch(checked = st.firstNewest, onCheckedChange = vm::setFirstNewest)
                                }
                                if (linked) com.nszconverter.ui.settings.Choice(stringResource(R.string.saves_x_incoming),
                                    listOf("same" to stringResource(R.string.saves_x_in_same), "eden" to stringResource(R.string.saves_x_in_eden), "native" to stringResource(R.string.saves_x_in_native), "both" to stringResource(R.string.saves_x_in_both)),
                                    st.incoming, vm::setIncoming, if (st.incoming == "same") stringResource(R.string.saves_x_in_same_note) else null)
                                val o = com.nszconverter.util.Opts
                                com.nszconverter.ui.settings.Choice(stringResource(R.string.opt_save_backups), listOf(3 to "3", 10 to "10", 30 to "30", 0 to stringResource(R.string.opt_save_backups_all)),
                                    o.saveBackups, o::useSaveBackups, stringResource(R.string.opt_save_backups_note))
                            }
                        }
                    }
                }
            }
            item { Text(stringResource(R.string.saves_close_first), style = MaterialTheme.typography.bodySmall, color = amber) }
            if (working) item {
                Column { LinearProgressIndicator(Modifier.fillMaxWidth()); if (st.status.isNotEmpty()) Text(st.status, style = MaterialTheme.typography.bodySmall) }
            } else if (games.isEmpty() && st.status.isNotEmpty()) item { Text(st.status, style = MaterialTheme.typography.bodyMedium) }
            // ---- the games
            items(games, key = { it.key }) { g -> GameCard(g, !working, amber, onlineNames) { c -> vm.useCopy(g.key, c, onlineNames) } }
            // ---- what happened
            if (st.log.isNotEmpty()) item {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(Modifier.fillMaxWidth().handheldClickable(MaterialTheme.shapes.small) { logOpen = !logOpen }, verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.saves_log) + " (${st.log.size})", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f).padding(vertical = 6.dp))
                        Icon(if (logOpen) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null)
                    }
                    val lines = if (logOpen) st.log.reversed() else st.log.takeLast(1)
                    lines.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
        }
    }
    if (embedded) Box(outer.fillMaxSize()) { list(PaddingValues(0.dp)) }
    else Scaffold(
        modifier = outer,
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text(stringResource(R.string.saves_title), style = MaterialTheme.typography.titleLarge) },
                navigationIcon = { IconButton(onClick = { onBack?.invoke() }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.ui_back)) } },
                actions = { if (!working) IconButton(onClick = { vm.load(); compared.value = emptySet() }) { Icon(Icons.Outlined.Refresh, stringResource(R.string.ui_refresh)) } },
            )
        },
    ) { inner -> list(inner) }
}

/** One game: its artwork, whether every copy is the same, and each copy with a letter (same letter = identical save). */
@Composable
private fun GameCard(g: SavesViewModel.GameSaves, enabled: Boolean, amber: Color, online: Map<String, String>, onUse: (SavesViewModel.Copy) -> Unit) {
    // versions: A is the newest by date (dates are hints; the letters come from the files themselves)
    val versions = g.copies.groupBy { it.side.fp }.entries.sortedByDescending { e -> e.value.maxOf { it.side.mtime } }.map { it.key }
    val allSame = versions.size == 1
    Card(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(14.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            com.nszconverter.nup.GameIcon(null, size = 84.dp, game = g.key)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(g.name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                var open by rememberSaveable(g.key) { mutableStateOf(false) }
                Text(if (allSame) "✓ " + (if (g.copies.size > 1) stringResource(R.string.saves_all_same) else stringResource(R.string.saves_one_copy))
                     else stringResource(R.string.saves_n_different, versions.size),
                    style = MaterialTheme.typography.bodySmall, color = if (allSame) okColor() else amber,
                    modifier = if (allSame && g.copies.size > 1) Modifier.handheldClickable(MaterialTheme.shapes.small) { open = !open } else Modifier)
                g.note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = amber) }
                g.busy?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = amber) }
                // in sync: one line (where the copies are, size, date); tap for each copy, tap "all the same" to fold again
                if (allSame && g.copies.size > 1 && !open) {
                    val c0 = g.copies.maxBy { it.side.mtime }
                    val thisDevice = stringResource(R.string.saves_x_this)
                    Column(Modifier.fillMaxWidth().handheldClickable(MaterialTheme.shapes.small) { open = true }) {
                        Text(g.copies.groupBy { it.peerId }.entries.joinToString("  ·  ") { (pid, cs) ->
                            (if (pid == null) thisDevice else cs[0].peerName) + ": " + cs.joinToString(", ") { c ->
                                when { c.app == "eden" -> "Eden"; c.backup -> com.nszconverter.util.Tr.s(R.string.saves_app_backup); else -> com.nszconverter.util.Tr.s(R.string.saves_native_short) } } },
                            style = MaterialTheme.typography.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(listOf(c0.side.bytes.humanBytes(), com.nszconverter.util.DateStyle.dateTime(c0.side.mtime)).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else g.copies.forEach { c ->
                    val v = versions.indexOf(c.side.fp)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(24.dp).background(letterColor(v).copy(alpha = 0.22f), CircleShape), contentAlignment = Alignment.Center) {
                            Text(('A' + v).toString(), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = letterColor(v))
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text((if (c.peerId == null) stringResource(R.string.saves_x_this) else c.peerName) + " · " + when {
                                c.app == "eden" -> "Eden"; c.backup -> stringResource(R.string.saves_app_backup); else -> stringResource(R.string.saves_native_short) },
                                style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                color = if (c.online) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(listOf(c.side.bytes.humanBytes(), com.nszconverter.util.DateStyle.dateTime(c.side.mtime)).joinToString(" · ") +
                                (if (!c.online) " · " + stringResource(R.string.saves_offline) else ""),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        // a copy that differs from another: "use this one" makes it the save everywhere (backups first)
                        if (!allSame) TextButton(onClick = { onUse(c) }, enabled = enabled && c.online && g.busy == null) { Text(stringResource(R.string.saves_use_this)) }
                    }
                }
            }
        }
    }
}
