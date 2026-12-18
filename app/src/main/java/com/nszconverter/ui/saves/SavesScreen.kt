package com.nszconverter.ui.saves

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Card
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nszconverter.R
import com.nszconverter.ui.components.GuideCard
import com.nszconverter.util.humanBytes

/**
 * Saves: Eden ↔ the native players. Both sides are read when the screen opens; a save that changed on one side only since its
 * last sync goes by itself, here and nowhere else; anything else (a game's first sync, both changed) waits for a tap.
 */
@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun SavesScreen(padding: PaddingValues, onBack: () -> Unit, vm: SavesViewModel = hiltViewModel()) {
    val st by vm.state.collectAsStateWithLifecycle()
    val pickEden = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { it?.let(vm::setEden) }
    val pickNative = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { it?.let(vm::setNativeRoot) }
    LaunchedEffect(Unit) { vm.load() }
    val amber = MaterialTheme.colorScheme.tertiary
    val ctx = androidx.compose.ui.platform.LocalContext.current
    // paired devices can ask for saves only while this screen is open here
    androidx.compose.runtime.DisposableEffect(vm) {
        com.nszconverter.link.Link.init(ctx); com.nszconverter.link.Link.start(); com.nszconverter.link.Link.saveHost = vm
        onDispose { if (com.nszconverter.link.Link.saveHost === vm) com.nszconverter.link.Link.saveHost = null; com.nszconverter.link.Link.stop() }
    }
    val peers by com.nszconverter.link.Link.peers.collectAsStateWithLifecycle()
    val nearby by com.nszconverter.link.Link.nearby.collectAsStateWithLifecycle()
    val compared = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(setOf<String>()) }
    // a paired device with Saves open shows up: compare once per visit; one side (the lower id) passes saves on by itself
    LaunchedEffect(nearby, peers, st.busy) {
        if (st.busy) return@LaunchedEffect
        nearby.filter { n -> peers.any { it.id == n.id } && n.id !in compared.value }.forEach { n ->
            compared.value = compared.value + n.id
            vm.compareWith(n.id, n.name, auto = com.nszconverter.link.Link.myId() < n.id)
        }
    }
    Scaffold(
        modifier = Modifier.padding(padding),
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text(stringResource(R.string.saves_title), style = MaterialTheme.typography.titleLarge) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.ui_back)) } },
                actions = { if (!st.busy) IconButton(onClick = { vm.load() }) { Icon(Icons.Outlined.Refresh, stringResource(R.string.ui_refresh)) } },
            )
        },
    ) { inner ->
        LazyColumn(Modifier.fillMaxSize().padding(inner), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                GuideCard(
                    title = stringResource(R.string.saves_what_title),
                    intro = stringResource(R.string.saves_what_intro),
                    steps = listOf(stringResource(R.string.saves_what_1), stringResource(R.string.saves_what_2), stringResource(R.string.saves_what_3)),
                )
            }
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(stringResource(R.string.saves_eden), style = MaterialTheme.typography.titleMedium)
                        Text(st.edenWhere ?: if (st.edenMissing) stringResource(R.string.saves_eden_not_found) else stringResource(R.string.saves_eden_not_set),
                            style = MaterialTheme.typography.bodySmall, color = if (st.edenMissing) amber else MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            st.providers.forEach { p ->
                                OutlinedButton(onClick = { if (!vm.useGranted(p)) pickEden.launch(p.rootUri) }, enabled = !st.busy, modifier = Modifier.heightIn(min = 48.dp)) {
                                    Text(stringResource(R.string.saves_use_1_s, p.label))
                                }
                            }
                        }
                        if (st.users.size > 1) {
                            Text(stringResource(R.string.saves_profile), style = MaterialTheme.typography.labelLarge)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                st.users.forEach { u ->
                                    FilterChip(selected = u.id == st.user, onClick = { vm.setUser(u.id) }, enabled = !st.busy,
                                        label = { Text(u.name.ifEmpty { u.id.take(8) }) })
                                }
                            }
                        }
                        Spacer(Modifier.padding(top = 4.dp))
                        Text(stringResource(R.string.saves_native), style = MaterialTheme.typography.titleMedium)
                        Text(st.nativeRoot ?: stringResource(R.string.saves_native_not_set), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(stringResource(R.string.saves_native_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        FilledTonalButton(onClick = { pickNative.launch(null) }, enabled = !st.busy, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(if (st.nativeRoot == null) stringResource(R.string.saves_pick_folder) else stringResource(R.string.saves_change_folder))
                        }
                    }
                }
            }
            item {
                Card(Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.saves_auto_sync), style = MaterialTheme.typography.titleSmall)
                            Text(stringResource(R.string.saves_auto_sync_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        androidx.compose.material3.Switch(checked = st.autoSync, onCheckedChange = vm::setAutoSync)
                    }
                    Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
                        val o = com.nszconverter.util.Opts
                        com.nszconverter.ui.settings.Choice(stringResource(R.string.opt_save_backups), listOf(3 to "3", 10 to "10", 30 to "30", 0 to stringResource(R.string.opt_save_backups_all)),
                            o.saveBackups, o::useSaveBackups, stringResource(R.string.opt_save_backups_note))
                    }
                }
            }
            item { Text(stringResource(R.string.saves_close_first), style = MaterialTheme.typography.bodySmall, color = amber) }
            if (st.busy) item {
                Column { LinearProgressIndicator(Modifier.fillMaxWidth()); Text(st.status, style = MaterialTheme.typography.bodySmall) }
            } else if (st.status.isNotEmpty()) item { Text(st.status, style = MaterialTheme.typography.bodyMedium) }
            val missing = vm.missingHere(st)
            if (missing.isNotEmpty()) item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    FilledTonalButton(onClick = vm::syncMissingHere, enabled = !st.busy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.saves_missing_here, missing.size))
                    }
                    Text(stringResource(R.string.saves_missing_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            items(st.rows, key = { it.key }) { r -> SaveCard(r, st.busy, amber, onChoose = { fromEden -> vm.choose(r, fromEden) }) }
            item { Text(stringResource(R.string.saves_x_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp)) }
            if (peers.isNotEmpty()) item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(R.string.saves_x_incoming), style = MaterialTheme.typography.labelLarge)
                    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("same" to R.string.saves_x_in_same, "eden" to R.string.saves_x_in_eden, "native" to R.string.saves_x_in_native, "both" to R.string.saves_x_in_both).forEach { (v, l) ->
                            FilterChip(selected = st.incoming == v, onClick = { vm.setIncoming(v) }, label = { Text(stringResource(l)) })
                        }
                    }
                    if (st.incoming == "same") Text(stringResource(R.string.saves_x_in_same_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (peers.isEmpty()) item { Text(stringResource(R.string.saves_x_none), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            peers.forEach { p ->
                val online = nearby.any { it.id == p.id }
                item(key = "peer" + p.id) {
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(p.name, style = MaterialTheme.typography.titleSmall)
                            Text(if (online) stringResource(R.string.link_online) else stringResource(R.string.saves_x_hint, p.name), style = MaterialTheme.typography.bodySmall,
                                color = if (online) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (st.crossBusy == p.id) androidx.compose.material3.CircularProgressIndicator(Modifier.padding(8.dp).heightIn(max = 20.dp), strokeWidth = 2.dp)
                        else OutlinedButton(onClick = { vm.compareWith(p.id, p.name, auto = false) }, enabled = online && !st.busy && st.crossBusy == null) {
                            Text(stringResource(R.string.saves_x_compare))
                        }
                    }
                }
                val missingX = vm.missingWith(p.id, st)
                if (missingX.isNotEmpty()) item(key = "missing" + p.id) {
                    FilledTonalButton(onClick = { vm.syncMissingWith(p.id, p.name) }, enabled = online && !st.busy && st.crossBusy == null,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.saves_missing_with, p.name, missingX.size))
                    }
                }
                items(st.cross[p.id].orEmpty(), key = { "x" + p.id + it.key }) { c ->
                    CrossCard(c, p.name, st.crossBusy != null || st.busy, amber) { toThem, from -> vm.crossChoose(p.id, p.name, c, toThem, from) }
                }
            }
            if (st.log.isNotEmpty()) item {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(stringResource(R.string.saves_log), style = MaterialTheme.typography.titleSmall)
                    st.log.reversed().forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
        }
    }
}

