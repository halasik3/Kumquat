package com.nszconverter.ui.home

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nszconverter.R
import com.nszconverter.domain.model.JobStatus
import com.nszconverter.ui.components.JobCard
import com.nszconverter.ui.components.KeysStatusBadge
import com.nszconverter.ui.components.StorageWarningBanner
import com.nszconverter.util.humanBytes

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    padding: PaddingValues,
    onJobClicked: (String) -> Unit,
    viewModel: HomeViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val tasks by com.nszconverter.tasks.TaskQueue.tasks.collectAsStateWithLifecycle()

    val pickNszLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) viewModel.onFilesPicked(uris)
    }
    val pickOutputLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) viewModel.onOutputPicked(uri)
    }

    Scaffold(
        modifier = Modifier.padding(padding),
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text(stringResource(R.string.home_title)) },
                actions = {
                    KeysStatusBadge(
                        status = state.keysStatus,
                        onClick = { /* navega a settings, manejado por bottom bar */ },
                        modifier = Modifier.padding(end = 12.dp),
                    )
                },
            )
        },
        floatingActionButton = {
            if (state.pendingPick.isNotEmpty() && state.outputDirUri != null) {
                ExtendedFloatingActionButton(
                    onClick = { viewModel.startConversions() },
                    icon = { Icon(Icons.Outlined.PlayArrow, null) },
                    text = { Text(stringResource(R.string.home_convert_all) + " (${state.pendingPick.size})") },
                )
            } else {
                FloatingActionButton(onClick = { pickNszLauncher.launch(arrayOf("*/*")) }) {
                    Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.home_fab_add))
                }
            }
        },
    ) { inner ->
        Column(modifier = Modifier.padding(inner).fillMaxSize()) {
            com.nszconverter.ui.components.GuideCard(
                title = "What's this for?",
                intro = "Everything that takes a while runs here, one job after another in the background — conversions you add with +, and the jobs you add in Repack. " +
                    "Line up as many as you like and leave the phone; a notification shows how far it is.",
                steps = listOf(
                    "Tap + and pick files: .nsp ⇄ .nsz and .xci ⇄ .xcz convert to each other; a .nup becomes an .nsz for Eden.",
                    "Or choose \"Make .nup\" to turn NSP / NSZ / XCI / XCZ files into .nup files instead.",
                    "Tap Convert all. Repack tools (From Eden, Game files, Edit…) add their jobs here too.",
                ),
                tips = listOf(
                    "Eden, Peanuts Native and most tools read .nsz / .xcz directly, so you rarely need to restore them.",
                    "To merge a game's base, update and DLC into one file, use Repack → Game files.",
                ),
                startOpen = state.jobs.isEmpty() && state.pendingPick.isEmpty() && tasks.isEmpty(),
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp),
            )

            if (state.pendingPick.isNotEmpty()) {
                PendingSection(
                    count = state.pendingPick.size,
                    requiredBytes = state.requiredBytes,
                    freeBytes = state.freeBytes,
                    outputUri = state.outputDirUri,
                    onPickOutput = { pickOutputLauncher.launch(null) },
                )
                Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    androidx.compose.material3.FilterChip(selected = !state.toNup, onClick = { viewModel.setToNup(false) }, label = { Text(".nsp ⇄ .nsz / .xci ⇄ .xcz") })
                    androidx.compose.material3.FilterChip(selected = state.toNup, onClick = { viewModel.setToNup(true) }, label = { Text("Make .nup") })
                }
                if (state.outputDirUri != null && state.requiredBytes > state.freeBytes && state.freeBytes >= 0) {
                    StorageWarningBanner(
                        message = stringResource(R.string.output_low_space_warning),
                        onChangeFolder = { pickOutputLauncher.launch(null) },
                    )
                }
            }

            if (state.jobs.isEmpty() && state.pendingPick.isEmpty() && tasks.isEmpty()) {
                EmptyState()
            } else {
                LazyColumn(modifier = Modifier.weight(1f, fill = true)) {
                    if (tasks.isNotEmpty()) item {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("Jobs", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                            if (tasks.any { it.state != com.nszconverter.tasks.TaskQueue.State.WAITING && it.state != com.nszconverter.tasks.TaskQueue.State.RUNNING })
                                androidx.compose.material3.TextButton(onClick = { com.nszconverter.tasks.TaskQueue.clearFinished() }) { Text("Clear finished") }
                        }
                    }
                    items(tasks, key = { "t" + it.id }) { t -> com.nszconverter.tasks.TaskCard(t) }
                    if (tasks.isNotEmpty() && state.jobs.isNotEmpty()) item {
                        Text("Conversions", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
                    }
                    items(state.jobs, key = { it.id }) { job ->
                        JobCard(
                            job = job,
                            onClick = { onJobClicked(job.id) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PendingSection(
    count: Int,
    requiredBytes: Long,
    freeBytes: Long,
    outputUri: String?,
    onPickOutput: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
        Text("$count file(s) selected", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(4.dp))
        Text(
            "${stringResource(R.string.output_estimated_size, requiredBytes.humanBytes())}  ·  " +
                stringResource(R.string.output_free_space, freeBytes.coerceAtLeast(0).humanBytes()),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(12.dp))
        if (outputUri == null) {
            Button(onClick = onPickOutput) {
                Text(stringResource(R.string.output_pick_folder))
            }
        }
    }
}

@Composable
private fun EmptyState() {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            Icons.Outlined.Inbox, null,
            modifier = Modifier.size(64.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(12.dp))
        Text(
            stringResource(R.string.home_empty),
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            stringResource(R.string.home_empty_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}
