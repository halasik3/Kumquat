package com.nszconverter.ui.eden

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
        view.keepScreenOn = state.busy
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
            title = { Text("Queue all games") },
            text = { Text(msg, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = { androidx.compose.material3.TextButton(onClick = viewModel::dismissNotice) { Text("OK") } },
        )
    }
    if (state.unlisted.isEmpty() && state.orphans.isNotEmpty() && state.notice == null) OrphansDialog(state.orphans, onRemove = viewModel::removeOrphans, onKeep = viewModel::keepOrphans)
    if (state.unlisted.isNotEmpty()) com.nszconverter.ui.components.UnlistedDialog(
        state.unlisted,
        title = if (state.unlistedAll) (if (state.unlisted.size == 1) "Queue this game?" else "Queue these ${state.unlisted.size} games?") else null,
        footer = state.allSkipped.takeIf { state.unlistedAll },
        onDoneFull = if (state.unlistedAll) viewModel::queuePlans else null,
        onPickUpdate = if (state.unlistedAll) { app -> pickUpdFor = app; pickUpd.launch(arrayOf("*/*")) } else null,
        onDone = viewModel::answerUnlisted, onCancel = viewModel::cancelUnlisted,
    )

    Scaffold(
        modifier = Modifier.padding(padding),
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text("Eden installs → .nup / .nsz", style = MaterialTheme.typography.titleLarge) },
                navigationIcon = { com.nszconverter.ui.repack.BackArrow(onBack) },
                actions = {
                    IconButton(onClick = { viewModel.refresh(); viewModel.scan() }, enabled = !state.busy) {
                        Icon(Icons.Outlined.Refresh, "Rescan")
                    }
                },
            )
        },
    ) { inner ->
        LazyColumn(
            modifier = Modifier.padding(inner).fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                GuideCard(
                    title = "What's this for?",
                    intro = "Gets back the updates and DLC you installed into Eden, as files other apps can use — for example to build a game in Peanuts Native, " +
                        "or to keep them after uninstalling Eden.",
                    steps = listOf(
                        "Tap your Eden app below and choose \"Use this folder\" at its top level.",
                        "Pick a folder to save to, and how: one .nup (base game + update + DLC in one file), or separate .nsz / .nsp files.",
                        "For one .nup, also pick the base game file — Eden doesn't keep it installed. Then tick what goes in and create.",
                    ),
                    tips = listOf(
                        "Works with any Eden build (stable, nightly, Eden Duo, forks).",
                        "Your prod.keys (Settings) is needed; title keys come from Eden itself (or Settings → Title keys).",
                        "NAND on an SD card (Eden's NAND location setting)? Still tap your Eden app — not the SD card folder. Needs All files access.",
                    ),
                )
            }
            item {
                Card(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large) {
                    Column(Modifier.padding(16.dp)) {
                        Text("1. Your Eden", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Tap your Eden app below. The first time, Android's picker opens on Eden: tap \"Use this folder\" there. " +
                                "If it shows your phone storage instead, tap ☰ (top left), choose Eden, then \"Use this folder\". After that, a tap is enough. " +
                                "Kumquat reads Eden's settings: a NAND you moved (e.g. to an SD card) is found on its own.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (!state.keysOk) {
                            Spacer(Modifier.height(6.dp))
                            Text("prod.keys isn't set up — add it in Settings first.", color = MaterialTheme.colorScheme.error)
                        }
                        Spacer(Modifier.height(8.dp))
                        if (state.providers.isEmpty()) {
                            Text("No Eden app detected — use \"Other folder\".", style = MaterialTheme.typography.bodySmall)
                        }
                        if (state.providers.isNotEmpty()) {
                            Text("Found on this device — tap yours:", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                                    Text("Open ${p.label}", style = MaterialTheme.typography.labelLarge, maxLines = 1)
                                    Text(p.packageName, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                                }
                            }
                        }
                        Row {
                            TextButton(onClick = { pickSource.launch(null) }, enabled = !state.busy) { Text("Other folder") }
                            TextButton(onClick = { pickTitleKeys.launch(arrayOf("*/*")) }, enabled = !state.busy) {
                                Text(if (state.extraTitleKeys) "title.keys added ✓" else "Add title.keys")
                            }
                        }
                        state.sourceLabel?.let {
                            Text("Source: $it", style = MaterialTheme.typography.bodyMedium)
                        }
                        // what Read Eden found where: games (NAND), keys, tickets — each with a fix when missing
                        state.where?.let { w ->
                            Spacer(Modifier.height(6.dp))
                            WhereRow(true, "Games (NAND)", "${w.nand.removePrefix("/storage/")} · ${w.ncas} files")
                            WhereRow(w.keys != null, "Title keys", w.keys ?: "not found — open your Eden app with its button, or add title.keys in Settings")
                            WhereRow(w.ticketSaves > 0, "Tickets", w.tickets ?: "none found (keys come from title.keys only)")
                            if (w.newFolders.isNotEmpty()) {
                                Text("Eden's game folders: ${w.newFolders.joinToString(", ") { it.removePrefix("/storage/") }}", style = MaterialTheme.typography.bodySmall)
                                TextButton(onClick = viewModel::addEdenFolders, enabled = !state.busy) { Text("Search these for base files, updates and DLC too") }
                            }
                        }
                        // NAND picked on an SD card: Eden's keys stay in its app folder — one tap to let Kumquat read them
                        val keysFrom = state.providers.firstOrNull { it.authority != state.sourceUri?.authority }
                        if (state.keysMissing && keysFrom != null) {
                            Spacer(Modifier.height(6.dp))
                            Text("Eden's title keys weren't next to this NAND (they stay in Eden's app folder when the NAND is on an SD card). " +
                                "Tap below and choose \"Use this folder\" on ${keysFrom.label}'s folder — your NAND stays the source.",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
                            FilledTonalButton(onClick = { pickKeysFolder.launch(keysFrom.rootUri) }, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) {
                                Text("Read title keys from ${keysFrom.label}'s folder")
                            }
                        }
                    }
                }
            }

            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        Text("2. Output folder", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            state.outputUri?.let { android.net.Uri.decode(it).substringAfterLast(':').ifEmpty { "/" } } ?: state.defaultDir?.let { "${it.removePrefix("/storage/emulated/0")} (Switch 1 games folder)" } ?: "Not set",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        TextButton(onClick = { pickOutput.launch(null) }, enabled = !state.busy) { Text("Choose…") }
                        Spacer(Modifier.height(6.dp))
                        Text("Save as", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(vertical = 4.dp)) {
                            val mode = if (state.asNup) 2 else if (state.compress) 0 else 1
                            listOf("One .nup", ".nsz", ".nsp").forEachIndexed { i, label ->
                                val m = listOf(2, 0, 1)[i]
                                val on = mode == m
                                val click = { viewModel.setAsNup(m == 2); if (m != 2) viewModel.setCompress(m == 0) }
                                if (on) Button(onClick = click, enabled = !state.busy) { Text(label) }
                                else OutlinedButton(onClick = click, enabled = !state.busy) { Text(label) }
                            }
                        }
                        Text(
                            when {
                                state.asNup -> "Everything in one file: your base game + the update + DLC. Peanuts Native plays it straight away."
                                state.compress -> "Only the updates and DLC, compressed. Eden reads them from a folder (External Content)."
                                else -> "Only the updates and DLC, uncompressed."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (!state.asNup) {
                            Spacer(Modifier.height(6.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf(true to "One file per game", false to "One file each").forEach { (v, label) ->
                                    if (state.combine == v) Button(onClick = { viewModel.setCombine(v) }, enabled = !state.busy) { Text(label) }
                                    else OutlinedButton(onClick = { viewModel.setCombine(v) }, enabled = !state.busy) { Text(label) }
                                }
                            }
                            Text(if (state.combine) "A game's update and all its DLC together in one file." else "A separate file for the update and for each DLC.",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
                                Column(Modifier.weight(1f)) {
                                    Text("Remove from Eden as it goes", style = MaterialTheme.typography.bodyMedium)
                                    Text("Each update / DLC is deleted from Eden as soon as its file is written, so big ones (several GB) don't need room twice. " +
                                        "Close Eden first. Afterwards Eden finds them only if you add the output folder as an External Content folder.",
                                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                androidx.compose.material3.Switch(checked = state.removeFromEden, onCheckedChange = viewModel::setRemoveFromEden, enabled = !state.busy)
                            }
                        }
                        if (state.asNup) {
                            Spacer(Modifier.height(8.dp))
                            if (!state.allFiles) {
                                Text("Needs All files access (Game files → .nup page → Open setting).", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                            }
                            Text("Base game file", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            val base = state.baseTitles.firstOrNull { it.kind == 0 }
                            Text(
                                base?.let { "${it.name.ifEmpty { it.appId.uppercase() }} · ${java.io.File(state.baseFile ?: "").name}" }
                                    ?: "Eden keeps only updates and DLC — pick the game's NSP / NSZ / XCI / XCZ.",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            OutlinedButton(onClick = { pickBase.launch(arrayOf("*/*")) }, enabled = !state.busy) { Text(if (base == null) "Pick base game" else "Change") }
                            if (state.titles.isNotEmpty() && state.allFiles) {
                                Spacer(Modifier.height(6.dp))
                                Text("Several games: one .nup job each for every game in Eden whose base file is in your folders (Switch 1 games folder, Clean up's folders, Download).",
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                OutlinedButton(onClick = { viewModel.queueAllGames() }, enabled = !state.busy && !state.finding) {
                                    Text(if (state.finding) "Looking for base files…" else "Queue all games with a base file")
                                }
                            }
                            if (base != null) {
                                Spacer(Modifier.height(8.dp))
                                Text("Update / DLC files from outside Eden", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text("Optional — e.g. a newer update or DLC you have as NSP / NSZ / XCI / XCZ. Goes in together with Eden's; when both have the same thing, the newer version is used.",
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                val used = state.chosenPackages
                                state.extraTitles.groupBy { it.file }.forEach { (file, ts) ->
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Column(Modifier.weight(1f)) {
                                            Text(java.io.File(file).name, style = MaterialTheme.typography.bodyMedium)
                                            Text(ts.joinToString(" · ") { t ->
                                                val inUse = used.any { it.from == file && it.titleId == t.titleId.lowercase() }
                                                "${if (t.kind == 1) "Update" else "DLC"} ${t.displayVersion.ifEmpty { "v${t.version}" }}" + if (inUse) "" else " (newer one chosen — not used)"
                                            }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        TextButton(onClick = { viewModel.removeExtraFile(file) }, enabled = !state.busy) { Text("Remove") }
                                    }
                                }
                                OutlinedButton(onClick = { pickExtra.launch(arrayOf("*/*")) }, enabled = !state.busy) { Text("Add update / DLC files") }
                                if (state.allFiles) com.nszconverter.ui.components.FoundFiles(state.suggestions, state.finding, viewModel.finderFolders(), !state.busy,
                                    viewModel::addFound, viewModel::addFinderFolder, viewModel::findFiles)
                            }
                            viewModel.peanutsWarning(state)?.let { w -> com.nszconverter.ui.nup.VersionWarning(w) }
                            viewModel.nupName(state)?.let {
                                Spacer(Modifier.height(4.dp))
                                Text("Will be saved as", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                        "3. Pick the base game file above — this game's update and DLC from Eden then show here, ticked.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (state.asNup && state.baseAppId != null && state.visibleTitles.isEmpty() && state.titles.isNotEmpty()) {
                item {
                    Text(if (state.extraTitles.isEmpty()) "Eden has no update or DLC installed for this game — the .nup will hold the base game only (or add files above)." else "Eden has no update or DLC installed for this game — the files added above go in.",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (state.visibleTitles.isNotEmpty()) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(if (state.asNup) "3. What goes in" else "3. Titles", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        TextButton(onClick = { viewModel.selectAll(true) }, enabled = !state.busy) { Text("All") }
                        TextButton(onClick = { viewModel.selectAll(false) }, enabled = !state.busy) { Text("None") }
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
                    !state.keysOk -> "Add prod.keys in Settings first"
                    state.sourceUri == null -> "Step 1: tap your Eden app above"
                    state.busy && state.titles.isEmpty() -> "Reading Eden…"
                    state.titles.isEmpty() && !(state.asNup && state.baseFile != null) -> "Nothing installed found in Eden — see the log below"
                    state.outputUri == null && !(state.asNup && state.defaultDir != null) -> "Step 2: choose an output folder"
                    state.asNup && !state.allFiles -> "Turn on All files access (Repack → Game files → .nup)"
                    state.asNup && state.baseFile == null -> "Pick the base game file"
                    !state.asNup && state.selected.none { id -> state.visibleTitles.any { it.metaId == id } } -> "Tick what to export"
                    else -> null
                }
                Button(
                    onClick = { if (state.asNup) viewModel.exportAsNup() else viewModel.exportSelected() },
                    enabled = !state.busy && reason == null,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                    shape = MaterialTheme.shapes.extraLarge,
                ) {
                    Text(
                        reason ?: if (state.asNup) "Add this game to the queue" else "Export ${state.selected.size} as ${if (state.compress) ".nsz" else ".nsp"}" + if (state.removeFromEden) " and remove from Eden" else "",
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
                Text(t.name.ifEmpty { t.appId }, style = MaterialTheme.typography.titleSmall, maxLines = 1)
                val ver = if (t.displayVersion.isNotEmpty()) "${t.displayVersion} (v${t.version})" else "v${t.version}"
                Text(
                    "${t.type} · ${t.titleId} · $ver · ${t.size.humanBytes()}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (t.missingNcas > 0) {
                    Text("${t.missingNcas} NCA(s) missing from NAND — can't rebuild", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                if (t.missingTitleKeys > 0) {
                    Text(if (t.personalizedKeys > 0) "No usable title key: Eden's ticket for it is personalized (tied to your console). Add your title.keys in Settings → Title keys."
                        else "No title key found — it can't be decrypted. Add your title.keys in Settings → Title keys.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
            when (itemState) {
                ItemState.RUNNING -> CircularProgressIndicator(Modifier.padding(8.dp).width(20.dp).height(20.dp), strokeWidth = 2.dp)
                ItemState.DONE -> Icon(Icons.Outlined.CheckCircle, "Done", tint = MaterialTheme.colorScheme.primary)
                ItemState.FAILED -> Icon(Icons.Outlined.ErrorOutline, "Failed", tint = MaterialTheme.colorScheme.error)
                else -> {}
            }
        }
    }
}

/** Eden still holds updates / DLC of games that are gone: offer to remove them (all ticked). */
@Composable
internal fun OrphansDialog(
    orphans: List<Pair<String, List<EdenTitle>>>, onRemove: (Set<String>) -> Unit, onKeep: () -> Unit,
    title: String = "Remove leftovers from Eden?",
    intro: String = "Eden still has updates / DLC for ${if (orphans.size == 1) "this game" else "these games"}, but the game itself is gone — " +
        "not installed in Eden and not in your folders. Close Eden before removing.",
    footnote: String = "If a game's file is in a folder Kumquat doesn't search, untick it — or add that folder in Settings first.",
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
                                    upd.maxByOrNull { it.version }?.let { "update ${it.displayVersion.ifEmpty { "v${it.version}" }}" },
                                    dlc.takeIf { it > 0 }?.let { "$it DLC" },
                                ).joinToString(" · ") + " · " + titles.sumOf { it.size }.let { b -> if (b >= 1L shl 30) "%.2f GB".format(b / (1L shl 30).toDouble()) else "%.0f MB".format(b / (1L shl 20).toDouble()) },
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
        confirmButton = { TextButton(onClick = { onRemove(chosen) }, enabled = chosen.isNotEmpty()) { Text("Remove ${chosen.size}") } },
        dismissButton = { TextButton(onClick = onKeep) { Text("Keep") } },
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
                    Text("Also delete the base game file${if (bases.size > 1) "s" else ""}", style = MaterialTheme.typography.titleSmall)
                    Text(
                        bases.values.distinct().joinToString("\n") { java.io.File(it).let { f -> "${f.name} · ${f.length().let { b -> if (b >= 1L shl 30) "%.2f GB".format(b / (1L shl 30).toDouble()) else "%.0f MB".format(b / (1L shl 20).toDouble()) }}" } } +
                            "\nYour own file the game was built from — the new file has the game too. Keep it if Eden or another app still loads it.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        title = "Free up space in Eden?",
        intro = "${if (games.size == 1) "This game is" else "These games are"} now in one file each. Eden still has its own copy — " +
            "remove it to get the space back. Keep it if you still play ${if (games.size == 1) "it" else "them"} from Eden's install. Close Eden before removing.",
        footnote = "Your saves stay: Eden keeps them separately from the game files.",
    )
}
