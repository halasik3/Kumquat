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
                    KeysStatusBadge(
                        status = state.keysStatus,
                        onClick = { /* navega a settings, manejado por bottom bar */ },
                        modifier = Modifier.padding(end = 12.dp),
                    )
                },
            )
        },
    ) { inner ->
        Column(modifier = Modifier.padding(inner).fillMaxSize()) {
            com.nszconverter.ui.components.GuideCard(
                title = "How the queue works",
                intro = "Every job you start in Repack waits in this list and runs one at a time, top to bottom. " +
                    "It keeps going in the background with the screen off; the notification shows how far it is.",
                steps = listOf(
                    "Start jobs in Repack — as many as you like; they line up here.",
                    "Reorder with Move up, or Cancel a job that hasn't started. Stop ends the running one.",
                    "When a job ends — done, failed or stopped — it moves to History. Its log is kept in History → Logs, even after you close the app.",
                ),
                tips = listOf(
                    "Something failed? History → Logs → Share, and send that file with your report.",
                ),
                startOpen = false,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp),
            )

            if (state.jobs.isEmpty() && state.pendingPick.isEmpty() && tasks.isEmpty()) {
                EmptyState()
            } else {
                val active = tasks.filter { it.active }
                val finished = tasks.count { !it.active }
                LazyColumn(modifier = Modifier.weight(1f, fill = true), contentPadding = PaddingValues(bottom = 16.dp)) {
                    item {
                        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("Queue", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                            val waiting = active.count { it.state == com.nszconverter.tasks.TaskQueue.State.WAITING }
                            if (active.isNotEmpty()) Text(if (waiting > 0) "$waiting waiting" else "running", style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(end = 4.dp))
                            val canPauseHere = active.any { it.state == com.nszconverter.tasks.TaskQueue.State.RUNNING && it.resumable }
                            if (waiting > 0 || paused || canPauseHere) androidx.compose.material3.TextButton(
                                onClick = { if (paused) com.nszconverter.tasks.TaskQueue.resume() else com.nszconverter.tasks.TaskQueue.pauseNow() },
                            ) { Text(if (paused) "Resume" else "Pause") }
                        }
                    }
                    if (paused) item {
                        Text(
                            if (active.any { it.state == com.nszconverter.tasks.TaskQueue.State.RUNNING }) "Paused — this job can't stop partway, so it finishes first; the rest waits until you tap Resume."
                            else "Paused — nothing runs until you tap Resume. A job paused partway carries on from where it stopped. Closing the app ends the pause (and drops the waiting jobs; a job paused partway can be added again and continues).",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp),
                        )
                    }
                    if (offers.isNotEmpty()) item {
                        UpdateOffers(offers, onAdd = { f -> com.nszconverter.nup.UpdateFinder.pending = f; onOpenEdit() },
                            onDismiss = { f -> com.nszconverter.nup.UpdateFinder.dismiss(ctx, f) })
                    }
                    if (active.isEmpty()) item {
                        Text("Nothing waiting. Start a job in Repack.", style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
                    }
                    var place = 0
                    val places = active.associate { it.id to (if (it.state == com.nszconverter.tasks.TaskQueue.State.WAITING) ++place else 0) }
                    items(active, key = { "t" + it.id }) { t -> com.nszconverter.tasks.TaskCard(t, places[t.id] ?: 0) }
                    if (finished > 0) item {
                        androidx.compose.material3.TextButton(onClick = onOpenHistory, modifier = Modifier.padding(horizontal = 8.dp)) {
                            Text("$finished finished — see History")
                        }
                    }
                    // conversions started by an older version of the app, still in its database
                    if (state.jobs.isNotEmpty()) item {
                        Text("Started before the update", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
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


/** "Update found": updates / DLC in your folders for .nups you have, each with Add (opens Edit) or Not now. */
@Composable
private fun UpdateOffers(offers: List<com.nszconverter.nup.UpdateFinder.Found>, onAdd: (com.nszconverter.nup.UpdateFinder.Found) -> Unit, onDismiss: (com.nszconverter.nup.UpdateFinder.Found) -> Unit) {
    androidx.compose.material3.Card(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Column(Modifier.padding(14.dp)) {
            Text(if (offers.size == 1) "An update or DLC found for a .nup" else "Updates or DLC found for ${offers.size} .nups", style = MaterialTheme.typography.titleSmall)
            Text("In your folders, not in the .nup yet: the update Peanuts Native / BananaNative supports (even if it's older), else the newest one, and new DLC. Add opens Edit with it filled in; nothing changes until you queue it there.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
            offers.forEach { f ->
                Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    com.nszconverter.nup.GameIcon(f.nup, Modifier.padding(end = 10.dp), size = 40.dp)
                    Column(Modifier.weight(1f)) {
                        Text(f.game, style = MaterialTheme.typography.titleSmall, maxLines = 2)
                        f.update?.let { u -> com.nszconverter.ui.components.PortBadge(f.appId, u.version, u.displayVersion, Modifier.padding(vertical = 2.dp)) }
                        Text(
                            listOfNotNull(
                                f.update?.let { u -> "update ${u.displayVersion.ifEmpty { "v${u.version}" }}" + if (f.matchesProfile) " (the version ${if (f.appId.startsWith("04")) "BananaNative" else "Peanuts Native"} supports)" else "" },
                                f.dlc.size.takeIf { it > 0 }?.let { "$it new DLC" },
                            ).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                Row {
                    androidx.compose.material3.TextButton(onClick = { onAdd(f) }) {
                        Text("Add " + listOfNotNull(f.update?.let { "update ${it.displayVersion.ifEmpty { "v${it.version}" }}" }, f.dlc.size.takeIf { it > 0 }?.let { "$it DLC" }).joinToString(" + "))
                    }
                    androidx.compose.material3.TextButton(onClick = { onDismiss(f) }) { Text("Not now") }
                }
            }
        }
    }
}
