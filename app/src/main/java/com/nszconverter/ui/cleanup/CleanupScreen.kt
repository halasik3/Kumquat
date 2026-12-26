package com.nszconverter.ui.cleanup

import com.nszconverter.R
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import com.nszconverter.ui.components.readableWidth
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.Checkbox
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.ui.state.ToggleableState
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nszconverter.ui.components.GuideCard
import com.nszconverter.ui.theme.handheldClickable
import com.nszconverter.util.humanBytes
import java.io.File
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CleanupScreen(padding: PaddingValues, vm: CleanupViewModel = hiltViewModel()) {
    val st by vm.state.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    var confirm by remember { mutableStateOf(false) }

    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) vm.refresh() }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    val view = LocalView.current
    DisposableEffect(st.busy) { view.keepScreenOn = st.busy && com.nszconverter.util.KeepScreen.enabled; onDispose { view.keepScreenOn = false } }

    val addFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { it?.let(vm::addFolder) }
    val pickEden = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { it?.let(vm::setEden) }

    // scans by itself when the tab opens (the files' contents are remembered, so it's quick); Scan again is still there
    // and again when you come back after a while, so what's listed is current
    androidx.compose.runtime.LaunchedEffect(Unit) {
        if (!st.busy && com.nszconverter.ui.components.setupDone(ctx) && (!st.scanned || System.currentTimeMillis() - vm.lastScan > 60_000)) vm.scan()
    }
    val (count, frees) = vm.selectedSummary(st)
    val red = MaterialTheme.colorScheme.error
    val amber = MaterialTheme.colorScheme.tertiary

    Scaffold(
        modifier = Modifier.padding(padding),
        topBar = { CenterAlignedTopAppBar(title = { Text(stringResource(R.string.cleanup_clean_up), style = MaterialTheme.typography.titleLarge) }) },
        bottomBar = {
            if (st.candidates.isNotEmpty()) {
                Card(Modifier.fillMaxWidth().padding(12.dp), shape = MaterialTheme.shapes.extraLarge,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.cleanup_1_s_selected, count), style = MaterialTheme.typography.titleSmall)
                            // what the ticked ones do: space freed and/or names fixed (a rename frees nothing, so no "0 B")
                            val renames = st.candidates.count { it.id in st.selected && it.action == Action.RENAME }
                            val parts = listOfNotNull(
                                stringResource(R.string.cleanup_frees_about_1_s, vm.human(frees)).takeIf { frees > 0 },
                                pluralStringResource(R.plurals.cleanup_renames, renames, renames).takeIf { renames > 0 },
                            )
                            if (parts.isNotEmpty()) Text(parts.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Button(onClick = { confirm = true }, enabled = !st.busy && count > 0, modifier = Modifier.heightIn(min = 52.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = red)) { Text(stringResource(R.string.cleanup_clean_up_2)) }
                    }
                }
            }
        },
    ) { inner ->
        LazyColumn(
            modifier = Modifier.padding(inner).readableWidth(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Kumquat trash (Settings › Clean up › Move to trash): its size, and emptying it
            item {
                var trash by androidx.compose.runtime.remember { androidx.compose.runtime.mutableLongStateOf(0L) }
                val scope = androidx.compose.runtime.rememberCoroutineScope()
                androidx.compose.runtime.LaunchedEffect(st.busy, st.folders) {
                    trash = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Trash.size(st.folders) }
                }
                if (trash > 0) Card(Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.opt_trash_holds, vm.human(trash)), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        androidx.compose.material3.TextButton(onClick = {
                            scope.launch { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Trash.empty(st.folders) }; trash = 0 }
                        }, enabled = !st.busy) { Text(stringResource(R.string.opt_trash_empty), color = red) }
                    }
                }
            }
            item {
                GuideCard(
                    title = stringResource(R.string.cleanup_what_s_this_for),
                    intro = stringResource(R.string.cleanup_finds_copies_you_no_longer_need) +
                        stringResource(R.string.cleanup_updates_dlc_still_installed_in_eden),
                    steps = listOf(
                        stringResource(R.string.cleanup_add_the_folders_where_your_games),
                        stringResource(R.string.cleanup_it_scans_by_itself_when_you),
                        stringResource(R.string.cleanup_check_the_list_then_clean_up),
                    ),
                    tips = listOf(
                        stringResource(R.string.cleanup_a_nup_leaves_the_base_game),
                        stringResource(R.string.cleanup_eden_reads_nsz_files_directly_and),
                        stringResource(R.string.cleanup_close_eden_before_removing_anything_from),
                    ),
                    startOpen = false,
                )
            }

            if (!com.nszconverter.ui.components.setupDone(ctx)) item { com.nszconverter.ui.components.SetupCard(title = stringResource(R.string.ui_finish_setup)) }

            item {
                Card(shape = MaterialTheme.shapes.large, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                    Column(Modifier.padding(16.dp)) {
                        Text(stringResource(R.string.cleanup_where_to_look), style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(6.dp))
                        val globals = listOfNotNull(com.nszconverter.util.GlobalFolders.switch1(ctx)?.let { com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_switch1_games) to it }, com.nszconverter.util.GlobalFolders.switch2(ctx)?.let { com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_switch2_games) to it })
                        globals.forEach { (what, f) ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Outlined.Folder, null, tint = MaterialTheme.colorScheme.primary)
                                Spacer(Modifier.width(8.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(f.removePrefix(stringResource(R.string.cleanup_storage_emulated_0)), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(stringResource(R.string.cleanup_1_s_set_in_settings, what), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                        if (st.folders.isEmpty() && globals.isEmpty()) Text(stringResource(R.string.cleanup_no_folders_yet), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        st.folders.forEach { f ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Outlined.Folder, null, tint = MaterialTheme.colorScheme.secondary)
                                Spacer(Modifier.width(8.dp))
                                Text(f.removePrefix(stringResource(R.string.cleanup_storage_emulated_0)), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                IconButton(onClick = { vm.removeFolder(f) }, enabled = !st.busy) { Icon(Icons.Outlined.Close, stringResource(R.string.ui_remove)) }
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.Inventory2, null, tint = MaterialTheme.colorScheme.secondary)
                            Spacer(Modifier.width(8.dp))
                            Text(st.edenLabel?.let { stringResource(R.string.cleanup_eden_1_s, it) } ?: stringResource(R.string.cleanup_eden_not_included), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                            if (st.edenUri != null) IconButton(onClick = vm::clearEden, enabled = !st.busy) { Icon(Icons.Outlined.Close, stringResource(R.string.ui_remove)) }
                        }
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilledTonalButton(onClick = { addFolder.launch(null) }, enabled = !st.busy, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.cleanup_add_another_folder)) }
                            OutlinedButton(onClick = { val p = st.providers.firstOrNull(); if (p == null || !vm.useGranted(p)) pickEden.launch(p?.rootUri) }, enabled = !st.busy, modifier = Modifier.heightIn(min = 48.dp)) {
                                Text(if (st.edenUri == null) stringResource(R.string.cleanup_include_eden) else stringResource(R.string.cleanup_change_eden))
                            }
                        }
                        if (st.edenUri == null && st.providers.size > 1) {
                            st.providers.forEach { p ->
                                TextButton(onClick = { if (!vm.useGranted(p)) pickEden.launch(p.rootUri) }, enabled = !st.busy) { Text(stringResource(R.string.cleanup_use_1_s, p.label)) }
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        Button(
                            onClick = vm::scan,
                            enabled = !st.busy && st.allFiles && (st.folders.isNotEmpty() || st.edenUri != null || com.nszconverter.util.GlobalFolders.all(ctx).isNotEmpty()),
                            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                            shape = MaterialTheme.shapes.extraLarge,
                        ) { Text(if (st.scanned) stringResource(R.string.cleanup_scan_again) else stringResource(R.string.cleanup_scan)) }
                    }
                }
            }

            if (st.busy || st.status.isNotEmpty()) item {
                Column {
                    Text(st.status, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (st.busy) { Spacer(Modifier.height(6.dp)); LinearProgressIndicator(Modifier.fillMaxWidth()) }
                }
            }

            if (st.candidates.isNotEmpty()) item(key = "all") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val games = st.candidates.map { it.game }.distinct().size
                    Text(stringResource(R.string.cleanup_1_s_game_s, games), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    TextButton(onClick = { vm.selectAll(true) }, enabled = !st.busy) { Text(stringResource(R.string.cleanup_tick_all)) }
                    TextButton(onClick = { vm.selectAll(false) }, enabled = !st.busy) { Text(stringResource(R.string.cleanup_untick_all)) }
                }
                // the space base packages kept in .nups take, as a reminder (they are never ticked by themselves)
                st.candidates.filter { it.action == Action.REMOVE_BASE }.takeIf { it.isNotEmpty() }?.let { kb ->
                    Text(stringResource(R.string.cleanup_kept_bases_1_s_2_s, kb.size, vm.human(kb.sumOf { it.frees })),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
                }
                // separate base game files (base.nsp and the like) whose game is in a .nup: their space, and how many aren't needed any more
                st.candidates.filter { it.baseFile }.takeIf { it.isNotEmpty() }?.let { bf ->
                    val spare = bf.filter { it.notNeeded }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.cleanup_base_files, bf.size, vm.human(bf.sumOf { it.frees })) +
                            (if (spare.isNotEmpty()) stringResource(R.string.cleanup_base_files_spare, spare.size, vm.human(spare.sumOf { it.frees })) else ""),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary, modifier = Modifier.weight(1f))
                        if (spare.isNotEmpty()) TextButton(onClick = vm::tickUnneededBases, enabled = !st.busy) { Text(stringResource(R.string.cleanup_tick_spare)) }
                    }
                }
            }
            for ((game, list) in st.candidates.groupBy { it.game }) {
                val open = game in st.open
                item(key = "g:$game") {
                    GameRow(game, list, st.selected, open, !st.busy, onOpen = { vm.toggleOpen(game) }, onTick = { vm.toggleGame(game) })
                }
                if (open) items(list, key = { it.id }) { c ->
                    CandidateRow(c, c.id in st.selected, !st.busy, Modifier.padding(start = 20.dp)) { vm.toggle(c.id) }
                }
            }

            if (st.log.isNotEmpty()) item {
                Card(shape = MaterialTheme.shapes.large, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
                    Column(Modifier.padding(14.dp)) {
                        st.log.takeLast(30).forEach { Text(it, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) }
                    }
                }
            }
        }
    }

    if (confirm) {
        val chosen = st.candidates.filter { it.id in st.selected }
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text(stringResource(R.string.cleanup_clean_up_1_s_item_s, chosen.size)) },
            text = {
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    if (chosen.any { it.holder.format == "eden" }) item {
                        Text(stringResource(R.string.cleanup_close_eden_first_items_are_removed), color = amber, style = MaterialTheme.typography.bodyMedium)
                        Spacer(Modifier.height(6.dp))
                    }
                    items(chosen) { c ->
                        Text(when (c.action) {
                                Action.REMOVE_BASE -> stringResource(R.string.cleanup_remove_base_1_s, c.holder.label)
                                Action.RENAME -> stringResource(R.string.cleanup_rename_1_s, c.holder.label)
                                else -> stringResource(R.string.cleanup_delete_1_s, c.holder.label) },
                            style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    item {
                        Spacer(Modifier.height(8.dp))
                        Text(stringResource(R.string.cleanup_frees_about_1_s_deleted_files, vm.human(frees)), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            },
            confirmButton = {
                Button(onClick = { confirm = false; vm.apply() }, colors = ButtonDefaults.buttonColors(containerColor = red)) { Text(stringResource(R.string.cleanup_clean_up)) }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text(stringResource(R.string.cleanup_cancel)) } },
        )
    }
}

