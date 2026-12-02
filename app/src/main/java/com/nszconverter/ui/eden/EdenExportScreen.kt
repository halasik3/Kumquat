package com.nszconverter.ui.eden

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
    viewModel: EdenExportViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    val pickSource = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) viewModel.onSourcePicked(uri)
    }
    val pickOutput = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) viewModel.onOutputPicked(uri)
    }
    val pickTitleKeys = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.onTitleKeysPicked(uri)
    }

    val view = LocalView.current
    DisposableEffect(state.busy) {
        view.keepScreenOn = state.busy
        onDispose { view.keepScreenOn = false }
    }

    Scaffold(
        modifier = Modifier.padding(padding),
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text("Export from Eden") },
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
                        "Pick a folder to save to; keep \"Compress to .nsz\" on for the smallest files.",
                        "Tick what you want and export. For one file per game, take the results to the NUP tab.",
                    ),
                    tips = listOf(
                        "Works with any Eden build (stable, nightly, Eden Duo, forks).",
                        "Your prod.keys (Settings) is needed; title keys come from Eden itself.",
                    ),
                )
            }
            item {
                Card(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large) {
                    Column(Modifier.padding(16.dp)) {
                        Text("1. Eden folder", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Rebuilds .nsp files from updates and DLC installed in Eden. Pick the Eden app below; " +
                                "in the picker, stay at the top level of its folder and tap \"Use this folder\".",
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
                        state.providers.forEach { p ->
                            OutlinedButton(
                                onClick = { pickSource.launch(p.rootUri) },
                                enabled = !state.busy,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(Icons.Outlined.FolderOpen, null)
                                Spacer(Modifier.width(8.dp))
                                Text("${p.label}  ·  ${p.packageName}", maxLines = 1)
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
                    }
                }
            }

            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        Text("2. Output folder", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            state.outputUri?.let { android.net.Uri.decode(it).substringAfterLast(':').ifEmpty { "/" } } ?: "Not set",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        TextButton(onClick = { pickOutput.launch(null) }, enabled = !state.busy) { Text("Choose…") }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = state.compress, onCheckedChange = viewModel::setCompress, enabled = !state.busy)
                            Column {
                                Text("Compress to .nsz", style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    "Smallest files; Peanuts Native and Eden read them directly. Uses the level and verify settings.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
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

            if (state.titles.isNotEmpty()) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("3. Titles", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        TextButton(onClick = { viewModel.selectAll(true) }, enabled = !state.busy) { Text("All") }
                        TextButton(onClick = { viewModel.selectAll(false) }, enabled = !state.busy) { Text("None") }
                    }
                }
                items(state.titles, key = { it.metaId }) { t ->
                    TitleRow(
                        t = t,
                        checked = t.metaId in state.selected,
                        itemState = state.itemState[t.metaId] ?: ItemState.IDLE,
                        enabled = !state.busy && t.missingNcas == 0,
                        onToggle = { viewModel.toggle(t.metaId) },
                    )
                }
                item {
                    Button(
                        onClick = { viewModel.exportSelected() },
                        enabled = !state.busy && state.selected.isNotEmpty() && state.outputUri != null,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(if (state.outputUri == null) "Choose an output folder first" else "Export ${state.selected.size} as ${if (state.compress) ".nsz" else ".nsp"}")
                    }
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
    Card(Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onToggle)) {
        Row(Modifier.padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = checked, onCheckedChange = { onToggle() }, enabled = enabled)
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
                    Text("No title key found — NSP will be built but won't decrypt. Add title.keys.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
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
