package com.nszconverter.ui.home

import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.runtime.setValue
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.draw.alpha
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
    onOpenHistory: () -> Unit = {},
    onOpenEdit: () -> Unit = {},
    onShowInLibrary: (String) -> Unit = {},
    viewModel: HomeViewModel = hiltViewModel(),
) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val offers by com.nszconverter.nup.UpdateFinder.found.collectAsStateWithLifecycle()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val tasks by com.nszconverter.tasks.TaskQueue.tasks.collectAsStateWithLifecycle()
    val paused by com.nszconverter.tasks.TaskQueue.paused.collectAsStateWithLifecycle()
    Scaffold(
        modifier = Modifier.padding(padding),
        topBar = {
            CenterAlignedTopAppBar(
                title = { com.nszconverter.ui.components.KumquatWordmark() },
                actions = {
                    com.nszconverter.ui.components.StorageChips(
                        keysOk = state.keysStatus is com.nszconverter.domain.model.KeysStatus.Valid,
                        modifier = Modifier.padding(end = 12.dp),
                    )
                },
            )
        },
    ) { inner ->
        Column(modifier = Modifier.padding(inner).fillMaxSize()) {
            // Now: what runs and waits · Repacks / Clean up: what's finished (History), kept after closing the app
            var section by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableIntStateOf(0) }
            androidx.compose.material3.TabRow(selectedTabIndex = section, modifier = Modifier.fillMaxWidth()) {
                listOf(com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_tab_now), com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_tab_repacks), com.nszconverter.util.Tr.s(com.nszconverter.R.string.nav_cleanup)).forEachIndexed { i, label ->
                    androidx.compose.material3.Tab(
                        selected = section == i, onClick = { section = i },
                        text = { Text(if (i == 0 && tasks.any { it.active }) stringResource(R.string.queue_now_1_s, tasks.count { it.active }) else label, maxLines = 1) },
                    )
                }
            }
            if (section != 0) {
                com.nszconverter.ui.history.HistoryPane(
                    if (section == 1) com.nszconverter.ui.history.HistoryKind.REPACKS else com.nszconverter.ui.history.HistoryKind.CLEANUP,
                    onShowInLibrary = onShowInLibrary, modifier = Modifier.weight(1f),
                )
                return@Column
            }
            com.nszconverter.ui.components.GuideCard(
                title = stringResource(R.string.ui_how_the_queue_works),
                intro = stringResource(R.string.ui_jobs_from_repack_run_here_one),
                steps = listOf(
                    stringResource(R.string.ui_start_jobs_in_repack_as_many),
                    stringResource(R.string.ui_reorder_with_or_cancel_a_job),
                    stringResource(R.string.ui_when_a_job_ends_done_failed),
                ),
                tips = listOf(
                    stringResource(R.string.ui_something_failed_repacks_its_log_share),
                ),
                startOpen = false,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp),
            )

            if (state.jobs.isEmpty() && state.pendingPick.isEmpty() && tasks.isEmpty()) {
                EmptyState(Modifier.weight(1f))
            } else {
                val active = tasks.filter { it.active }
                val finished = tasks.count { !it.active }
                LazyColumn(modifier = Modifier.weight(1f, fill = true).fillMaxWidth()
                    .wrapContentWidth(Alignment.CenterHorizontally).widthIn(max = 760.dp), contentPadding = PaddingValues(bottom = 16.dp)) {
                    item {
                        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            val waiting = active.count { it.state == com.nszconverter.tasks.TaskQueue.State.WAITING }
                            Text(when { active.isEmpty() -> ""; waiting > 0 -> stringResource(R.string.queue_1_running_1_s_waiting, waiting); else -> stringResource(R.string.queue_1_running) },
                                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                            val canPauseHere = active.any { it.state == com.nszconverter.tasks.TaskQueue.State.RUNNING && it.resumable }
                            if (waiting > 0 || paused || canPauseHere) androidx.compose.material3.TextButton(
                                onClick = { if (paused) com.nszconverter.tasks.TaskQueue.resume() else com.nszconverter.tasks.TaskQueue.pauseNow() },
                            ) { Text(if (paused) stringResource(R.string.queue_resume) else stringResource(R.string.queue_pause)) }
                        }
                    }
                    if (paused) item {
                        Text(
                            if (active.any { it.state == com.nszconverter.tasks.TaskQueue.State.RUNNING }) stringResource(R.string.queue_paused_the_running_job_finishes_first)
                            else stringResource(R.string.queue_paused),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp),
                        )
                    }
                    if (active.isEmpty()) item {
                        // the last run, at a glance
                        val done = tasks.filter { !it.active }
                        val ok = done.count { it.state == com.nszconverter.tasks.TaskQueue.State.DONE }
                        val bad = done.count { it.state == com.nszconverter.tasks.TaskQueue.State.FAILED }
                        val saved = done.sumOf { it.saved }
                        if (done.isNotEmpty()) androidx.compose.material3.Card(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), shape = MaterialTheme.shapes.large,
                            colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                        ) {
                            Column(Modifier.padding(16.dp)) {
                                Text(stringResource(R.string.queue_all_done), style = MaterialTheme.typography.titleMedium)
                                Text(listOfNotNull(stringResource(R.string.queue_1_s_finished, ok), saved.takeIf { it > 0 }?.let { stringResource(R.string.queue_saved_x, it.humanBytes()) }, bad.takeIf { it > 0 }?.let { stringResource(R.string.queue_1_s_failed, it) }).joinToString(" · "),
                                    style = MaterialTheme.typography.bodyMedium, color = if (bad > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSecondaryContainer)
                                androidx.compose.material3.TextButton(onClick = { section = 1 }, contentPadding = PaddingValues(0.dp)) { Text(stringResource(R.string.queue_see_them_in_repacks)) }
                            }
                        } else Text(stringResource(R.string.queue_nothing_waiting_start_a_job_in), style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
                    }
                    var place = 0
                    val places = active.associate { it.id to (if (it.state == com.nszconverter.tasks.TaskQueue.State.WAITING) ++place else 0) }
                    items(active, key = { "t" + it.id }) { t -> com.nszconverter.tasks.TaskCard(t, places[t.id] ?: 0, last = t.id == active.lastOrNull()?.id) }
                    if (finished > 0 && active.isNotEmpty()) item {
                        androidx.compose.material3.TextButton(onClick = { section = 1 }, modifier = Modifier.padding(horizontal = 8.dp)) {
                            Text(stringResource(R.string.queue_1_s_finished_see_repacks, finished))
                        }
                    }
                    // conversions started by an older version of the app, still in its database
                    if (state.jobs.isNotEmpty()) item {
                        Text(stringResource(R.string.queue_started_before_the_update), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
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
        Text(stringResource(R.string.queue_1_s_file_s_selected, count), style = MaterialTheme.typography.titleMedium)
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
private fun EmptyState(modifier: Modifier) {
    // the room left under the guide card (not the whole screen, which pushed the hint off the bottom); centred when it fits, scrolls when not
    androidx.compose.foundation.layout.BoxWithConstraints(modifier.fillMaxWidth()) {
    val h = maxHeight
    Column(
        modifier = Modifier.fillMaxWidth().verticalScroll(androidx.compose.foundation.rememberScrollState()).heightIn(min = h).padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        androidx.compose.foundation.Image(
            androidx.compose.ui.res.painterResource(R.drawable.kumquat_mark), null,
            modifier = Modifier.size(72.dp).alpha(0.55f),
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
}

