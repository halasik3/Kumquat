package com.nszconverter.ui.cleanup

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
import java.io.File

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
    DisposableEffect(st.busy) { view.keepScreenOn = st.busy; onDispose { view.keepScreenOn = false } }

    val addFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { it?.let(vm::addFolder) }
    val pickEden = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { it?.let(vm::setEden) }

    val (count, frees) = vm.selectedSummary(st)
    val red = MaterialTheme.colorScheme.primary
    val amber = MaterialTheme.colorScheme.tertiary

    Scaffold(
        modifier = Modifier.padding(padding),
        topBar = { CenterAlignedTopAppBar(title = { Text("Clean up", style = MaterialTheme.typography.titleLarge) }) },
        bottomBar = {
            if (st.candidates.isNotEmpty()) {
                Card(Modifier.fillMaxWidth().padding(12.dp), shape = MaterialTheme.shapes.extraLarge,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("$count selected", style = MaterialTheme.typography.titleSmall)
                            Text("frees about ${vm.human(frees)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Button(onClick = { confirm = true }, enabled = !st.busy && count > 0, modifier = Modifier.heightIn(min = 52.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = red)) { Text("Clean up…") }
                    }
                }
            }
        },
    ) { inner ->
        LazyColumn(
            modifier = Modifier.padding(inner).fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                GuideCard(
                    title = "What's this for?",
                    intro = "Finds copies you no longer need after repacking: files already inside a .nup, older updates, the same game stored twice, " +
                        "and updates/DLC still installed in Eden. You see every suggestion and why — nothing is removed until you confirm.",
                    steps = listOf(
                        "Add the folders where your games are (and your Eden app, to include what's installed there).",
                        "Tap Scan. Safe suggestions come pre-ticked; risky ones are shown with a yellow note and left unticked.",
                        "Check the list, then Clean up… and confirm.",
                    ),
                    tips = listOf(
                        "A .nup leaves the base game's own data out, so a base game file is never pre-ticked: deleting it means only Peanuts Native can play the game. \"Compress instead\" keeps it working in Eden at a fraction of the size.",
                        "Eden reads .nsz files directly and can load updates/DLC from a folder, so a copy installed in Eden is safe to remove when the same file is in your folders.",
                        "Close Eden before removing anything from it.",
                    ),
                    startOpen = !st.scanned,
                )
            }

            if (!com.nszconverter.ui.components.setupDone(ctx)) item { com.nszconverter.ui.components.SetupCard(title = "Finish setup") }

            item {
                Card(shape = MaterialTheme.shapes.large, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                    Column(Modifier.padding(16.dp)) {
                        Text("Where to look", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(6.dp))
                        val globals = listOfNotNull(com.nszconverter.util.GlobalFolders.switch1(ctx)?.let { "Switch 1 games" to it }, com.nszconverter.util.GlobalFolders.switch2(ctx)?.let { "Switch 2 games" to it })
                        globals.forEach { (what, f) ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Outlined.Folder, null, tint = MaterialTheme.colorScheme.primary)
                                Spacer(Modifier.width(8.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(f.removePrefix("/storage/emulated/0"), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("$what — set in Settings", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                        if (st.folders.isEmpty() && globals.isEmpty()) Text("No folders yet.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        st.folders.forEach { f ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Outlined.Folder, null, tint = MaterialTheme.colorScheme.secondary)
                                Spacer(Modifier.width(8.dp))
                                Text(f.removePrefix("/storage/emulated/0"), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                IconButton(onClick = { vm.removeFolder(f) }, enabled = !st.busy) { Icon(Icons.Outlined.Close, "Remove") }
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.Inventory2, null, tint = MaterialTheme.colorScheme.secondary)
                            Spacer(Modifier.width(8.dp))
                            Text(st.edenLabel?.let { "Eden: $it" } ?: "Eden: not included", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                            if (st.edenUri != null) IconButton(onClick = vm::clearEden, enabled = !st.busy) { Icon(Icons.Outlined.Close, "Remove") }
                        }
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilledTonalButton(onClick = { addFolder.launch(null) }, enabled = !st.busy, modifier = Modifier.heightIn(min = 48.dp)) { Text("Add another folder") }
                            OutlinedButton(onClick = { pickEden.launch(st.providers.firstOrNull()?.rootUri) }, enabled = !st.busy, modifier = Modifier.heightIn(min = 48.dp)) {
                                Text(if (st.edenUri == null) "Include Eden" else "Change Eden")
                            }
                        }
                        if (st.edenUri == null && st.providers.size > 1) {
                            st.providers.forEach { p ->
                                TextButton(onClick = { pickEden.launch(p.rootUri) }, enabled = !st.busy) { Text("Use ${p.label}") }
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        Button(
                            onClick = vm::scan,
                            enabled = !st.busy && st.allFiles && (st.folders.isNotEmpty() || st.edenUri != null || com.nszconverter.util.GlobalFolders.all(ctx).isNotEmpty()),
                            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                            shape = MaterialTheme.shapes.extraLarge,
                        ) { Text(if (st.scanned) "Scan again" else "Scan") }
                    }
                }
            }

            if (st.busy || st.status.isNotEmpty()) item {
                Column {
                    Text(st.status, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (st.busy) { Spacer(Modifier.height(6.dp)); LinearProgressIndicator(Modifier.fillMaxWidth()) }
                }
            }

            var lastGame: String? = null
            for (c in st.candidates) {
                if (c.game != lastGame) {
                    lastGame = c.game
                    item(key = "g:" + c.game) {
                        Text(c.game, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 6.dp))
                    }
                }
                item(key = c.id) { CandidateRow(c, c.id in st.selected, !st.busy) { vm.toggle(c.id) } }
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
            title = { Text("Clean up ${chosen.size} item(s)?") },
            text = {
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    if (chosen.any { it.holder.format == "eden" }) item {
                        Text("Close Eden first — items are removed from its storage.", color = amber, style = MaterialTheme.typography.bodyMedium)
                        Spacer(Modifier.height(6.dp))
                    }
                    items(chosen) { c ->
                        Text("${if (c.action == Action.COMPRESS) "Compress" else "Delete"} · ${c.holder.label}",
                            style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    item {
                        Spacer(Modifier.height(8.dp))
                        Text("Frees about ${vm.human(frees)}. Deleted files can't be brought back.", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            },
            confirmButton = {
                Button(onClick = { confirm = false; vm.apply() }, colors = ButtonDefaults.buttonColors(containerColor = red)) { Text("Clean up") }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun CandidateRow(c: Candidate, checked: Boolean, enabled: Boolean, onToggle: () -> Unit) {
    Card(
        Modifier.fillMaxWidth().handheldClickable(MaterialTheme.shapes.large, enabled, onToggle),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Row(Modifier.padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.Top) {
            Checkbox(checked = checked, onCheckedChange = null, enabled = enabled, modifier = Modifier.padding(top = 10.dp, start = 4.dp, end = 4.dp))
            Column(Modifier.weight(1f).padding(top = 6.dp, end = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val (label, color) = if (c.action == Action.COMPRESS) "COMPRESS" to MaterialTheme.colorScheme.secondary else "DELETE" to MaterialTheme.colorScheme.primary
                    Text(label, style = MaterialTheme.typography.labelSmall, color = color)
                    Spacer(Modifier.width(8.dp))
                    Text(if (c.holder.format == "eden") "Eden" else c.holder.format.uppercase(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.weight(1f))
                    Text(human(c.frees), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(c.holder.label, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(c.reason, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                c.warning?.let {
                    Row(Modifier.padding(top = 4.dp)) {
                        Icon(Icons.Outlined.WarningAmber, null, tint = MaterialTheme.colorScheme.tertiary, modifier = Modifier.padding(end = 6.dp))
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
                    }
                }
                c.holder.path?.let { Text(File(it).parent?.removePrefix("/storage/emulated/0").orEmpty(), style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
        }
    }
}

private fun human(b: Long): String = when {
    b >= 1L shl 30 -> "%.2f GB".format(b / (1L shl 30).toDouble())
    b >= 1L shl 20 -> "%.0f MB".format(b / (1L shl 20).toDouble())
    else -> "${b / 1024} KB"
}