/** One game: a tick for all its suggestions (half when only some are on), counts and size, and an arrow to open its list. */
@Composable
private fun GameRow(game: String, list: List<Candidate>, selected: Set<String>, open: Boolean, enabled: Boolean, onOpen: () -> Unit, onTick: () -> Unit) {
    val on = list.count { it.id in selected }
    val tick = when (on) { 0 -> ToggleableState.Off; list.size -> ToggleableState.On; else -> ToggleableState.Indeterminate }
    val frees = list.filter { it.id in selected }.sumOf { it.frees }
    val warn = list.count { it.warning != null }
    Card(
        Modifier.fillMaxWidth().handheldClickable(MaterialTheme.shapes.large, enabled, onOpen),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = if (open) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Row(Modifier.padding(horizontal = 4.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            TriStateCheckbox(state = tick, onClick = onTick, enabled = enabled)
            // the icon from a file holding the game itself (base), else any file of it
            val iconFrom = remember(list) {
                list.map { it.holder }.filter { it.isFile && it.path != null }
                    .sortedBy { h -> if (h.titles.any { it.kind == 0 }) 0 else 1 }.firstOrNull()?.path
            }
            com.nszconverter.nup.GameIcon(iconFrom, Modifier.padding(end = 10.dp))
            Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                Text(game, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    stringResource(R.string.cleanup_1_s_of_2_s_ticked, on, list.size) + (if (frees > 0) stringResource(R.string.cleanup_frees_1_s, human(frees)) else "") + (if (warn > 0) stringResource(R.string.cleanup_1_s_with_a_note, warn) else ""),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, if (open) stringResource(R.string.ui_close) else stringResource(R.string.ui_open),
                modifier = Modifier.padding(horizontal = 12.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun CandidateRow(c: Candidate, checked: Boolean, enabled: Boolean, modifier: Modifier = Modifier, onToggle: () -> Unit) {
    Card(
        modifier.fillMaxWidth().handheldClickable(MaterialTheme.shapes.large, enabled, onToggle),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Row(Modifier.padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.Top) {
            Checkbox(checked = checked, onCheckedChange = null, enabled = enabled, modifier = Modifier.padding(top = 10.dp, start = 4.dp, end = 4.dp))
            Column(Modifier.weight(1f).padding(top = 6.dp, end = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val (label, color) = when (c.action) {
                        Action.REMOVE_BASE -> stringResource(R.string.m_remove_base_caps) to MaterialTheme.colorScheme.tertiary
                        Action.RENAME -> stringResource(R.string.m_rename_caps) to MaterialTheme.colorScheme.primary
                        else -> com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_delete_caps) to MaterialTheme.colorScheme.error }
                    Text(label, style = MaterialTheme.typography.labelSmall, color = color)
                    Spacer(Modifier.width(8.dp))
                    Text(if (c.holder.format == "eden") stringResource(R.string.cleanup_eden) else c.holder.format.uppercase(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.weight(1f))
                    if (c.action != Action.RENAME) Text(human(c.frees), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(c.holder.label, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(c.reason, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                // the longer explanation only on request: one line per item keeps the list readable
                c.warning?.let {
                    var why by androidx.compose.runtime.saveable.rememberSaveable(c.id) { androidx.compose.runtime.mutableStateOf(false) }
                    Row(Modifier.padding(top = 2.dp).handheldClickable(MaterialTheme.shapes.small) { why = !why }.padding(vertical = 4.dp), verticalAlignment = Alignment.Top) {
                        Icon(Icons.Outlined.WarningAmber, null, tint = MaterialTheme.colorScheme.tertiary, modifier = Modifier.padding(end = 6.dp))
                        Text(if (why) it else stringResource(R.string.cleanup_read_this_first), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
                    }
                }
                c.holder.path?.let { Text(File(it).parent?.removePrefix(stringResource(R.string.cleanup_storage_emulated_0)).orEmpty(), style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
        }
    }
}

/** The same size format as everywhere else in the app ("16.4 GB"). */
private fun human(b: Long): String = b.humanBytes()