/** A game's artwork (from the Library's cache, or sent along by the paired device), with its name and save lines. */
@Composable
private fun SaveTile(key: String, name: String, lines: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            com.nszconverter.nup.GameIcon(null, size = 72.dp, game = key)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(name, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                lines()
            }
        }
    }
}

/** One side of a save: label, then size and date, or "no save". */
@Composable
private fun SideLine(label: String, s: SaveSide?, extra: String? = null) {
    Row {
        Text(label, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(end = 6.dp))
        Text(s?.let { listOfNotNull(extra, it.bytes.humanBytes(), com.nszconverter.util.DateStyle.dateTime(it.mtime)).joinToString(" · ") } ?: stringResource(R.string.saves_no_save),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    }
}

/** The state as a coloured line: in sync (green), one side changed, or a choice to make (amber). */
@Composable
private fun StatusLine(text: String, ok: Boolean, amber: androidx.compose.ui.graphics.Color) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = if (ok) MaterialTheme.colorScheme.primary else amber)

@Composable
private fun SaveCard(r: SaveRow, busy: Boolean, amber: androidx.compose.ui.graphics.Color, onChoose: (Boolean) -> Unit) {
    SaveTile(r.key, r.name) {
        SideLine(stringResource(R.string.saves_eden), r.eden)
        SideLine(stringResource(R.string.saves_native_short), r.native, r.native?.where)
        r.note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = amber) }
        r.busy?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = amber) }
        if (r.decision == "same") StatusLine(stringResource(R.string.saves_in_sync), true, amber)
        else {
            StatusLine(when (r.decision) {
                "a" -> stringResource(R.string.saves_eden_changed)
                "b" -> stringResource(R.string.saves_native_changed)
                "kept" -> stringResource(R.string.saves_kept)
                else -> if (r.eden != null && r.native != null) stringResource(R.string.saves_choose) else stringResource(R.string.saves_one_side)
            }, false, amber)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (r.eden != null) OutlinedButton(onClick = { onChoose(true) }, enabled = !busy && r.busy == null, modifier = Modifier.heightIn(min = 44.dp)) {
                    Text(if (r.nativeBackup != null) stringResource(R.string.saves_eden_to_zip) else stringResource(R.string.saves_use_eden))
                }
                if (r.native != null) OutlinedButton(onClick = { onChoose(false) }, enabled = !busy && r.busy == null, modifier = Modifier.heightIn(min = 44.dp)) {
                    Text(stringResource(R.string.saves_use_native))
                }
            }
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun CrossCard(c: CrossRow, peer: String, busy: Boolean, amber: androidx.compose.ui.graphics.Color, onChoose: (Boolean, String?) -> Unit) {
    SaveTile(c.key, c.name) {
        SideLine(stringResource(R.string.saves_x_this), c.mine)
        SideLine(peer, c.theirs)
        c.note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = amber) }
        if (c.splitHere) Text(stringResource(R.string.saves_x_split_here), style = MaterialTheme.typography.bodySmall, color = amber)
        if (c.splitThere) Text(stringResource(R.string.saves_x_split_there_note, peer), style = MaterialTheme.typography.bodySmall, color = amber)
        if (c.decision == "same") StatusLine(stringResource(R.string.saves_in_sync), true, amber)
        else {
            StatusLine(when (c.decision) {
                "a" -> stringResource(R.string.saves_x_changed_here)
                "b" -> stringResource(R.string.saves_x_changed_there, peer)
                "kept" -> stringResource(R.string.saves_kept)
                else -> if (c.mine != null && c.theirs != null) stringResource(R.string.saves_choose) else stringResource(R.string.saves_one_side)
            }, false, amber)
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                // this device's Eden and native saves differ: send the one meant, never a guess
                if (c.splitHere) {
                    OutlinedButton(onClick = { onChoose(true, "eden") }, enabled = !busy, modifier = Modifier.heightIn(min = 44.dp)) { Text(stringResource(R.string.saves_x_send_eden)) }
                    OutlinedButton(onClick = { onChoose(true, "native") }, enabled = !busy, modifier = Modifier.heightIn(min = 44.dp)) { Text(stringResource(R.string.saves_x_send_native)) }
                } else if (c.mine != null) OutlinedButton(onClick = { onChoose(true, null) }, enabled = !busy, modifier = Modifier.heightIn(min = 44.dp)) { Text(stringResource(R.string.saves_x_keep_mine)) }
                if (c.theirs != null) OutlinedButton(onClick = { onChoose(false, null) }, enabled = !busy && !c.splitThere, modifier = Modifier.heightIn(min = 44.dp)) { Text(stringResource(R.string.saves_x_keep_theirs, peer)) }
            }
        }
    }
}
