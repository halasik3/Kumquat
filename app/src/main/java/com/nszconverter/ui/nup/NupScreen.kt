package com.nszconverter.ui.nup

import com.nszconverter.R
import androidx.compose.ui.res.stringResource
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Compress
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.SportsEsports
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.TextButton
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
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
import com.nszconverter.ui.components.ToolTile
import com.nszconverter.ui.theme.handheldClickable
import com.nszconverter.util.humanBytes
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NupScreen(padding: PaddingValues, tool: NupTool, onBack: () -> Unit, vm: NupViewModel = hiltViewModel(),
              /** Shown first on the page, with "Build" as its title: the source tabs of [com.nszconverter.ui.repack.AddGamesScreen]. */
              header: (@Composable () -> Unit)? = null) {
    val st by vm.state.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    androidx.compose.runtime.LaunchedEffect(Unit) { if (tool == NupTool.EDIT) vm.takeUpdateOffer(); vm.takeLaunch(tool) }
    if (st.editDlcAsk.isNotEmpty()) androidx.compose.material3.AlertDialog(
        onDismissRequest = { vm.answerDlcAsk(go = false, copyFirst = false) },
        title = { Text(stringResource(R.string.tools_some_dlc_won_t_work_with)) },
        text = {
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.tools_1_s_dlc_inside_need_a, st.editDlcAsk.size, st.editDlcAskNote),
                    style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(8.dp))
                st.editDlcAsk.take(20).forEach { Text("• ${it.name.ifEmpty { it.titleId.uppercase() }} (v${it.version})", style = MaterialTheme.typography.bodySmall) }
                if (st.editDlcAsk.size > 20) Text(stringResource(R.string.tools_and_1_s_more, st.editDlcAsk.size - 20), style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(8.dp))
                Text(stringResource(R.string.tools_keep_a_copy_of_the_original), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(onClick = { vm.answerDlcAsk(go = true, copyFirst = true) }) { Text(stringResource(R.string.tools_keep_a_copy)) } },
        dismissButton = {
            Row {
                TextButton(onClick = { vm.answerDlcAsk(go = false, copyFirst = false) }) { Text(stringResource(R.string.tools_cancel)) }
                TextButton(onClick = { vm.answerDlcAsk(go = true, copyFirst = false) }) { Text(stringResource(R.string.tools_no_copy)) }
            }
        },
    )

    // back from the All files access screen → check again
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) vm.refresh() }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    val view = LocalView.current
    DisposableEffect(st.busy) { view.keepScreenOn = st.busy && com.nszconverter.util.KeepScreen.enabled; onDispose { view.keepScreenOn = false } }

    val pickGame = rememberLauncherForActivityResult(com.nszconverter.util.OpenFilesIn(com.nszconverter.util.StartIn.SWITCH1)) { if (it.isNotEmpty()) vm.pickGameFiles(it) }
    val pickGameOut = rememberLauncherForActivityResult(com.nszconverter.util.OpenFolderIn(com.nszconverter.util.StartIn.SWITCH1)) { it?.let(vm::pickGameOut) }
    val pickFolder = rememberLauncherForActivityResult(com.nszconverter.util.OpenFolderIn(com.nszconverter.util.StartIn.SWITCH2)) { it?.let(vm::pickFolder) }
    val pickFolderOut = rememberLauncherForActivityResult(com.nszconverter.util.OpenFolderIn(com.nszconverter.util.StartIn.SWITCH2)) { it?.let(vm::pickFolderOut) }
    val pickNup = rememberLauncherForActivityResult(com.nszconverter.util.OpenFilesIn(com.nszconverter.util.StartIn.SWITCH1)) { if (it.isNotEmpty()) vm.pickNups(it) }
    val pickEdit = rememberLauncherForActivityResult(com.nszconverter.util.OpenFileIn(com.nszconverter.util.StartIn.SWITCH1)) { it?.let(vm::pickEditNup) }
    val pickEditAdd = rememberLauncherForActivityResult(com.nszconverter.util.OpenFilesIn(com.nszconverter.util.StartIn.SWITCH1)) { if (it.isNotEmpty()) vm.addEditFiles(it) }
    val pickConv = rememberLauncherForActivityResult(com.nszconverter.util.OpenFilesIn(com.nszconverter.util.StartIn.SWITCH1)) { if (it.isNotEmpty()) vm.pickConvFiles(it) }
    val pickToEdenOut = rememberLauncherForActivityResult(com.nszconverter.util.OpenFolderIn(com.nszconverter.util.StartIn.SWITCH1)) { it?.let(vm::pickToEdenOut) }
    val pickEditFolder = rememberLauncherForActivityResult(com.nszconverter.util.OpenFolderIn(com.nszconverter.util.StartIn.SWITCH2)) { it?.let(vm::pickEditFolder) }
    val pickIndexUpd = rememberLauncherForActivityResult(com.nszconverter.util.OpenFileIn(com.nszconverter.util.StartIn.SWITCH1)) { it?.let(vm::pickIndexUpdate) }
    val pickEditBase = rememberLauncherForActivityResult(com.nszconverter.util.OpenFileIn(com.nszconverter.util.StartIn.SWITCH1)) { it?.let(vm::pickEditBase) }

    val red = MaterialTheme.colorScheme.primary
    val blue = MaterialTheme.colorScheme.secondary
    val amber = MaterialTheme.colorScheme.tertiary

    if (st.unlisted.isNotEmpty()) com.nszconverter.ui.components.UnlistedDialog(
        st.unlisted,
        nszNote = if (st.unlistedConv) com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_nsz_note_conv) else com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_nsz_note),
        onDone = vm::answerUnlisted, onCancel = vm::cancelUnlisted,
    )

    Scaffold(
        modifier = Modifier.padding(padding),
        topBar = {
            CenterAlignedTopAppBar(
                title = {
                    Text(
                        if (header != null) stringResource(R.string.repack_add_games) else when (tool) { NupTool.GAME -> stringResource(R.string.tools_game_files); NupTool.FOLDER -> stringResource(R.string.tools_dump_folder); NupTool.COMPRESS -> stringResource(R.string.tools_compress); NupTool.EDIT -> stringResource(R.string.tools_edit); NupTool.TO_EDEN -> stringResource(R.string.tools_convert_files) },
                        style = MaterialTheme.typography.titleLarge,
                    )
                },
                navigationIcon = { com.nszconverter.ui.repack.BackArrow(onBack) },
            )
        },
    ) { inner ->
        LazyColumn(
            modifier = Modifier.padding(inner).readableWidth(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (header != null) item { header() }
            item {
                GuideCard(
                    title = stringResource(R.string.tools_what_s_a_nup),
                    intro = stringResource(R.string.tools_one_file_that_holds_a_whole) +
                        stringResource(R.string.tools_peanuts_native_and_banana_native_play),
                    tips = listOf(
                        stringResource(R.string.tools_switch_1_games_peanuts_native_use),
                        stringResource(R.string.tools_switch_2_dump_folders_banana_native),
                        stringResource(R.string.tools_already_have_a_big_nup_that),
                        stringResource(R.string.tools_files_over_the_size_limit_below),
                    ),
                    startOpen = false,
                )
            }

            if (!st.allFiles) item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer), shape = MaterialTheme.shapes.large) {
                    Column(Modifier.padding(16.dp)) {
                        Text(stringResource(R.string.tools_allow_all_files_access), style = MaterialTheme.typography.titleMedium)
                        Text(stringResource(R.string.tools_needed_to_work_on_game_files), style = MaterialTheme.typography.bodyMedium)
                        Spacer(Modifier.height(10.dp))
                        Button(onClick = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                ctx.startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${ctx.packageName}")))
                            }
                        }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.tools_open_setting)) }
                    }
                }
            }
            // only where this tool needs keys (the same checks as its button): not for dump folders, Compress, a .nup out into a folder, or Edit without added files
            val needsKeys = when (tool) {
                NupTool.GAME -> true
                NupTool.EDIT -> vm.editNeedsKeys(st)
                NupTool.TO_EDEN -> st.convFiles.any { it.ok } && !(st.convNupTo == "folder" && st.convFiles.filter { it.ok }.all { it.isNup })
                else -> false
            }
            if (!st.keysOk && needsKeys) item {
                Text(stringResource(R.string.tools_prod_keys_isn_t_set_up), color = MaterialTheme.colorScheme.error)
            }

            if (st.busy) item { ProgressCard(st, onStop = vm::stop) }

            // ---------------------------------------------------------------- 1
            if (tool == NupTool.GAME) item {
                ToolTile(stringResource(R.string.ui_game_files), stringResource(R.string.ui_switch_1_nup_for_peanuts_nsz), Icons.Outlined.SportsEsports, red) {
                    GuideCard(
                        title = stringResource(R.string.tools_how_to_use),
                        intro = stringResource(R.string.tools_turns_a_game_s_nsp_nsz),
                        steps = listOf(
                            stringResource(R.string.tools_add_the_base_game_and_its),
                            stringResource(R.string.tools_check_the_list_the_update_version),
                            stringResource(R.string.tools_add_to_the_queue_each_game),
                        ),
                        tips = listOf(
                            stringResource(R.string.tools_the_update_already_contains_the_full),
                            stringResource(R.string.tools_turn_on_delete_inputs_when_done),
                        ),
                    )
                    Spacer(Modifier.height(10.dp))
                    if (st.gameTitles.isNotEmpty()) {
                        // per game: DLC made for a newer version than the update going in stay out (locked) until a compatible update is added;
                        // many DLC fold into one row
                        st.gameTitles.groupBy { it.appId.lowercase() }.values.forEach { g ->
                            val upd = g.filter { it.kind == 1 }.maxOfOrNull { it.version } ?: 0L
                            fun verName(v: Long) = st.gameTitles.firstOrNull { it.kind == 1 && it.version == v }?.displayVersion?.ifEmpty { null } ?: "v$v"
                            g.filter { it.kind != 2 }.forEach { t -> TitleRow(t, red, blue, amber, null) }
                            val dlc = g.filter { it.kind == 2 }
                            val locked = dlc.count { it.required > upd }
                            if (dlc.size > 3) {
                                var open by androidx.compose.runtime.saveable.rememberSaveable(g.first().appId) { androidx.compose.runtime.mutableStateOf(false) }
                                Row(Modifier.fillMaxWidth().handheldClickable(MaterialTheme.shapes.medium) { open = !open }.padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Pill("DLC", amber)
                                    Spacer(Modifier.width(8.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(stringResource(R.string.tools_1_s_dlc, dlc.size) + if (locked > 0) stringResource(R.string.tools_1_s_stay_out_need_a, locked) else "", style = MaterialTheme.typography.titleSmall)
                                        Text("${dlc.sumOf { it.size }.humanBytes()} · ${if (open) stringResource(R.string.tools_tap_to_fold) else stringResource(R.string.tools_tap_to_see_them)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    Icon(if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, contentDescription = null)
                                }
                                if (open) dlc.forEach { t -> TitleRow(t, red, blue, amber, t.required.takeIf { it > upd }?.let { verName(it) }, Modifier.padding(start = 24.dp)) }
                            } else dlc.forEach { t -> TitleRow(t, red, blue, amber, t.required.takeIf { it > upd }?.let { verName(it) }) }
                        }
                    } else if (st.gameInputs.isNotEmpty()) Text(stringResource(R.string.tools_reading_1_s_file_s, st.gameInputs.size), style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(onClick = { pickGame.launch(arrayOf("*/*")) }, enabled = !st.busy, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.tools_add_files)) }
                        if (st.gameInputs.isNotEmpty()) OutlinedButton(onClick = vm::clearGame, enabled = !st.busy, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.tools_clear)) }
                    }
                    if (st.gameTitles.isNotEmpty() && st.allFiles) com.nszconverter.ui.components.FoundFiles(vm.gameSuggestions(st), st.finding, vm.finderFolders(), !st.busy,
                        vm::addGameFound, { vm.addFinderFolder(it, NupTool.GAME) }, { vm.findFor(NupTool.GAME) })
                    // updates and DLC installed in Eden: ticked in like files (reading Eden once per run)
                    com.nszconverter.ui.eden.EdenInFiles(
                        appId = st.gameTitles.firstOrNull { it.kind == 0 }?.appId ?: st.gameTitles.map { it.appId }.distinct().singleOrNull(),
                        picked = st.gameEden.map { it.file }.toSet(), inFiles = st.gameTitles, enabled = !st.busy, onToggle = vm::toggleEden)
                    if (st.gameEden.isNotEmpty() && vm.gameGroups(st).none { g -> g.any { it.file.startsWith(com.nszconverter.ui.eden.EDEN_PREFIX) } })
                        Text(stringResource(R.string.files_eden_needs_base), style = MaterialTheme.typography.bodySmall, color = amber)
                    if (st.gameTitles.isNotEmpty()) vm.peanutsWarning(st)?.let { w -> VersionWarning(w) }
                    val groups = vm.gameGroups(st)
                    if (groups.isNotEmpty()) {
                        Spacer(Modifier.height(6.dp))
                        Text(if (groups.size == 1) stringResource(R.string.tools_will_be_saved_as) else com.nszconverter.ui.components.plural(R.plurals.tools_games_one_job_each, groups.size), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        groups.forEach { g ->
                            val n = vm.nameFor(g)
                            if (st.gameOutput != "nsz") Text(n, style = MaterialTheme.typography.titleSmall, color = blue)
                            if (st.gameOutput != "nup") Text("${n.removeSuffix(".nup")}.nsz", style = MaterialTheme.typography.titleSmall, color = blue)
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(stringResource(R.string.tools_make), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("nup" to ".nup", "nsz" to ".nsz", "both" to com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_both)).forEach { (k, label) ->
                            androidx.compose.material3.FilterChip(selected = st.gameOutput == k, onClick = { vm.setGameOutput(k) }, enabled = !st.busy, label = { Text(label) })
                        }
                    }
                    Text(when (st.gameOutput) {
                        "nsz" -> stringResource(R.string.tools_for_eden_one_nsz_with_the)
                        "both" -> stringResource(R.string.tools_a_nup_for_peanuts_native_banana)
                        else -> stringResource(R.string.tools_for_peanuts_native_banana_native)
                    }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutputRow(st.gameOutDir, enabled = !st.busy) { pickGameOut.launch(null) }
                    if (st.gameOutput != "nsz") SwitchRow(stringResource(R.string.ui_keep_the_base_package), stringResource(R.string.ui_only_to_also_play_version_1), st.keepBase, !st.busy, vm::setKeepBase)
                    SwitchRow(stringResource(R.string.ui_delete_inputs_when_done), stringResource(R.string.ui_removes_the_nsp_nsz_xci_files), st.deleteInputs, !st.busy, vm::setDeleteInputs)
                    Spacer(Modifier.height(6.dp))
                    val nGames = vm.gameGroups(st).size
                    CapPicker(st.capMb, !st.busy, vm::setCap)
                    BigButton(if (nGames > 1) stringResource(R.string.ui_add_1_s_games_to_the, nGames) else stringResource(R.string.ui_add_to_the_queue), red, enabled = st.keysOk && st.allFiles && nGames > 0 && st.gameOutDir != null, onClick = { vm.startGame() })
                }
            }

            // ---------------------------------------------------------------- 2
            if (tool == NupTool.FOLDER) item {
                ToolTile(stringResource(R.string.ui_dump_folder), stringResource(R.string.ui_switch_2_for_banana_native), Icons.Outlined.FolderZip, blue) {
                    GuideCard(
                        title = stringResource(R.string.tools_how_to_use),
                        intro = stringResource(R.string.tools_packs_a_dump_folder_base_updates),
                        steps = listOf(
                            stringResource(R.string.tools_pick_the_game_s_dump_folder),
                            stringResource(R.string.tools_leave_free_space_as_it_packs),
                            stringResource(R.string.tools_pack_then_add_the_nup_in),
                        ),
                        tips = listOf(
                            stringResource(R.string.tools_with_free_space_as_it_packs),
                            stringResource(R.string.tools_if_it_stops_battery_app_closed),
                            stringResource(R.string.tools_a_new_update_or_dlc_later),
                        ),
                    )
                    Spacer(Modifier.height(10.dp))
                    st.folders.forEach { Text(stringResource(R.string.tools_folder_1_s, File(it).name), style = MaterialTheme.typography.titleSmall) }
                    st.folderWarning?.let { VersionWarning(it) }
                    if (st.folderResume) Text(stringResource(R.string.tools_an_unfinished_run_was_found_pack), color = amber, style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(onClick = { pickFolder.launch(null) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(if (st.folders.isEmpty()) stringResource(R.string.tools_pick_folder) else stringResource(R.string.tools_add_another)) }
                        if (st.folders.isNotEmpty()) OutlinedButton(onClick = vm::clearFolders, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.tools_clear)) }
                    }
                    OutputRow(st.folderOutDir, enabled = !st.busy) { pickFolderOut.launch(null) }
                    SwitchRow(stringResource(R.string.ui_free_space_as_it_packs), stringResource(R.string.ui_deletes_the_folder_s_files_once), st.folderDelete, !st.busy && !st.folderResume, vm::setFolderDelete)
                    Spacer(Modifier.height(6.dp))
                    CapPicker(st.capMb, !st.busy, vm::setCap)
                    BigButton(if (st.folders.size > 1) stringResource(R.string.ui_add_1_s_folders_to_the, st.folders.size) else if (st.folderResume) stringResource(R.string.ui_continue_packing_add_to_the_queue) else stringResource(R.string.ui_add_to_the_queue), blue, enabled = st.allFiles && st.folders.isNotEmpty() && st.folderOutDir != null, onClick = vm::startFolder)
                }
            }

            // ---------------------------------------------------------------- 3
            if (tool == NupTool.COMPRESS) item {
                ToolTile(stringResource(R.string.ui_compress), stringResource(R.string.ui_shrink_a_raw_nup_in_place), Icons.Outlined.Compress, amber) {
                    GuideCard(
                        title = stringResource(R.string.tools_how_to_use),
                        intro = stringResource(R.string.tools_some_nup_files_are_stored_uncompressed),
                        steps = listOf(
                            stringResource(R.string.tools_pick_the_nup_kumquat_compresses_a),
                            stringResource(R.string.tools_tap_compress_with_enough_free_space),
                            stringResource(R.string.tools_open_the_game_in_peanuts_native),
                        ),
                        tips = listOf(
                            stringResource(R.string.tools_in_place_mode_needs_no_free),
                            stringResource(R.string.tools_peanuts_may_check_the_game_files),
                        ),
                    )
                    Spacer(Modifier.height(10.dp))
                    st.nupFiles.forEach { p ->
                        val info = st.nupInfo[p]
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            com.nszconverter.nup.GameIcon(p, Modifier.padding(end = 10.dp), size = 36.dp)
                            Column(Modifier.weight(1f)) {
                                Text("${File(p).name} · ${File(p).length().humanBytes()}", style = MaterialTheme.typography.titleSmall)
                                if (info != null) Text(
                                    info.line, style = MaterialTheme.typography.bodySmall,
                                    color = if (info.nothing || info.optional) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
                                )
                            }
                            if (info?.optional == true) androidx.compose.material3.Checkbox(checked = p in st.nupForce, onCheckedChange = { vm.toggleForce(p) })
                            IconButton(onClick = { vm.removeNup(p) }) { Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.ui_remove)) }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(onClick = { pickNup.launch(arrayOf("*/*")) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(if (st.nupFiles.isEmpty()) stringResource(R.string.tools_pick_nup_files) else stringResource(R.string.tools_add_more)) }
                        if (st.nupFiles.isNotEmpty()) OutlinedButton(onClick = vm::clearNups, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.tools_clear)) }
                    }
                    OutlinedButton(onClick = vm::findUncompressed, enabled = !st.nupSearching, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(if (st.nupSearching) stringResource(R.string.tools_looking) else stringResource(R.string.tools_find_uncompressed_nups_in_my_folders))
                    }
                    if (st.nupSearchNote.isNotEmpty()) Text(st.nupSearchNote, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(6.dp))
                    val todo = st.nupFiles.count { p -> st.nupInfo[p].let { it?.nothing != true && (it?.optional != true || p in st.nupForce) } }
                    CapPicker(st.capMb, !st.busy, vm::setCap)
                    BigButton(if (todo > 1) stringResource(R.string.ui_add_1_s_to_the_queue, todo) else stringResource(R.string.ui_add_to_the_queue), amber, enabled = st.allFiles && todo > 0, onClick = vm::startCompress)
                }
            }

            // ---------------------------------------------------------------- 5
            if (tool == NupTool.TO_EDEN) item {
                ToolTile(stringResource(R.string.ui_convert_files), stringResource(R.string.ui_nup_nsz_game_file_nup_compress), Icons.Outlined.Compress, red) {
                    GuideCard(
                        title = stringResource(R.string.tools_how_to_use),
                        intro = stringResource(R.string.tools_pick_as_many_files_as_you),
                        steps = listOf(
                            stringResource(R.string.tools_a_nup_one_nsz_for_eden),
                            stringResource(R.string.tools_a_game_s_nsp_nsz_xci),
                            stringResource(R.string.tools_check_the_output_folder_your_switch),
                        ),
                        tips = listOf(
                            stringResource(R.string.tools_several_files_of_one_game_base),
                            stringResource(R.string.tools_the_nsz_made_from_a_nup),
                            stringResource(R.string.tools_needs_free_space_about_the_size),
                        ),
                    )
                    Spacer(Modifier.height(10.dp))
                    if (st.convFiles.any { it.isNup }) {
                        Text(stringResource(R.string.tools_nup_files_become), style = MaterialTheme.typography.labelLarge)
                        Row(Modifier.horizontalScroll(androidx.compose.foundation.rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(selected = st.convNupTo == "nsz", onClick = { vm.setConvNupTo("nsz") }, label = { Text(stringResource(R.string.tools_nsz_for_eden)) }, enabled = !st.busy)
                            FilterChip(selected = st.convNupTo == "split", onClick = { vm.setConvNupTo("split") }, label = { Text(stringResource(R.string.tools_nsz_separate)) }, enabled = !st.busy)
                            FilterChip(selected = st.convNupTo == "folder", onClick = { vm.setConvNupTo("folder") }, label = { Text(stringResource(R.string.tools_a_folder_extract)) }, enabled = !st.busy)
                        }
                        if (st.convNupTo == "split") {
                            Text(stringResource(R.string.tools_nsz_separate_note),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Row(
                                Modifier.fillMaxWidth().handheldClickable(MaterialTheme.shapes.medium, !st.busy) { vm.setNszDlcOnly(!st.nszDlcOnly) }.padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Switch(checked = st.nszDlcOnly, onCheckedChange = null, enabled = !st.busy)
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(stringResource(R.string.tools_nsz_dlc_only), style = MaterialTheme.typography.titleSmall)
                                    Text(stringResource(R.string.tools_nsz_dlc_only_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            Row(
                                Modifier.fillMaxWidth().handheldClickable(MaterialTheme.shapes.medium, !st.busy) { vm.setNszOrigBase(!st.nszOrigBase) }.padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Switch(checked = st.nszOrigBase, onCheckedChange = null, enabled = !st.busy)
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(stringResource(R.string.tools_nsz_orig_base), style = MaterialTheme.typography.titleSmall)
                                    Text(stringResource(R.string.tools_nsz_orig_base_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    st.nszOrigBaseIssue?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = amber) }
                                }
                            }
                        }
                        if (st.convNupTo == "folder") Text(stringResource(R.string.tools_its_files_uncompressed_in_base_updates),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(6.dp))
                    }
                    val games = st.convFiles.count { !it.isNup }
                    if (games > 0) {
                        Text(stringResource(R.string.tools_game_files_nsp_nsz_xci_xcz), style = MaterialTheme.typography.labelLarge)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(selected = st.convMode == "nup", onClick = { vm.setConvMode("nup") }, label = { Text(".nup") }, enabled = !st.busy)
                            FilterChip(selected = st.convMode == "zip", onClick = { vm.setConvMode("zip") }, label = { Text(stringResource(R.string.tools_compress_decompress)) }, enabled = !st.busy)
                            FilterChip(selected = st.convMode == "folder", onClick = { vm.setConvMode("folder") }, label = { Text(stringResource(R.string.tools_games_a_folder)) }, enabled = !st.busy)
                        }
                        if (st.convMode == "folder") Text(stringResource(R.string.tools_games_folder_note),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    // into a folder (a .nup, or game files): the layout and which parts — one set of choices for both
                    if ((st.convNupTo == "folder" && st.convFiles.any { it.isNup }) || (games > 0 && st.convMode == "folder")) {
                        Row(
                            Modifier.fillMaxWidth().handheldClickable(MaterialTheme.shapes.medium, !st.busy) { vm.setExtractMerged(!st.extractMerged) }.padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Switch(checked = st.extractMerged, onCheckedChange = null, enabled = !st.busy)
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(stringResource(R.string.extract_merged), style = MaterialTheme.typography.titleSmall)
                                Text(stringResource(R.string.extract_merged_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        Text(stringResource(R.string.extract_which_parts), style = MaterialTheme.typography.labelLarge)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            val chips = if (st.extractMerged) listOf("game" to R.string.extract_game, "dlc" to R.string.extract_dlc)
                                else listOf("base" to R.string.extract_base, "updates" to R.string.extract_updates, "dlc" to R.string.extract_dlc)
                            chips.forEach { (k, r) ->
                                val on = if (k == "game") "base" in st.extractParts || "updates" in st.extractParts else k in st.extractParts
                                FilterChip(selected = on, onClick = { vm.toggleExtractPart(k) }, label = { Text(stringResource(r)) }, enabled = !st.busy)
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                    }
                    st.convFiles.forEach { f ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("${File(f.path).name} · ${File(f.path).length().humanBytes()}", style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                val what = when {
                                    f.isNup -> (if (st.convNupTo == "folder") "→ " + com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_folder_lc) + " · " else "→ .nsz · ") + f.info
                                    st.convMode == "folder" -> "→ " + com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_folder_lc) + " · " + f.info
                                    st.convMode == "zip" -> "→ " + com.nszconverter.util.Formats.outputName(File(f.path).name).substringAfterLast('.').let { "." + it } + (if (f.ok) " · ${f.info}" else "")
                                    else -> (if (f.game) "→ .nup · " else "") + f.info
                                }
                                Text(what, style = MaterialTheme.typography.bodySmall, color = if (f.ok) MaterialTheme.colorScheme.onSurfaceVariant else amber)
                            }
                            IconButton(onClick = { vm.removeConvFile(f.path) }, enabled = !st.busy) { Icon(Icons.Outlined.Close, stringResource(R.string.ui_remove)) }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(onClick = { pickConv.launch(arrayOf("*/*")) }, enabled = !st.busy, modifier = Modifier.heightIn(min = 48.dp)) { Text(if (st.convFiles.isEmpty()) stringResource(R.string.tools_pick_files) else stringResource(R.string.tools_add_more)) }
                        if (st.convFiles.isNotEmpty()) TextButton(onClick = vm::clearConvFiles, enabled = !st.busy) { Text(stringResource(R.string.tools_clear)) }
                    }
                    OutputRow(st.toEdenOut, enabled = !st.busy) { pickToEdenOut.launch(null) }
                    Spacer(Modifier.height(6.dp))
                    val n = st.convFiles.count { it.ok }
                    if (st.convMode == "nup") CapPicker(st.capMb, !st.busy, vm::setCap)
                    BigButton(if (n > 1) stringResource(R.string.ui_add_1_s_files_to_the, n) else stringResource(R.string.ui_add_to_the_queue), red,
                        // a .nup out into a folder is only unpacking (nothing to decrypt): no keys needed for that, e.g. Switch 2 games
                        enabled = !st.busy && st.allFiles && (st.keysOk || (st.convNupTo == "folder" && st.convFiles.filter { it.ok }.all { it.isNup })) && n > 0 && st.toEdenOut != null &&
                            !(st.extractParts.isEmpty() && ((st.convNupTo == "folder" && st.convFiles.any { it.isNup }) || (st.convMode == "folder" && st.convFiles.any { !it.isNup }))),
                        onClick = { vm.startConvert() })
                }
            }

            // ---------------------------------------------------------------- 4
            if (tool == NupTool.EDIT) item {
                ToolTile(stringResource(R.string.ui_edit), stringResource(R.string.ui_add_an_update_or_dlc_remove), Icons.Outlined.Layers, blue) {
                    GuideCard(
                        title = stringResource(R.string.tools_how_to_use),
                        intro = stringResource(R.string.tools_changes_what_s_inside_a_nup),
                        steps = listOf(
                            stringResource(R.string.tools_pick_the_nup_its_packages_are),
                            stringResource(R.string.tools_untick_what_to_remove_an_old),
                            stringResource(R.string.tools_adding_an_update_from_nsp_nsz),
                            stringResource(R.string.tools_switch_2_or_any_nup_add),
                            stringResource(R.string.tools_apply_the_file_is_renamed_to),
                        ),
                    )
                    Spacer(Modifier.height(8.dp))
                    GuideCard(
                        title = stringResource(R.string.tools_how_editing_works_read_before_you),
                        intro = stringResource(R.string.tools_editing_changes_the_nup_itself_in),
                        steps = listOf(
                            stringResource(R.string.tools_adding_the_new_update_or_dlc),
                            stringResource(R.string.tools_an_update_holds_only_what_changed),
                            stringResource(R.string.tools_removing_the_package_is_taken_out),
                            stringResource(R.string.tools_the_first_edit_makes_room_at),
                            stringResource(R.string.tools_every_step_is_written_to_a),
                        ),
                        tips = listOf(
                            stringResource(R.string.tools_an_nsz_made_by_kumquat_can),
                            stringResource(R.string.tools_for_a_file_you_can_t),
                        ),
                        startOpen = false,
                    )
                    Spacer(Modifier.height(10.dp))
                    st.editFile?.let {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            com.nszconverter.nup.GameIcon(it, Modifier.padding(end = 10.dp), size = 44.dp)
                            Text("${File(it).name} · ${File(it).length().humanBytes()}", style = MaterialTheme.typography.titleSmall)
                        }
                    }
                    if (st.editResume) Text(stringResource(R.string.tools_an_unfinished_edit_was_found_continue), color = amber, style = MaterialTheme.typography.bodySmall)
                    FilledTonalButton(onClick = { pickEdit.launch(arrayOf("*/*")) }, enabled = !st.busy, modifier = Modifier.heightIn(min = 48.dp)) { Text(if (st.editFile == null) stringResource(R.string.tools_pick_nup_or_nsz) else stringResource(R.string.tools_pick_another)) }
                    vm.matchingName(st)?.let { m ->
                        Spacer(Modifier.height(6.dp))
                        Text(stringResource(R.string.tools_the_file_s_name_doesn_t), style = MaterialTheme.typography.bodySmall, color = amber)
                        OutlinedButton(onClick = vm::renameToMatch, enabled = !st.busy) { Text(stringResource(R.string.tools_rename_to_1_s, m), maxLines = 2) }
                    }
                    st.editComp?.takeIf { !st.editIsNsz }?.let { c ->
                        Spacer(Modifier.height(6.dp))
                        Text(
                            if (c.nothing) c.line else stringResource(R.string.tools_1_s_use_compress, c.line),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (st.editPkgs.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Text(stringResource(R.string.tools_inside_untick_to_remove), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        // DLC folded into one row when there are several (Smash has 99): tap the row to open, the switch keeps / removes them all
                        val dlcs = st.editPkgs.filter { it.kind == 2 }
                        var dlcOpen by androidx.compose.runtime.saveable.rememberSaveable(st.editFile) { androidx.compose.runtime.mutableStateOf(false) }
                        val fold = dlcs.size > 3
                        val newUpd = st.editAdd.any { it.kind == 1 }   // an update going in: the old one's data it shares stays
                        (st.editPkgs.filter { it.kind != 2 || !fold }).forEach { p -> PkgRow(p, p.index !in st.editRemove, !st.busy, red, blue, amber, replaced = p.kind == 1 && newUpd,
                            program = if (st.editPrograms > 1) st.editProgramOf[p.index] else null) { vm.toggleRemove(p.index) } }
                        if (fold) {
                            val kept = dlcs.count { it.index !in st.editRemove }
                            Row(
                                Modifier.fillMaxWidth().handheldClickable(MaterialTheme.shapes.medium, !st.busy) { dlcOpen = !dlcOpen }.padding(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                androidx.compose.material3.TriStateCheckbox(
                                    state = when (kept) { dlcs.size -> androidx.compose.ui.state.ToggleableState.On; 0 -> androidx.compose.ui.state.ToggleableState.Off; else -> androidx.compose.ui.state.ToggleableState.Indeterminate },
                                    onClick = { vm.setRemove(dlcs.map { it.index }, remove = kept == dlcs.size) }, enabled = !st.busy,
                                )
                                Spacer(Modifier.width(6.dp))
                                Pill("DLC", amber)
                                Spacer(Modifier.width(8.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(stringResource(R.string.tools_1_s_dlc, dlcs.size) + if (kept < dlcs.size) stringResource(R.string.tools_1_s_kept, kept) else "", style = MaterialTheme.typography.titleSmall)
                                    Text("${dlcs.sumOf { it.size }.humanBytes()} · ${if (dlcOpen) stringResource(R.string.tools_tap_to_fold) else stringResource(R.string.tools_tap_to_see_them)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Icon(if (dlcOpen) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, contentDescription = null)
                            }
                            if (dlcOpen) dlcs.forEach { p -> PkgRow(p, p.index !in st.editRemove, !st.busy, red, blue, amber, Modifier.padding(start = 24.dp)) { vm.toggleRemove(p.index) } }
                        }
                        if (false) st.editPkgs.forEach { p ->
                            val keep = p.index !in st.editRemove
                            Row(
                                Modifier.fillMaxWidth().handheldClickable(MaterialTheme.shapes.medium, !st.busy) { vm.toggleRemove(p.index) }.padding(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Switch(checked = keep, onCheckedChange = null, enabled = !st.busy)
                                Spacer(Modifier.width(10.dp))
                                Pill(when (p.kind) { 0 -> com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_kind_base); 1 -> com.nszconverter.util.Tr.s(com.nszconverter.R.string.library_update); else -> "DLC" }, when (p.kind) { 0 -> red; 1 -> blue; else -> amber })
                                Spacer(Modifier.width(8.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(p.display.ifEmpty { "v${p.version}" } + if (p.kind == 2) " · ${p.titleId.uppercase()}" else "",
                                        style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("${p.size.humanBytes()}${if (!keep) " · " + stringResource(R.string.tools_will_be_removed) else ""}", style = MaterialTheme.typography.bodySmall,
                                        color = if (keep) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                        // a Switch 2 Edition: the Switch 1 game and the Switch 2 program, two base packages; some apps take one only
                        if (st.editPrograms > 1 && !st.editIsNsz) {
                            Spacer(Modifier.height(6.dp))
                            Row(
                                Modifier.fillMaxWidth().handheldClickable(MaterialTheme.shapes.medium, !st.busy) { vm.setEditMerge(!st.editMerge) }.padding(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Switch(checked = st.editMerge, onCheckedChange = null, enabled = !st.busy)
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(stringResource(R.string.edit_merge_programs), style = MaterialTheme.typography.titleSmall)
                                    Text(stringResource(R.string.edit_merge_programs_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        if (st.editAdd.isNotEmpty()) {
                            Text(stringResource(R.string.tools_to_add), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            val newUpd = vm.editNewUpdate(st)
                            st.editAdd.forEach { t ->
                                val lockedOut = t.kind == 2 && t.required > newUpd
                                Row(Modifier.padding(vertical = 3.dp).then(if (lockedOut) Modifier.alpha(0.5f) else Modifier), verticalAlignment = Alignment.CenterVertically) {
                                    Pill(t.kindLabel, if (t.kind == 1) blue else amber)
                                    Spacer(Modifier.width(8.dp))
                                    Text(if (lockedOut) stringResource(R.string.tools_1_s_needs_update_v_2, t.titleId.uppercase(), t.required)
                                         else "${t.displayVersion.ifEmpty { "v${t.version}" }} · ${File(t.file).name}", style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilledTonalButton(onClick = { pickEditAdd.launch(arrayOf("*/*")) }, enabled = !st.busy, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.tools_add_update_dlc_files)) }
                            if (st.editAdd.isNotEmpty()) OutlinedButton(onClick = vm::clearEditAdds, enabled = !st.busy, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.tools_clear)) }
                        }
                        OutlinedButton(onClick = { pickEditFolder.launch(null) }, enabled = !st.busy && !st.editIsNsz, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.tools_add_a_dump_folder_switch_2)) }
                        Text(stringResource(R.string.tools_nsp_nsz_xci_xcz_a_nup),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (st.allFiles) com.nszconverter.ui.components.FoundFiles(vm.editSuggestions(st), st.finding, vm.finderFolders(), !st.busy,
                            vm::addEditFound, { vm.addFinderFolder(it, NupTool.EDIT) }, { vm.findFor(NupTool.EDIT) })
                        // always shown: adding an update needs it (picking it together with the update in Add works too)
                        Spacer(Modifier.height(6.dp))
                        val needBase = st.editAdd.any { it.kind == 1 && it.file != st.editSrc } && !st.editIndexReady
                        Text(stringResource(R.string.tools_base_game_file_for_updates),
                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(st.editBase?.let { File(it).name } ?: if (needBase) stringResource(R.string.tools_not_picked_needed_for_the_update) else stringResource(R.string.tools_not_picked),
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (st.editBase == null && needBase) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                        OutlinedButton(onClick = { pickEditBase.launch(arrayOf("*/*")) }, enabled = !st.busy) { Text(if (st.editBase == null) stringResource(R.string.tools_pick_base_game_file) else stringResource(R.string.tools_change_base_game_file)) }
                        // updates without the base file: an index of the update this .nup holds
                        st.editHasUpd?.let { (_, v) ->
                            Spacer(Modifier.height(4.dp))
                            if (st.editIndexReady) Text(stringResource(R.string.tools_indexed_updates_need_no_base_file),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
                            else {
                                Text(stringResource(R.string.tools_no_base_pick_this_nup_s, v),
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                OutlinedButton(onClick = { pickIndexUpd.launch(arrayOf("*/*")) }, enabled = !st.busy) { Text(stringResource(R.string.tools_pick_that_update_file)) }
                            }
                            if (st.editIndexNote.isNotEmpty()) Text(st.editIndexNote, style = MaterialTheme.typography.bodySmall)
                        }
                        vm.editWarning(st)?.let { VersionWarning(it) }
                        vm.editNewName(st)?.let {
                            Spacer(Modifier.height(4.dp))
                            Text(stringResource(R.string.tools_will_be_named), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(it, style = MaterialTheme.typography.titleSmall, color = blue)
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    // always says what's still missing instead of just staying grey
                    val missing = when {
                        st.busy -> null
                        !st.allFiles -> com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_n_allfiles)
                        st.editFile == null -> com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_n_pick_nup)
                        st.editResume -> null
                        st.editPkgs.isEmpty() -> com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_n_reading)
                        st.editAdd.isEmpty() && st.editRemove.isEmpty() && !st.editMerge -> com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_n_add_or_untick)
                        vm.editNeedsBase(st) -> com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_n_pick_base)
                        !st.keysOk && vm.editNeedsKeys(st) -> com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_n_add_keys)
                        else -> null
                    }
                    CapPicker(st.capMb, !st.busy, vm::setCap)
                    BigButton(
                        missing ?: if (st.editResume) stringResource(R.string.ui_continue_editing) else stringResource(R.string.ui_apply_changes), blue,
                        enabled = !st.busy && missing == null,
                        onClick = vm::startEdit,
                    )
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
}

@Composable
private fun ProgressCard(st: NupUiState, onStop: () -> Unit) {
    Card(shape = MaterialTheme.shapes.large, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(st.phase.ifEmpty { stringResource(R.string.tools_working) } + if (st.progress > 0f) "  ${(st.progress * 100).toInt()}%" else "", style = MaterialTheme.typography.titleMedium)
                    if (st.detail.isNotEmpty()) Text(st.detail, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                OutlinedButton(onClick = onStop, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.tools_stop)) }
            }
            Spacer(Modifier.height(10.dp))
            if (st.progress > 0f) LinearProgressIndicator(progress = { st.progress }, modifier = Modifier.fillMaxWidth().height(8.dp))
            else LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(8.dp))
            Text(stringResource(R.string.tools_keep_the_app_open_the_screen), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
        }
    }
}

@Composable
internal fun VersionWarning(text: String) {
    Card(
        Modifier.fillMaxWidth().padding(vertical = 6.dp),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.15f)),
    ) {
        Row(Modifier.padding(12.dp)) {
            androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Outlined.WarningAmber, null, tint = MaterialTheme.colorScheme.tertiary)
            Spacer(Modifier.width(10.dp))
            Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
        }
    }
}

@Composable
private fun Pill(text: String, color: Color) {
    Card(shape = MaterialTheme.shapes.extraLarge, colors = CardDefaults.cardColors(containerColor = color.copy(alpha = 0.2f))) {
        Text(text, color = color, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp))
    }
}

@Composable
private fun OutputRow(dir: String?, enabled: Boolean, onPick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(top = 8.dp).handheldClickable(MaterialTheme.shapes.medium, enabled, onPick).padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.tools_save_to), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(dir?.removePrefix(stringResource(R.string.tools_storage_emulated_0))?.ifEmpty { "/" } ?: stringResource(R.string.tools_choose_a_folder), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(stringResource(R.string.tools_change), color = MaterialTheme.colorScheme.secondary, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun SwitchRow(title: String, sub: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).handheldClickable(MaterialTheme.shapes.medium, enabled) { onChange(!checked) }.padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

/** A title in a file list; [needs]: a DLC that stays out, locked, until an update this new (or newer) goes in. */
@Composable
private fun TitleRow(t: GameTitle, red: Color, blue: Color, amber: Color, needs: String?, modifier: Modifier = Modifier) {
    val dim = needs != null
    Row(modifier.fillMaxWidth().padding(vertical = 3.dp).then(if (dim) Modifier.alpha(0.5f) else Modifier), verticalAlignment = Alignment.CenterVertically) {
        Pill(t.kindLabel, when (t.kind) { 0 -> red; 1 -> blue; else -> amber })
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            // DLC: their proper title (looked up once, see DlcNames), not the game's name again
            val dlcNames by com.nszconverter.nup.DlcNames.names.collectAsStateWithLifecycle()
            val ctx = androidx.compose.ui.platform.LocalContext.current
            if (t.kind == 2) androidx.compose.runtime.LaunchedEffect(t.titleId) { com.nszconverter.nup.DlcNames.request(ctx, listOf(t.titleId)) }
            Text(if (t.kind == 2) com.nszconverter.nup.DlcNames.label(dlcNames, t.titleId, t.name) else t.name.ifEmpty { t.titleId.uppercase() },
                style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(if (needs != null) stringResource(R.string.tools_needs_update_1_s, needs) else "${t.titleId.uppercase()} · ${t.displayVersion.ifEmpty { "v${t.version}" }} · ${t.size.humanBytes()} · ${File(t.file).name}",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun PkgRow(p: NupPkg, keep: Boolean, enabled: Boolean, red: Color, blue: Color, amber: Color, modifier: Modifier = Modifier, replaced: Boolean = false,
                   /** In a .nup of several programs (a Switch 2 Edition): which one this base / update belongs to. */
                   program: Int? = null, onToggle: () -> Unit) {
    Row(
        modifier.fillMaxWidth().handheldClickable(MaterialTheme.shapes.medium, enabled, onToggle).padding(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Switch(checked = keep, onCheckedChange = null, enabled = enabled)
        Spacer(Modifier.width(10.dp))
        Pill(when (p.kind) { 0 -> com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_kind_base); 1 -> com.nszconverter.util.Tr.s(com.nszconverter.R.string.library_update); else -> "DLC" }, when (p.kind) { 0 -> red; 1 -> blue; else -> amber })
        if (program != null && p.kind != 2) {
            Spacer(Modifier.width(6.dp))
            Pill(if (program == 0) stringResource(R.string.edit_program_switch1) else stringResource(R.string.edit_program_switch2), if (program == 0) blue else red)
        }
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            val dlcNames by com.nszconverter.nup.DlcNames.names.collectAsStateWithLifecycle()
            val ctx = androidx.compose.ui.platform.LocalContext.current
            if (p.kind == 2) androidx.compose.runtime.LaunchedEffect(p.titleId) { com.nszconverter.nup.DlcNames.request(ctx, listOf(p.titleId)) }
            Text(if (p.kind == 2) com.nszconverter.nup.DlcNames.label(dlcNames, p.titleId, p.name) else p.display.ifEmpty { "v${p.version}" },
                style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            // an update in a .nup holds the whole game; swapped for another, only what changed goes (shared data stays)
            Text(when { keep -> p.size.humanBytes(); replaced -> stringResource(R.string.tools_replaced_by_the_new_update_shared); else -> stringResource(R.string.tools_1_s_will_be_removed, p.size.humanBytes()) },
                style = MaterialTheme.typography.bodySmall,
                color = if (keep) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
private fun CapPicker(capMb: Int, enabled: Boolean, onSet: (Int) -> Unit) {
    Column(Modifier.padding(top = 6.dp, bottom = 4.dp)) {
        Text(stringResource(R.string.tools_compression_size_limit_1_s_mb, capMb), style = MaterialTheme.typography.titleSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
            listOf(32, 64, 128).forEach { mb ->
                if (capMb == mb) Button(onClick = { onSet(mb) }, enabled = enabled) { Text(stringResource(R.string.tools_1_s_mb, mb)) }
                else OutlinedButton(onClick = { onSet(mb) }, enabled = enabled) { Text(stringResource(R.string.tools_1_s_mb, mb)) }
            }
        }
    }
}

@Composable
private fun BigButton(text: String, color: Color, enabled: Boolean, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
        shape = MaterialTheme.shapes.extraLarge,
        colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = color, contentColor = MaterialTheme.colorScheme.background),
    ) { Text(text, style = MaterialTheme.typography.labelLarge) }
}
