package com.nszconverter.ui.nup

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
fun NupScreen(padding: PaddingValues, tool: NupTool, onBack: () -> Unit, vm: NupViewModel = hiltViewModel()) {
    val st by vm.state.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    androidx.compose.runtime.LaunchedEffect(Unit) { if (tool == NupTool.EDIT) vm.takeUpdateOffer(); vm.takeLaunch(tool) }
    if (st.editDlcAsk.isNotEmpty()) androidx.compose.material3.AlertDialog(
        onDismissRequest = { vm.answerDlcAsk(go = false, copyFirst = false) },
        title = { Text("Some DLC won't work with this version") },
        text = {
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                Text("${st.editDlcAsk.size} DLC inside need a newer game version than ${st.editDlcAskNote}. Left in, the game may not start, so they'll be taken out. Their files in your folders stay.",
                    style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(8.dp))
                st.editDlcAsk.take(20).forEach { Text("• ${it.name.ifEmpty { it.titleId.uppercase() }} (v${it.version})", style = MaterialTheme.typography.bodySmall) }
                if (st.editDlcAsk.size > 20) Text("… and ${st.editDlcAsk.size - 20} more", style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(8.dp))
                Text("Keep a copy of the original .nup first? It needs as much free space as the .nup.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(onClick = { vm.answerDlcAsk(go = true, copyFirst = true) }) { Text("Keep a copy") } },
        dismissButton = {
            Row {
                TextButton(onClick = { vm.answerDlcAsk(go = false, copyFirst = false) }) { Text("Cancel") }
                TextButton(onClick = { vm.answerDlcAsk(go = true, copyFirst = false) }) { Text("No copy") }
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
    DisposableEffect(st.busy) { view.keepScreenOn = st.busy; onDispose { view.keepScreenOn = false } }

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
        nszNote = if (st.unlistedConv) "the file compressed for Eden instead (an .nsp / .xci becomes .nsz / .xcz; an .nsz / .xcz stays as it is)" else "a .nsz for Eden (game, update and DLC in one file)",
        onDone = vm::answerUnlisted, onCancel = vm::cancelUnlisted,
    )

    Scaffold(
        modifier = Modifier.padding(padding),
        topBar = {
            CenterAlignedTopAppBar(
                title = {
                    Text(
                        when (tool) { NupTool.GAME -> "Game files"; NupTool.FOLDER -> "Dump folder"; NupTool.COMPRESS -> "Compress"; NupTool.EDIT -> "Edit"; NupTool.TO_EDEN -> "Convert files" },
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
            item {
                GuideCard(
                    title = "What's a .nup?",
                    intro = "One file that holds a whole game: base, update and DLC, already decrypted and compressed file by file. " +
                        "Peanuts Native and Banana Native play a .nup straight away — no import step, so no second copy of the game on your storage.",
                    tips = listOf(
                        "Switch 1 games (Peanuts Native): use \"Game files\".",
                        "Switch 2 dump folders (Banana Native): use \"Dump folder\".",
                        "Already have a big .nup that Peanuts made? \"Compress a .nup\" shrinks it, even with no free space.",
                        "Files over the size limit below stay uncompressed: the game loads a compressed file whole into RAM.",
                    ),
                    startOpen = false,
                )
            }

            if (!st.allFiles) item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer), shape = MaterialTheme.shapes.large) {
                    Column(Modifier.padding(16.dp)) {
                        Text("Allow All files access", style = MaterialTheme.typography.titleMedium)
                        Text("Needed to work on game files where they are.", style = MaterialTheme.typography.bodyMedium)
                        Spacer(Modifier.height(10.dp))
                        Button(onClick = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                ctx.startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${ctx.packageName}")))
                            }
                        }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Open setting") }
                    }
                }
            }
            if (!st.keysOk) item {
                Text("prod.keys isn't set up — add it in Settings (needed for Game files).", color = MaterialTheme.colorScheme.error)
            }

            if (st.busy) item { ProgressCard(st, onStop = vm::stop) }

            // ---------------------------------------------------------------- 1
            if (tool == NupTool.GAME) item {
                ToolTile("Game files", "Switch 1 · .nup for Peanuts, .nsz for Eden", Icons.Outlined.SportsEsports, red) {
                    GuideCard(
                        title = "How to use",
                        intro = "Turns a game's NSP / NSZ / XCI / XCZ files — base, update and DLC — into one compressed .nup.",
                        steps = listOf(
                            "Add the base game and its update and DLC files (the ones exported from Eden work too). Several games at once are fine — they're sorted by game.",
                            "Check the list: the update version you want for each game.",
                            "Add to the queue: each game becomes one job in the Queue tab and runs in the background.",
                        ),
                        tips = listOf(
                            "The update already contains the full game data, so by default the base game's own files are left out of the .nup — it's smaller and plays the updated game.",
                            "Turn on \"Delete inputs when done\" to free the space of the NSP/NSZ files once the .nup is finished.",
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
                                        Text("${dlc.size} DLC" + if (locked > 0) " · $locked stay out (need a newer update)" else "", style = MaterialTheme.typography.titleSmall)
                                        Text("${dlc.sumOf { it.size }.humanBytes()} · ${if (open) "tap to fold" else "tap to see them"}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    Icon(if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, contentDescription = null)
                                }
                                if (open) dlc.forEach { t -> TitleRow(t, red, blue, amber, t.required.takeIf { it > upd }?.let { verName(it) }, Modifier.padding(start = 24.dp)) }
                            } else dlc.forEach { t -> TitleRow(t, red, blue, amber, t.required.takeIf { it > upd }?.let { verName(it) }) }
                        }
                    } else if (st.gameInputs.isNotEmpty()) Text("Reading ${st.gameInputs.size} file(s)…", style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(onClick = { pickGame.launch(arrayOf("*/*")) }, enabled = !st.busy, modifier = Modifier.heightIn(min = 48.dp)) { Text("Add files") }
                        if (st.gameInputs.isNotEmpty()) OutlinedButton(onClick = vm::clearGame, enabled = !st.busy, modifier = Modifier.heightIn(min = 48.dp)) { Text("Clear") }
                    }
                    if (st.gameTitles.isNotEmpty() && st.allFiles) com.nszconverter.ui.components.FoundFiles(vm.gameSuggestions(st), st.finding, vm.finderFolders(), !st.busy,
                        vm::addGameFound, { vm.addFinderFolder(it, NupTool.GAME) }, { vm.findFor(NupTool.GAME) })
                    if (st.gameTitles.isNotEmpty()) vm.peanutsWarning(st)?.let { w -> VersionWarning(w) }
                    val groups = vm.gameGroups(st)
                    if (groups.isNotEmpty()) {
                        Spacer(Modifier.height(6.dp))
                        Text(if (groups.size == 1) "Will be saved as" else "${groups.size} games — one job each", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        groups.forEach { g ->
                            val n = vm.nameFor(g)
                            if (st.gameOutput != "nsz") Text(n, style = MaterialTheme.typography.titleSmall, color = blue)
                            if (st.gameOutput != "nup") Text("${n.removeSuffix(".nup")}.nsz", style = MaterialTheme.typography.titleSmall, color = blue)
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text("Make", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("nup" to ".nup", "nsz" to ".nsz", "both" to "Both").forEach { (k, label) ->
                            androidx.compose.material3.FilterChip(selected = st.gameOutput == k, onClick = { vm.setGameOutput(k) }, enabled = !st.busy, label = { Text(label) })
                        }
                    }
                    Text(when (st.gameOutput) {
                        "nsz" -> "For Eden: one .nsz with the game, update and DLC."
                        "both" -> "A .nup for Peanuts Native / Banana Native and an .nsz for Eden (twice the space)."
                        else -> "For Peanuts Native / Banana Native."
                    }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutputRow(st.gameOutDir, enabled = !st.busy) { pickGameOut.launch(null) }
                    if (st.gameOutput != "nsz") SwitchRow("Keep the base package", "Only to also play version 1.0 from the .nup", st.keepBase, !st.busy, vm::setKeepBase)
                    SwitchRow("Delete inputs when done", "Removes the NSP/NSZ/XCI files once it's finished", st.deleteInputs, !st.busy, vm::setDeleteInputs)
                    Spacer(Modifier.height(6.dp))
                    val nGames = vm.gameGroups(st).size
                    CapPicker(st.capMb, !st.busy, vm::setCap)
                    BigButton(if (nGames > 1) "Add $nGames games to the queue" else "Add to the queue", red, enabled = st.keysOk && st.allFiles && nGames > 0 && st.gameOutDir != null, onClick = { vm.startGame() })
                }
            }

            // ---------------------------------------------------------------- 2
            if (tool == NupTool.FOLDER) item {
                ToolTile("Dump folder", "Switch 2 · for Banana Native", Icons.Outlined.FolderZip, blue) {
                    GuideCard(
                        title = "How to use",
                        intro = "Packs a dump folder (base/, updates/<version>/, dlc/…, each with exefs/ and romfs/) into one compressed .nup.",
                        steps = listOf(
                            "Pick the game's dump folder (the one holding base/).",
                            "Leave \"Free space as it packs\" on if your storage can't hold the folder and the .nup at once.",
                            "Pack, then add the .nup in Banana Native (or Peanuts Native for a Switch 1 dump folder).",
                        ),
                        tips = listOf(
                            "With \"Free space as it packs\", each file is deleted only after its copy in the .nup is safely written, so you never need room for both.",
                            "If it stops (battery, app closed, Stop), pick the same folder again and tap Pack: it continues where it left off.",
                            "A new update or DLC later: dump just that, then Edit a .nup → Add a dump folder (Switch 2). No need to pack the whole game again.",
                        ),
                    )
                    Spacer(Modifier.height(10.dp))
                    st.folders.forEach { Text("Folder: ${File(it).name}", style = MaterialTheme.typography.titleSmall) }
                    st.folderWarning?.let { VersionWarning(it) }
                    if (st.folderResume) Text("An unfinished run was found — Pack continues it.", color = amber, style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(onClick = { pickFolder.launch(null) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(if (st.folders.isEmpty()) "Pick folder" else "Add another") }
                        if (st.folders.isNotEmpty()) OutlinedButton(onClick = vm::clearFolders, modifier = Modifier.heightIn(min = 48.dp)) { Text("Clear") }
                    }
                    OutputRow(st.folderOutDir, enabled = !st.busy) { pickFolderOut.launch(null) }
                    SwitchRow("Free space as it packs", "Deletes the folder's files once each is in the .nup", st.folderDelete, !st.busy && !st.folderResume, vm::setFolderDelete)
                    Spacer(Modifier.height(6.dp))
                    CapPicker(st.capMb, !st.busy, vm::setCap)
                    BigButton(if (st.folders.size > 1) "Add ${st.folders.size} folders to the queue" else if (st.folderResume) "Continue packing (add to the queue)" else "Add to the queue", blue, enabled = st.allFiles && st.folders.isNotEmpty() && st.folderOutDir != null, onClick = vm::startFolder)
                }
            }

            // ---------------------------------------------------------------- 3
            if (tool == NupTool.COMPRESS) item {
                ToolTile("Compress", "Shrink a raw .nup in place", Icons.Outlined.Compress, amber) {
                    GuideCard(
                        title = "How to use",
                        intro = "Some .nup files are stored uncompressed — for example the ones Peanuts Native writes when it imports an NSP / NSZ / XCI. This compresses one you have, so it takes less space.",
                        steps = listOf(
                            "Pick the .nup. Kumquat compresses a small sample of it first and estimates what you'd save. At least 500 MB or 15 % of the file: it's queued. Less: tick it to compress anyway. Already compressed: skipped.",
                            "Tap Compress. With enough free space it writes a copy, then swaps it in; without, it compresses inside the file itself.",
                            "Open the game in Peanuts Native as before.",
                        ),
                        tips = listOf(
                            "In-place mode needs no free space. Don't start the game until it's done; if it stops, pick the file and tap Compress to continue.",
                            "Peanuts may check the game files again on the next start, then play as usual.",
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
                            IconButton(onClick = { vm.removeNup(p) }) { Icon(Icons.Outlined.Close, contentDescription = "Remove") }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(onClick = { pickNup.launch(arrayOf("*/*")) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(if (st.nupFiles.isEmpty()) "Pick .nup files" else "Add more") }
                        if (st.nupFiles.isNotEmpty()) OutlinedButton(onClick = vm::clearNups, modifier = Modifier.heightIn(min = 48.dp)) { Text("Clear") }
                    }
                    OutlinedButton(onClick = vm::findUncompressed, enabled = !st.nupSearching, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(if (st.nupSearching) "Looking…" else "Find uncompressed .nups in my folders")
                    }
                    if (st.nupSearchNote.isNotEmpty()) Text(st.nupSearchNote, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(6.dp))
                    val todo = st.nupFiles.count { p -> st.nupInfo[p].let { it?.nothing != true && (it?.optional != true || p in st.nupForce) } }
                    CapPicker(st.capMb, !st.busy, vm::setCap)
                    BigButton(if (todo > 1) "Add $todo to the queue" else "Add to the queue", amber, enabled = st.allFiles && todo > 0, onClick = vm::startCompress)
                }
            }

            // ---------------------------------------------------------------- 5
            if (tool == NupTool.TO_EDEN) item {
                ToolTile("Convert files", ".nup → .nsz · game file → .nup · compress / decompress", Icons.Outlined.Compress, red) {
                    GuideCard(
                        title = "How to use",
                        intro = "Pick as many files as you like; each becomes its own job in the Queue. The files you pick aren't changed.",
                        steps = listOf(
                            "A .nup → one .nsz for Eden: the game with its update built in, DLC inside.",
                            "A game's .nsp / .nsz / .xci / .xcz → a .nup for Peanuts Native / Banana Native (Make .nup), or compressed / decompressed: .nsp ⇄ .nsz, .xci ⇄ .xcz.",
                            "Check the output folder (your Switch 1 games folder by default) and tap Add to the queue.",
                        ),
                        tips = listOf(
                            "Several files of one game (base, update, DLC) into one .nup or .nsz? Use Game files instead.",
                            "The .nsz made from a .nup is the updated game as one title: don't install another update for it in Eden — make a new .nsz from a newer .nup.",
                            "Needs free space about the size of each new file.",
                        ),
                    )
                    Spacer(Modifier.height(10.dp))
                    if (st.convFiles.any { it.isNup }) {
                        Text(".nup files become:", style = MaterialTheme.typography.labelLarge)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(selected = st.convNupTo == "nsz", onClick = { vm.setConvNupTo("nsz") }, label = { Text(".nsz for Eden") }, enabled = !st.busy)
                            FilterChip(selected = st.convNupTo == "folder", onClick = { vm.setConvNupTo("folder") }, label = { Text("A folder (extract)") }, enabled = !st.busy)
                        }
                        if (st.convNupTo == "folder") Text("Its files, uncompressed, in base/ updates/ dlc/ — e.g. for mods. Needs the game's full size free; Dump folder packs it back.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(6.dp))
                    }
                    val games = st.convFiles.count { !it.isNup }
                    if (games > 0) {
                        Text("Game files (.nsp / .nsz / .xci / .xcz) become:", style = MaterialTheme.typography.labelLarge)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(selected = st.convMode == "nup", onClick = { vm.setConvMode("nup") }, label = { Text(".nup") }, enabled = !st.busy)
                            FilterChip(selected = st.convMode == "zip", onClick = { vm.setConvMode("zip") }, label = { Text("Compress / decompress") }, enabled = !st.busy)
                        }
                    }
                    st.convFiles.forEach { f ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("${File(f.path).name} · ${File(f.path).length().humanBytes()}", style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                val what = when {
                                    f.isNup -> (if (st.convNupTo == "folder") "→ folder · " else "→ .nsz · ") + f.info
                                    st.convMode == "zip" -> "→ " + com.nszconverter.util.Formats.outputName(File(f.path).name).substringAfterLast('.').let { "." + it } + (if (f.ok) " · ${f.info}" else "")
                                    else -> (if (f.game) "→ .nup · " else "") + f.info
                                }
                                Text(what, style = MaterialTheme.typography.bodySmall, color = if (f.ok) MaterialTheme.colorScheme.onSurfaceVariant else amber)
                            }
                            IconButton(onClick = { vm.removeConvFile(f.path) }, enabled = !st.busy) { Icon(Icons.Outlined.Close, "Remove") }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(onClick = { pickConv.launch(arrayOf("*/*")) }, enabled = !st.busy, modifier = Modifier.heightIn(min = 48.dp)) { Text(if (st.convFiles.isEmpty()) "Pick files" else "Add more") }
                        if (st.convFiles.isNotEmpty()) TextButton(onClick = vm::clearConvFiles, enabled = !st.busy) { Text("Clear") }
                    }
                    OutputRow(st.toEdenOut, enabled = !st.busy) { pickToEdenOut.launch(null) }
                    Spacer(Modifier.height(6.dp))
                    val n = st.convFiles.count { it.ok }
                    if (st.convMode == "nup") CapPicker(st.capMb, !st.busy, vm::setCap)
                    BigButton(if (n > 1) "Add $n files to the queue" else "Add to the queue", red,
                        enabled = !st.busy && st.allFiles && st.keysOk && n > 0 && st.toEdenOut != null, onClick = { vm.startConvert() })
                }
            }

            // ---------------------------------------------------------------- 4
            if (tool == NupTool.EDIT) item {
                ToolTile("Edit", "Add an update or DLC · remove old updates", Icons.Outlined.Layers, blue) {
                    GuideCard(
                        title = "How to use",
                        intro = "Changes what's inside a .nup without making it again and without needing free space for a second copy.",
                        steps = listOf(
                            "Pick the .nup. Its packages are listed: base, each update, each DLC.",
                            "Untick what to remove (an old update, say). Add new update / DLC files with Add files.",
                            "Adding an update from NSP / NSZ / XCI files also needs the base game's file. DLC needs nothing else.",
                            "Switch 2 (or any .nup): Add a dump folder — e.g. a new update you dumped (updates/<version>/) — or a .nup holding the update / DLC. No base file needed.",
                            "Apply. The file is renamed to its new contents; add it in Peanuts Native / Banana Native again.",
                        ),
                    )
                    Spacer(Modifier.height(8.dp))
                    GuideCard(
                        title = "How editing works — read before you start",
                        intro = "Editing changes the .nup itself, in place. There's no copy of the old file unless you make one.",
                        steps = listOf(
                            "Adding: the new update or DLC is built from your files into a temporary .nup next to it, then its data is appended to the end of your .nup and the .nup's table of contents is rewritten to include it.",
                            "An update holds only what changed since the base game, so it's applied to the base game's files on the way in. That's why adding an update needs the original NSP / NSZ / XCI — every time, because a .nup doesn't keep the base game.",
                            "Removing: the package is taken out of the table of contents, then the space it used is closed up by moving the data after it.",
                            "The first edit makes room at the start of the file (32 MB) by moving the game data once; later edits only write into that room and at the end.",
                            "Every step is written to a journal (.edit / .editlog next to the .nup) before it happens. If it stops — battery, Stop, a crash — pick the same .nup and tap Continue; nothing is lost. Don't open the game while an edit is unfinished.",
                        ),
                        tips = listOf(
                            "An .nsz made by Kumquat can be edited too: it's turned into a .nup, changed, and written back as a new .nsz in its place (needs about twice its size free while it works).",
                            "For a file you can't easily make again, keep a backup until you've checked the edited one plays.",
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
                    if (st.editResume) Text("An unfinished edit was found — Continue finishes it. The game won't open until then.", color = amber, style = MaterialTheme.typography.bodySmall)
                    FilledTonalButton(onClick = { pickEdit.launch(arrayOf("*/*")) }, enabled = !st.busy, modifier = Modifier.heightIn(min = 48.dp)) { Text(if (st.editFile == null) "Pick .nup or .nsz" else "Pick another") }
                    vm.matchingName(st)?.let { m ->
                        Spacer(Modifier.height(6.dp))
                        Text("The file's name doesn't match what's inside it.", style = MaterialTheme.typography.bodySmall, color = amber)
                        OutlinedButton(onClick = vm::renameToMatch, enabled = !st.busy) { Text("Rename to “$m”", maxLines = 2) }
                    }
                    st.editComp?.takeIf { !st.editIsNsz }?.let { c ->
                        Spacer(Modifier.height(6.dp))
                        Text(
                            if (c.nothing) c.line else "${c.line} — use Compress",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (st.editPkgs.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Text("Inside — untick to remove", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        // DLC folded into one row when there are several (Smash has 99): tap the row to open, the switch keeps / removes them all
                        val dlcs = st.editPkgs.filter { it.kind == 2 }
                        var dlcOpen by androidx.compose.runtime.saveable.rememberSaveable(st.editFile) { androidx.compose.runtime.mutableStateOf(false) }
                        val fold = dlcs.size > 3
                        val newUpd = st.editAdd.any { it.kind == 1 }   // an update going in: the old one's data it shares stays
                        (st.editPkgs.filter { it.kind != 2 || !fold }).forEach { p -> PkgRow(p, p.index !in st.editRemove, !st.busy, red, blue, amber, replaced = p.kind == 1 && newUpd) { vm.toggleRemove(p.index) } }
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
                                    Text("${dlcs.size} DLC" + if (kept < dlcs.size) " · $kept kept" else "", style = MaterialTheme.typography.titleSmall)
                                    Text("${dlcs.sumOf { it.size }.humanBytes()} · ${if (dlcOpen) "tap to fold" else "tap to see them"}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                                Pill(when (p.kind) { 0 -> "Base"; 1 -> "Update"; else -> "DLC" }, when (p.kind) { 0 -> red; 1 -> blue; else -> amber })
                                Spacer(Modifier.width(8.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(p.display.ifEmpty { "v${p.version}" } + if (p.kind == 2) " · ${p.titleId.uppercase()}" else "",
                                        style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("${p.size.humanBytes()}${if (!keep) " · will be removed" else ""}", style = MaterialTheme.typography.bodySmall,
                                        color = if (keep) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        if (st.editAdd.isNotEmpty()) {
                            Text("To add", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            val newUpd = vm.editNewUpdate(st)
                            st.editAdd.forEach { t ->
                                val lockedOut = t.kind == 2 && t.required > newUpd
                                Row(Modifier.padding(vertical = 3.dp).then(if (lockedOut) Modifier.alpha(0.5f) else Modifier), verticalAlignment = Alignment.CenterVertically) {
                                    Pill(t.kindLabel, if (t.kind == 1) blue else amber)
                                    Spacer(Modifier.width(8.dp))
                                    Text(if (lockedOut) "🔒 ${t.titleId.uppercase()} · needs update v${t.required}"
                                         else "${t.displayVersion.ifEmpty { "v${t.version}" }} · ${File(t.file).name}", style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilledTonalButton(onClick = { pickEditAdd.launch(arrayOf("*/*")) }, enabled = !st.busy, modifier = Modifier.heightIn(min = 48.dp)) { Text("Add update / DLC files") }
                            if (st.editAdd.isNotEmpty()) OutlinedButton(onClick = vm::clearEditAdds, enabled = !st.busy, modifier = Modifier.heightIn(min = 48.dp)) { Text("Clear") }
                        }
                        OutlinedButton(onClick = { pickEditFolder.launch(null) }, enabled = !st.busy && !st.editIsNsz, modifier = Modifier.heightIn(min = 48.dp)) { Text("Add a dump folder (Switch 2)") }
                        Text("NSP / NSZ / XCI / XCZ, a .nup, or a Switch 2 update dump.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (st.allFiles) com.nszconverter.ui.components.FoundFiles(vm.editSuggestions(st), st.finding, vm.finderFolders(), !st.busy,
                            vm::addEditFound, { vm.addFinderFolder(it, NupTool.EDIT) }, { vm.findFor(NupTool.EDIT) })
                        // always shown: adding an update needs it (picking it together with the update in Add works too)
                        Spacer(Modifier.height(6.dp))
                        val needBase = st.editAdd.any { it.kind == 1 && it.file != st.editSrc } && !st.editIndexReady
                        Text("Base game file (for updates)",
                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(st.editBase?.let { File(it).name } ?: if (needBase) "Not picked — needed for the update above" else "Not picked",
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (st.editBase == null && needBase) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                        OutlinedButton(onClick = { pickEditBase.launch(arrayOf("*/*")) }, enabled = !st.busy) { Text(if (st.editBase == null) "Pick base game file" else "Change base game file") }
                        // updates without the base file: an index of the update this .nup holds
                        st.editHasUpd?.let { (_, v) ->
                            Spacer(Modifier.height(4.dp))
                            if (st.editIndexReady) Text("Indexed — updates need no base file",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
                            else {
                                Text("No base? Pick this .nup's update file (v$v) once to index it.",
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                OutlinedButton(onClick = { pickIndexUpd.launch(arrayOf("*/*")) }, enabled = !st.busy) { Text("Pick that update file") }
                            }
                            if (st.editIndexNote.isNotEmpty()) Text(st.editIndexNote, style = MaterialTheme.typography.bodySmall)
                        }
                        vm.editWarning(st)?.let { VersionWarning(it) }
                        vm.editNewName(st)?.let {
                            Spacer(Modifier.height(4.dp))
                            Text("Will be named", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(it, style = MaterialTheme.typography.titleSmall, color = blue)
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    // always says what's still missing instead of just staying grey
                    val missing = when {
                        st.busy -> null
                        !st.allFiles -> "Allow All files access (top of this page)"
                        st.editFile == null -> "Pick a .nup first"
                        st.editResume -> null
                        st.editPkgs.isEmpty() -> "Reading the .nup…"
                        st.editAdd.isEmpty() && st.editRemove.isEmpty() -> "Add files or untick a package"
                        vm.editNeedsBase(st) -> "Pick the base game file (needed for an update)"
                        !st.keysOk && st.editAdd.isNotEmpty() -> "Add prod.keys in Settings"
                        else -> null
                    }
                    CapPicker(st.capMb, !st.busy, vm::setCap)
                    BigButton(
                        missing ?: if (st.editResume) "Continue editing" else "Apply changes", blue,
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
                    Text(st.phase.ifEmpty { "Working" } + if (st.progress > 0f) "  ${(st.progress * 100).toInt()}%" else "", style = MaterialTheme.typography.titleMedium)
                    if (st.detail.isNotEmpty()) Text(st.detail, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                OutlinedButton(onClick = onStop, modifier = Modifier.heightIn(min = 48.dp)) { Text("Stop") }
            }
            Spacer(Modifier.height(10.dp))
            if (st.progress > 0f) LinearProgressIndicator(progress = { st.progress }, modifier = Modifier.fillMaxWidth().height(8.dp))
            else LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(8.dp))
            Text("Keep the app open — the screen stays on while it works.", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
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
            Text("Save to", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(dir?.removePrefix("/storage/emulated/0")?.ifEmpty { "/" } ?: "Choose a folder", style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text("Change", color = MaterialTheme.colorScheme.secondary, style = MaterialTheme.typography.labelLarge)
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
            Text(if (needs != null) "🔒 needs update $needs" else "${t.titleId.uppercase()} · ${t.displayVersion.ifEmpty { "v${t.version}" }} · ${t.size.humanBytes()} · ${File(t.file).name}",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun PkgRow(p: NupPkg, keep: Boolean, enabled: Boolean, red: Color, blue: Color, amber: Color, modifier: Modifier = Modifier, replaced: Boolean = false, onToggle: () -> Unit) {
    Row(
        modifier.fillMaxWidth().handheldClickable(MaterialTheme.shapes.medium, enabled, onToggle).padding(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Switch(checked = keep, onCheckedChange = null, enabled = enabled)
        Spacer(Modifier.width(10.dp))
        Pill(when (p.kind) { 0 -> "Base"; 1 -> "Update"; else -> "DLC" }, when (p.kind) { 0 -> red; 1 -> blue; else -> amber })
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            val dlcNames by com.nszconverter.nup.DlcNames.names.collectAsStateWithLifecycle()
            val ctx = androidx.compose.ui.platform.LocalContext.current
            if (p.kind == 2) androidx.compose.runtime.LaunchedEffect(p.titleId) { com.nszconverter.nup.DlcNames.request(ctx, listOf(p.titleId)) }
            Text(if (p.kind == 2) com.nszconverter.nup.DlcNames.label(dlcNames, p.titleId, p.name) else p.display.ifEmpty { "v${p.version}" },
                style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            // an update in a .nup holds the whole game; swapped for another, only what changed goes (shared data stays)
            Text(when { keep -> p.size.humanBytes(); replaced -> "replaced by the new update · shared data stays"; else -> "${p.size.humanBytes()} · will be removed" },
                style = MaterialTheme.typography.bodySmall,
                color = if (keep) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
private fun CapPicker(capMb: Int, enabled: Boolean, onSet: (Int) -> Unit) {
    Column(Modifier.padding(top = 6.dp, bottom = 4.dp)) {
        Text("Compression size limit: $capMb MB", style = MaterialTheme.typography.titleSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
            listOf(32, 64, 128).forEach { mb ->
                if (capMb == mb) Button(onClick = { onSet(mb) }, enabled = enabled) { Text("$mb MB") }
                else OutlinedButton(onClick = { onSet(mb) }, enabled = enabled) { Text("$mb MB") }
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
