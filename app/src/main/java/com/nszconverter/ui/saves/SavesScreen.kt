package com.nszconverter.ui.saves

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Card
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nszconverter.R
import com.nszconverter.ui.components.GuideCard
import com.nszconverter.util.humanBytes

/**
 * Saves: Eden ↔ the native players. Both sides are read when the screen opens; a save that changed on one side only since its
 * last sync goes by itself, here and nowhere else; anything else (a game's first sync, both changed) waits for a tap.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SavesScreen(padding: PaddingValues, onBack: () -> Unit, vm: SavesViewModel = hiltViewModel()) {
    val st by vm.state.collectAsStateWithLifecycle()
    val pickEden = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { it?.let(vm::setEden) }
    val pickNative = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { it?.let(vm::setNativeRoot) }
    LaunchedEffect(Unit) { vm.load() }
    val amber = MaterialTheme.colorScheme.tertiary
    Scaffold(
        modifier = Modifier.padding(padding),
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text(stringResource(R.string.saves_title), style = MaterialTheme.typography.titleLarge) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.ui_back)) } },
                actions = { if (!st.busy) IconButton(onClick = { vm.load() }) { Icon(Icons.Outlined.Refresh, stringResource(R.string.ui_refresh)) } },
            )
        },
    ) { inner ->
        LazyColumn(Modifier.fillMaxSize().padding(inner), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                GuideCard(
                    title = stringResource(R.string.saves_what_title),
                    intro = stringResource(R.string.saves_what_intro),
                    steps = listOf(stringResource(R.string.saves_what_1), stringResource(R.string.saves_what_2), stringResource(R.string.saves_what_3)),
                )
            }
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(stringResource(R.string.saves_eden), style = MaterialTheme.typography.titleMedium)
                        Text(st.edenWhere ?: if (st.edenMissing) stringResource(R.string.saves_eden_not_found) else stringResource(R.string.saves_eden_not_set),
                            style = MaterialTheme.typography.bodySmall, color = if (st.edenMissing) amber else MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            st.providers.forEach { p ->
                                OutlinedButton(onClick = { if (!vm.useGranted(p)) pickEden.launch(p.rootUri) }, enabled = !st.busy, modifier = Modifier.heightIn(min = 48.dp)) {
                                    Text(stringResource(R.string.saves_use_1_s, p.label))
                                }
                            }
                        }
                        if (st.users.size > 1) {
                            Text(stringResource(R.string.saves_profile), style = MaterialTheme.typography.labelLarge)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                st.users.forEach { u ->
                                    FilterChip(selected = u.id == st.user, onClick = { vm.setUser(u.id) }, enabled = !st.busy,
                                        label = { Text(u.name.ifEmpty { u.id.take(8) }) })
                                }
                            }
                        }
                        Spacer(Modifier.padding(top = 4.dp))
                        Text(stringResource(R.string.saves_native), style = MaterialTheme.typography.titleMedium)
                        Text(st.nativeRoot ?: stringResource(R.string.saves_native_not_set), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(stringResource(R.string.saves_native_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        FilledTonalButton(onClick = { pickNative.launch(null) }, enabled = !st.busy, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(if (st.nativeRoot == null) stringResource(R.string.saves_pick_folder) else stringResource(R.string.saves_change_folder))
                        }
                    }
                }
            }
            item { Text(stringResource(R.string.saves_close_first), style = MaterialTheme.typography.bodySmall, color = amber) }
            if (st.busy) item {
                Column { LinearProgressIndicator(Modifier.fillMaxWidth()); Text(st.status, style = MaterialTheme.typography.bodySmall) }
            } else if (st.status.isNotEmpty()) item { Text(st.status, style = MaterialTheme.typography.bodyMedium) }
            items(st.rows, key = { it.key }) { r -> SaveCard(r, st.busy, amber, onChoose = { fromEden -> vm.choose(r, fromEden) }) }
            if (st.log.isNotEmpty()) item {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(stringResource(R.string.saves_log), style = MaterialTheme.typography.titleSmall)
                    st.log.reversed().forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
        }
    }
}

@Composable
private fun SaveCard(r: SaveRow, busy: Boolean, amber: androidx.compose.ui.graphics.Color, onChoose: (Boolean) -> Unit) {
    val fmt = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT)
    @Composable fun sideText(label: String, s: SaveSide?) = Text(
        "$label: " + (s?.let { "${it.where} · ${it.bytes.humanBytes()} · ${fmt.format(java.util.Date(it.mtime))}" } ?: stringResource(R.string.saves_no_save)),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(r.name, style = MaterialTheme.typography.titleSmall)
            sideText(stringResource(R.string.saves_eden), r.eden)
            sideText(stringResource(R.string.saves_native_short), r.native)
            r.note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = amber) }
            r.busy?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = amber) }
            when (r.decision) {
                "same" -> Text(stringResource(R.string.saves_in_sync), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                else -> {
                    Text(
                        when (r.decision) {
                            "a" -> stringResource(R.string.saves_eden_changed)
                            "b" -> stringResource(R.string.saves_native_changed)
                            else -> if (r.eden != null && r.native != null) stringResource(R.string.saves_choose) else stringResource(R.string.saves_one_side)
                        }, style = MaterialTheme.typography.bodySmall,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (r.eden != null) OutlinedButton(onClick = { onChoose(true) }, enabled = !busy && r.busy == null, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(if (r.nativeBackup != null) stringResource(R.string.saves_eden_to_zip) else stringResource(R.string.saves_use_eden))
                        }
                        if (r.native != null) OutlinedButton(onClick = { onChoose(false) }, enabled = !busy && r.busy == null, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(stringResource(R.string.saves_use_native))
                        }
                    }
                }
            }
        }
    }
}
