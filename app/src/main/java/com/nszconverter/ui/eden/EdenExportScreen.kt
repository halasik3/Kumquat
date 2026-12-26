package com.nszconverter.ui.eden

import com.nszconverter.R
import androidx.compose.ui.res.stringResource
import com.nszconverter.ui.components.readableWidth
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.FilledTonalButton
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import com.nszconverter.ui.theme.handheldClickable
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nszconverter.util.humanBytes
import com.nszconverter.ui.components.GuideCard

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EdenExportScreen(
    padding: PaddingValues,
    onBack: () -> Unit = {},
    viewModel: EdenExportViewModel = hiltViewModel(),
    /** Shown first on the page, with "Build" as its title: the source tabs of [com.nszconverter.ui.repack.AddGamesScreen]. */
    header: (@Composable () -> Unit)? = null,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    val pickSource = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) viewModel.onSourcePicked(uri)
    }
    val pickOutput = rememberLauncherForActivityResult(com.nszconverter.util.OpenFolderIn(com.nszconverter.util.StartIn.SWITCH1)) { uri ->
        if (uri != null) viewModel.onOutputPicked(uri)
    }
    val pickBase = rememberLauncherForActivityResult(com.nszconverter.util.OpenFileIn(com.nszconverter.util.StartIn.SWITCH1)) { uri ->
        if (uri != null) viewModel.pickBaseFile(uri)
    }
    val pickExtra = rememberLauncherForActivityResult(com.nszconverter.util.OpenFilesIn(com.nszconverter.util.StartIn.SWITCH1)) { uris ->
        if (uris.isNotEmpty()) viewModel.addExtraFiles(uris)
    }
    val owner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) viewModel.refreshAccess() }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    val pickTitleKeys = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.onTitleKeysPicked(uri)
    }

    val view = LocalView.current
    DisposableEffect(state.busy) {
        view.keepScreenOn = state.busy && com.nszconverter.util.KeepScreen.enabled
        onDispose { view.keepScreenOn = false }
    }

    var pickUpdFor by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
    val pickKeysFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { it?.let(viewModel::onKeysFolderPicked) }
    val pickUpd = rememberLauncherForActivityResult(com.nszconverter.util.OpenFileIn(com.nszconverter.util.StartIn.SWITCH1)) { uri ->
        val app = pickUpdFor
        if (uri != null && app != null) viewModel.pickUpdateFor(app, uri)
    }
    state.notice?.let { msg ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = viewModel::dismissNotice,
            title = { Text(stringResource(R.string.eden_queue_all_games)) },
            text = { Text(msg, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = { androidx.compose.material3.TextButton(onClick = viewModel::dismissNotice) { Text(stringResource(R.string.eden_ok)) } },
        )
    }
    if (state.unlisted.isEmpty() && state.orphans.isNotEmpty() && state.notice == null) OrphansDialog(state.orphans, onRemove = viewModel::removeOrphans, onKeep = viewModel::keepOrphans)
    if (state.unlisted.isNotEmpty()) com.nszconverter.ui.components.UnlistedDialog(
        state.unlisted,
        title = if (state.unlistedAll) com.nszconverter.ui.components.plural(R.plurals.eden_queue_games, state.unlisted.size) else null,
        footer = state.allSkipped.takeIf { state.unlistedAll },
        onDoneFull = if (state.unlistedAll) viewModel::queuePlans else null,
        onPickUpdate = if (state.unlistedAll) { app -> pickUpdFor = app; pickUpd.launch(arrayOf("*/*")) } else null,
        onDone = viewModel::answerUnlisted, onCancel = viewModel::cancelUnlisted,
    )

    Scaffold(
        modifier = Modifier.padding(padding),
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text(if (header != null) stringResource(R.string.repack_add_games) else stringResource(R.string.eden_eden_installs), style = MaterialTheme.typography.titleLarge) },
                navigationIcon = { com.nszconverter.ui.repack.BackArrow(onBack) },
                actions = {
                    IconButton(onClick = { viewModel.refresh(); viewModel.scan() }, enabled = !state.busy) {
                        Icon(Icons.Outlined.Refresh, stringResource(R.string.ui_rescan))
                    }
                },
            )
        },
    ) { inner ->
        LazyColumn(
            modifier = Modifier.padding(inner).readableWidth(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (header != null) item { header() }
            item {
                GuideCard(
                    title = stringResource(R.string.eden_what_s_this_for),
                    intro = stringResource(R.string.eden_gets_back_the_updates_and_dlc) +
                        stringResource(R.string.eden_or_to_keep_them_after_uninstalling),
                    steps = listOf(
                        stringResource(R.string.eden_tap_your_eden_app_below_and),
                        stringResource(R.string.eden_pick_a_folder_to_save_to),
                    ),
                    tips = listOf(
                        stringResource(R.string.eden_works_with_any_eden_build_stable),
                        stringResource(R.string.eden_your_prod_keys_settings_is_needed),
                        stringResource(R.string.eden_nand_on_an_sd_card_eden),
                    ),
                )
            }
            item {
                Card(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large) {
                    Column(Modifier.padding(16.dp)) {
                        Text(stringResource(R.string.eden_1_your_eden), style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            stringResource(R.string.eden_tap_your_eden_app_first_time),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (!state.keysOk) {
                            Spacer(Modifier.height(6.dp))
                            Text(stringResource(R.string.eden_prod_keys_isn_t_set_up), color = MaterialTheme.colorScheme.error)
                        }
                        Spacer(Modifier.height(8.dp))
                        if (state.providers.isEmpty()) {
                            Text(stringResource(R.string.eden_no_eden_app_detected_use_other), style = MaterialTheme.typography.bodySmall)
                        }
                        if (state.providers.isNotEmpty()) {
                            Text(stringResource(R.string.eden_found_on_this_device_tap_yours), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        state.providers.forEach { p ->
                            OutlinedButton(
                                onClick = { if (!viewModel.useGranted(p)) pickSource.launch(p.rootUri) },
                                enabled = !state.busy,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(Icons.Outlined.FolderOpen, null)
                                Spacer(Modifier.width(8.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(stringResource(R.string.eden_open_1_s, p.label), style = MaterialTheme.typography.labelLarge, maxLines = 1)
                                    Text(p.packageName, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                                }
                            }
                        }
                        Row {
                            TextButton(onClick = { pickSource.launch(null) }, enabled = !state.busy) { Text(stringResource(R.string.eden_other_folder)) }
                            TextButton(onClick = { pickTitleKeys.launch(arrayOf("*/*")) }, enabled = !state.busy) {
                                Text(if (state.extraTitleKeys) stringResource(R.string.eden_title_keys_added) else stringResource(R.string.eden_add_title_keys))
                            }
                        }
                        state.sourceLabel?.let {
                            Text(stringResource(R.string.eden_source_1_s, it), style = MaterialTheme.typography.bodyMedium)
                        }
                        // what Read Eden found where: games (NAND), keys, tickets — each with a fix when missing
                        state.where?.let { w ->
                            Spacer(Modifier.height(6.dp))
                            WhereRow(true, stringResource(R.string.ui_games_nand), stringResource(R.string.ui_1_s_2_s_files, w.nand.removePrefix("/storage/"), w.ncas))
                            WhereRow(w.keys != null, stringResource(R.string.ui_title_keys), w.keys ?: stringResource(R.string.ui_not_found_open_your_eden_app))
                            WhereRow(w.ticketSaves > 0, stringResource(R.string.ui_tickets), w.tickets ?: stringResource(R.string.ui_none_found_keys_come_from_title))
                            if (w.newFolders.isNotEmpty()) {
                                Text(stringResource(R.string.eden_eden_s_game_folders_1_s, w.newFolders.joinToString(", ") { it.removePrefix("/storage/") }), style = MaterialTheme.typography.bodySmall)
                                TextButton(onClick = viewModel::addEdenFolders, enabled = !state.busy) { Text(stringResource(R.string.eden_search_these_for_base_files_updates)) }
                            }
                        }
                        // NAND picked on an SD card: Eden's keys stay in its app folder — one tap to let Kumquat read them
                        val keysFrom = state.providers.firstOrNull { it.authority != state.sourceUri?.authority }
                        if (state.keysMissing && keysFrom != null) {
                            Spacer(Modifier.height(6.dp))
                            Text(stringResource(R.string.eden_eden_s_title_keys_weren_t) +
                                stringResource(R.string.eden_tap_below_and_choose_use_this, keysFrom.label),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
                            FilledTonalButton(onClick = { pickKeysFolder.launch(keysFrom.rootUri) }, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) {
                                Text(stringResource(R.string.eden_read_title_keys_from_1_s, keysFrom.label))
                            }
                        }
                    }
                }
            }

            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        Text(stringResource(R.string.eden_2_output_folder), style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            state.outputUri?.let { android.net.Uri.decode(it).substringAfterLast(':').ifEmpty { "/" } } ?: state.defaultDir?.let { stringResource(R.string.eden_1_s_switch_1_games_folder, it.removePrefix("/storage/emulated/0")) } ?: stringResource(R.string.eden_not_set),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        TextButton(onClick = { pickOutput.launch(null) }, enabled = !state.busy) { Text(stringResource(R.string.eden_choose)) }
                        Spacer(Modifier.height(6.dp))
                        Text(stringResource(R.string.eden_save_as), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(vertical = 4.dp)) {
                            val mode = if (state.asNup) 2 else if (state.compress) 0 else 1
                            // one .nup with the base file: Build › Files (see the note below)
                            listOf(".nsz", ".nsp").forEachIndexed { i, label ->
                                val m = listOf(0, 1)[i]
                                val on = mode == m
                                val click = { viewModel.setAsNup(m == 2); if (m != 2) viewModel.setCompress(m == 0) }
                                if (on) Button(onClick = click, enabled = !state.busy) { Text(label) }
                                else OutlinedButton(onClick = click, enabled = !state.busy) { Text(label) }
                            }
                        }
                        Text(
                            when {
                                state.asNup -> stringResource(R.string.eden_everything_in_one_file_your_base)
                                state.compress -> stringResource(R.string.eden_only_the_updates_and_dlc_compressed)
                                else -> stringResource(R.string.eden_only_the_updates_and_dlc_uncompressed)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (!state.asNup) {
                            Spacer(Modifier.height(6.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf(true to com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_one_file_per_game), false to com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_one_file_each)).forEach { (v, label) ->
                                    if (state.combine == v) Button(onClick = { viewModel.setCombine(v) }, enabled = !state.busy) { Text(label) }
                                    else OutlinedButton(onClick = { viewModel.setCombine(v) }, enabled = !state.busy) { Text(label) }
                                }
                            }
                            Text(if (state.combine) stringResource(R.string.eden_a_game_s_update_and_all) else stringResource(R.string.eden_a_separate_file_for_the_update),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(stringResource(R.string.eden_installs_nup_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary, modifier = Modifier.padding(top = 4.dp))
                            if (state.titles.isNotEmpty() && state.allFiles) OutlinedButton(onClick = { viewModel.queueAllGames() }, enabled = !state.busy && !state.finding) {
                                Text(if (state.finding) stringResource(R.string.eden_looking_for_base_files) else stringResource(R.string.eden_queue_all_games_with_a_base))
                            }
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
                                Column(Modifier.weight(1f)) {
                                    Text(stringResource(R.string.eden_remove_from_eden_as_it_goes), style = MaterialTheme.typography.bodyMedium)
                                    Text(stringResource(R.string.eden_saves_space_while_it_works_close),
                                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                androidx.compose.material3.Switch(checked = state.removeFromEden, onCheckedChange = viewModel::setRemoveFromEden, enabled = !state.busy)
                            }
                        }
                        if (state.asNup) {
                            Spacer(Modifier.height(8.dp))
                            if (!state.allFiles) {
                                Text(stringResource(R.string.eden_needs_all_files_access_game_files), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                            }
                            Text(stringResource(R.string.eden_base_game_file), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            val base = state.baseTitles.firstOrNull { it.kind == 0 }
                            Text(
                                base?.let { "${it.name.ifEmpty { it.appId.uppercase() }} · ${java.io.File(state.baseFile ?: "").name}" }
                                    ?: stringResource(R.string.eden_eden_keeps_only_updates_and_dlc),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            OutlinedButton(onClick = { pickBase.launch(arrayOf("*/*")) }, enabled = !state.busy) { Text(if (base == null) stringResource(R.string.eden_pick_base_game) else stringResource(R.string.eden_change)) }
                            if (state.titles.isNotEmpty() && state.allFiles) {
                                Spacer(Modifier.height(6.dp))
                                OutlinedButton(onClick = { viewModel.queueAllGames() }, enabled = !state.busy && !state.finding) {
                                    Text(if (state.finding) stringResource(R.string.eden_looking_for_base_files) else stringResource(R.string.eden_queue_all_games_with_a_base))
                                }
                            }
                            if (base != null) {
                                Spacer(Modifier.height(8.dp))
                                Text(stringResource(R.string.eden_update_dlc_files_from_outside_eden), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(stringResource(R.string.eden_optional_the_newer_version_wins),
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                val used = state.chosenPackages
                                state.extraTitles.groupBy { it.file }.forEach { (file, ts) ->
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Column(Modifier.weight(1f)) {
                                            Text(java.io.File(file).name, style = MaterialTheme.typography.bodyMedium)
                                            val res = androidx.compose.ui.platform.LocalContext.current.resources   // inside joinToString: not a composable
                                            Text(ts.joinToString(" · ") { t ->
                                                val inUse = used.any { it.from == file && it.titleId == t.titleId.lowercase() }
                                                res.getString(if (t.kind == 1) R.string.eden_update_v else R.string.eden_dlc_v, t.displayVersion.ifEmpty { "v${t.version}" }) + if (inUse) "" else res.getString(R.string.eden_newer_one_chosen_not_used)
                                            }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        TextButton(onClick = { viewModel.removeExtraFile(file) }, enabled = !state.busy) { Text(stringResource(R.string.eden_remove)) }
                                    }
                                }
                                OutlinedButton(onClick = { pickExtra.launch(arrayOf("*/*")) }, enabled = !state.busy) { Text(stringResource(R.string.eden_add_update_dlc_files)) }
                                if (state.allFiles) com.nszconverter.ui.components.FoundFiles(state.suggestions, state.finding, viewModel.finderFolders(), !state.busy,
                                    viewModel::addFound, viewModel::addFinderFolder, viewModel::findFiles)
                            }
                            viewModel.peanutsWarning(state)?.let { w -> com.nszconverter.ui.nup.VersionWarning(w) }
                            viewModel.nupName(state)?.let {
                                Spacer(Modifier.height(4.dp))
                                Text(stringResource(R.string.eden_will_be_saved_as), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(it, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.secondary)
                            }
                        }
                    }
                }
            }

            if (state.busy || state.status.isNotEmpty()) {
                item {
                    Column {
                        Text(state.status, style = MaterialTheme.typography.bodyMedium)
                        if (state.busy && state.phase.isNotEmpty()) {
                            Text(state.phase.replaceFirstChar { it.uppercase() } + "…", style = MaterialTheme.typography.bodySmall)
                        }
                        if (state.busy) {
                            Spacer(Modifier.height(6.dp))
                            if (state.progress > 0f) LinearProgressIndicator(progress = { state.progress }, modifier = Modifier.fillMaxWidth())
                            else LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
            }

            if (state.asNup && state.titles.isNotEmpty() && state.baseAppId == null) {
                item {
                    Text(
                        stringResource(R.string.eden_3_pick_the_base_game_file),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (state.asNup && state.baseAppId != null && state.visibleTitles.isEmpty() && state.titles.isNotEmpty()) {
                item {
                    Text(if (state.extraTitles.isEmpty()) stringResource(R.string.eden_eden_has_no_update_or_dlc) else stringResource(R.string.eden_eden_has_no_update_or_dlc_2),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (state.visibleTitles.isNotEmpty()) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(if (state.asNup) stringResource(R.string.eden_3_what_goes_in) else stringResource(R.string.eden_3_titles), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        TextButton(onClick = { viewModel.selectAll(true) }, enabled = !state.busy) { Text(stringResource(R.string.eden_all)) }
                        TextButton(onClick = { viewModel.selectAll(false) }, enabled = !state.busy) { Text(stringResource(R.string.eden_none)) }
                    }
                }
                items(state.visibleTitles, key = { it.metaId }) { t ->
                    TitleRow(
                        t = t,
                        checked = t.metaId in state.selected,
                        itemState = state.itemState[t.metaId] ?: ItemState.IDLE,
                        enabled = !state.busy && t.missingNcas == 0,
                        onToggle = { viewModel.toggle(t.metaId) },
                    )
                }
            }

            // always visible: says what's still missing instead of hiding
            item {
                val reason = when {
                    !state.keysOk -> com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_e_add_keys)
                    state.sourceUri == null -> com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_e_step1)
                    state.busy && state.titles.isEmpty() -> com.nszconverter.util.Tr.s(com.nszconverter.R.string.cleanwork_reading_eden)
                    state.titles.isEmpty() && !(state.asNup && state.baseFile != null) -> com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_e_nothing)
                    state.outputUri == null && !(state.asNup && state.defaultDir != null) -> com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_e_step2)
                    state.asNup && !state.allFiles -> com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_e_allfiles)
                    state.asNup && state.baseFile == null -> com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_e_pick_base)
                    !state.asNup && state.selected.none { id -> state.visibleTitles.any { it.metaId == id } } -> com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_e_tick)
                    else -> null
                }
                Button(
                    onClick = { if (state.asNup) viewModel.exportAsNup() else viewModel.exportSelected() },
                    enabled = !state.busy && reason == null,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                    shape = MaterialTheme.shapes.extraLarge,
                ) {
                    Text(
                        reason ?: if (state.asNup) stringResource(R.string.eden_add_this_game_to_the_queue) else stringResource(R.string.eden_export_1_s_as_2_s, state.selected.size, if (state.compress) ".nsz" else ".nsp") + if (state.removeFromEden) stringResource(R.string.eden_and_remove_from_eden) else "",
                    )
                }
            }

            if (state.log.isNotEmpty()) {
                item {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp)) {
                            state.log.takeLast(40).forEach {
                                Text(it, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TitleRow(
    t: EdenTitle,
    checked: Boolean,
    itemState: ItemState,
    enabled: Boolean,
    onToggle: () -> Unit,
) {
    Card(Modifier.fillMaxWidth().handheldClickable(MaterialTheme.shapes.medium, enabled, onToggle)) {
        Row(Modifier.padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = checked, onCheckedChange = null, enabled = enabled)
            Column(Modifier.weight(1f)) {
                val dlcNames by com.nszconverter.nup.DlcNames.names.collectAsStateWithLifecycle()
                val ctx = androidx.compose.ui.platform.LocalContext.current
                val isDlc = t.type == "DLC"
                if (isDlc) androidx.compose.runtime.LaunchedEffect(t.titleId) { com.nszconverter.nup.DlcNames.request(ctx, listOf(t.titleId)) }
                Text(if (isDlc) com.nszconverter.nup.DlcNames.label(dlcNames, t.titleId, t.name) else t.name.ifEmpty { t.appId },
                    style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                val ver = if (t.displayVersion.isNotEmpty()) "${t.displayVersion} (v${t.version})" else "v${t.version}"
                Text(
                    "${t.type} · ${t.titleId} · $ver · ${t.size.humanBytes()}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (t.missingNcas > 0) {
                    Text(stringResource(R.string.eden_1_s_nca_s_missing_from, t.missingNcas), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                if (t.missingTitleKeys > 0) {
                    Text(if (t.personalizedKeys > 0) stringResource(R.string.eden_no_usable_title_key_eden_s)
                        else stringResource(R.string.eden_no_title_key_found_it_can), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
            when (itemState) {
                ItemState.RUNNING -> CircularProgressIndicator(Modifier.padding(8.dp).width(20.dp).height(20.dp), strokeWidth = 2.dp)
                ItemState.DONE -> Icon(Icons.Outlined.CheckCircle, stringResource(R.string.ui_done), tint = MaterialTheme.colorScheme.primary)
                ItemState.FAILED -> Icon(Icons.Outlined.ErrorOutline, stringResource(R.string.ui_failed), tint = MaterialTheme.colorScheme.error)
                else -> {}
            }
        }
    }
}

/** Eden still holds updates / DLC of games that are gone: offer to remove them (all ticked). */
@Composable
internal fun OrphansDialog(
    orphans: List<Pair<String, List<EdenTitle>>>, onRemove: (Set<String>) -> Unit, onKeep: () -> Unit,
    title: String = stringResource(R.string.eden_remove_leftovers_title),
    intro: String = com.nszconverter.ui.components.plural(R.plurals.eden_leftovers_intro, orphans.size),
    footnote: String = stringResource(R.string.eden_leftovers_footnote),
    extra: @Composable () -> Unit = {},
) {
    var chosen by androidx.compose.runtime.remember(orphans) { androidx.compose.runtime.mutableStateOf(orphans.map { it.first }.toSet()) }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onKeep,
        title = { Text(title) },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                Text(intro, style = MaterialTheme.typography.bodyMedium)
                orphans.forEach { (game, titles) ->
                    val on = game in chosen
                    Row(
                        Modifier.fillMaxWidth().padding(top = 8.dp).handheldClickable(MaterialTheme.shapes.small) { chosen = if (on) chosen - game else chosen + game },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        androidx.compose.material3.Checkbox(checked = on, onCheckedChange = null)
                        Column(Modifier.weight(1f).padding(start = 4.dp)) {
                            Text(game, style = MaterialTheme.typography.titleSmall)
                            val upd = titles.filter { it.type == "Update" }
                            val dlc = titles.count { it.type == "DLC" }
                            Text(
                                listOfNotNull(
                                    "game".takeIf { titles.any { it.type == "Base" } },
                                    upd.maxByOrNull { it.version }?.let { stringResource(R.string.eden_update_1_s, it.displayVersion.ifEmpty { "v${it.version}" }) },
                                    dlc.takeIf { it > 0 }?.let { stringResource(R.string.eden_1_s_dlc, it) },
                                ).joinToString(" · ") + " · " + titles.sumOf { it.size }.let { b -> if (b >= 1L shl 30) stringResource(R.string.eden_2f_gb).format(b / (1L shl 30).toDouble()) else stringResource(R.string.eden_0f_mb).format(b / (1L shl 20).toDouble()) },
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                extra()
                Text(
                    footnote,
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp),
                )
            }
        },
        confirmButton = { TextButton(onClick = { onRemove(chosen) }, enabled = chosen.isNotEmpty()) { Text(stringResource(R.string.eden_remove_1_s, chosen.size)) } },
        dismissButton = { TextButton(onClick = onKeep) { Text(stringResource(R.string.eden_keep)) } },
    )
}

/** One line of step 1's status: ✓ or ⚠, what, where. */
@Composable
private fun WhereRow(ok: Boolean, what: String, detail: String) {
    Row(verticalAlignment = Alignment.Top, modifier = Modifier.padding(vertical = 1.dp)) {
        Text(if (ok) "✓" else "⚠", color = if (ok) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.tertiary, modifier = Modifier.width(20.dp))
        Text("$what: ", style = MaterialTheme.typography.bodySmall, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
        Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Shown over every screen when a build from Eden finishes: remove Eden's own copy of the game? */
@Composable
fun EdenFreeDialog() {
    val games by EdenFreeOffer.games.collectAsStateWithLifecycle()
    val bases by EdenFreeOffer.bases.collectAsStateWithLifecycle()
    var alsoBase by androidx.compose.runtime.remember(games) { androidx.compose.runtime.mutableStateOf(false) }
    if (games.isEmpty()) return
    OrphansDialog(
        games, onRemove = { EdenFreeOffer.remove(it, alsoBase) }, onKeep = EdenFreeOffer::keep,
        extra = {
            if (bases.isNotEmpty()) Row(
                Modifier.fillMaxWidth().padding(top = 10.dp).handheldClickable(MaterialTheme.shapes.small) { alsoBase = !alsoBase },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                androidx.compose.material3.Checkbox(checked = alsoBase, onCheckedChange = null)
                Column(Modifier.weight(1f).padding(start = 4.dp)) {
                    Text(com.nszconverter.ui.components.plural(R.plurals.eden_also_delete_base_files, bases.size), style = MaterialTheme.typography.titleSmall)
                    Text(
                        bases.values.distinct().joinToString("\n") { java.io.File(it).let { f -> "${f.name} · ${f.length().let { b -> if (b >= 1L shl 30) "%.2f GB".format(b / (1L shl 30).toDouble()) else "%.0f MB".format(b / (1L shl 20).toDouble()) }}" } } +
                            stringResource(R.string.eden_nyour_own_file_the_game_was),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        title = stringResource(R.string.eden_free_title),
        intro = com.nszconverter.ui.components.plural(R.plurals.eden_free_intro, games.size),
        footnote = stringResource(R.string.eden_free_footnote),
    )
}
