package com.nszconverter.ui.components

import com.nszconverter.R
import androidx.compose.ui.res.stringResource
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.nszconverter.util.GlobalFolders
import com.nszconverter.util.OpenFolderIn
import com.nszconverter.util.StartIn

/** Setup state that other screens can check: All files access and the Switch 1 folder. */
fun setupDone(ctx: android.content.Context) = GlobalFolders.allFilesAccess() && GlobalFolders.switch1(ctx) != null

/**
 * All files access + the Switch 1 and Switch 2 game folders, set once and used everywhere.
 * Re-reads itself when the app comes back from Android's settings.
 */
@Composable
fun SetupCard(modifier: Modifier = Modifier, title: String = stringResource(R.string.setup_setup)) {
    val ctx = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    val owner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) tick++ }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    @Suppress("UNUSED_EXPRESSION") tick
    val all = GlobalFolders.allFilesAccess()
    val s1 = GlobalFolders.switch1(ctx)
    val s2 = GlobalFolders.switch2(ctx)
    val se = GlobalFolders.eden(ctx)
    val sx = GlobalFolders.extract(ctx)
    val sn = GlobalFolders.nativeSaves(ctx)
    var err by remember { mutableIntStateOf(0) }
    val pick1 = rememberLauncherForActivityResult(OpenFolderIn(StartIn.SWITCH1)) { u ->
        u?.let { GlobalFolders.treeToPath(it) }?.let { GlobalFolders.setSwitch1(ctx, it); tick++ } ?: run { if (u != null) err = 1 }
    }
    val pick2 = rememberLauncherForActivityResult(OpenFolderIn(StartIn.SWITCH2)) { u ->
        u?.let { GlobalFolders.treeToPath(it) }?.let { GlobalFolders.setSwitch2(ctx, it); tick++ } ?: run { if (u != null) err = 2 }
    }
    val pickE = rememberLauncherForActivityResult(OpenFolderIn(StartIn.SWITCH1)) { u ->
        u?.let { GlobalFolders.treeToPath(it) }?.let { GlobalFolders.setEden(ctx, it); tick++ } ?: run { if (u != null) err = 3 }
    }
    val pickX = rememberLauncherForActivityResult(OpenFolderIn(StartIn.SWITCH1)) { u ->
        u?.let { GlobalFolders.treeToPath(it) }?.let { GlobalFolders.setExtract(ctx, it); tick++ } ?: run { if (u != null) err = 4 }
    }
    val pickN = rememberLauncherForActivityResult(OpenFolderIn(StartIn.SWITCH1)) { u ->
        u?.let { GlobalFolders.treeToPath(it) }?.let { GlobalFolders.setNativeSaves(ctx, it); tick++ } ?: run { if (u != null) err = 5 }
    }
    Card(modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            Step(
                done = all, n = 1, name = stringResource(R.string.ui_all_files_access),
                what = stringResource(R.string.ui_to_work_on_game_files_where),
                value = if (all) stringResource(R.string.ui_allowed) else stringResource(R.string.ui_not_allowed),
            ) { Button(onClick = { ctx.startActivity(GlobalFolders.allFilesIntent(ctx)) }) { Text(stringResource(R.string.setup_allow)) } }
            Step(
                done = s1 != null, n = 2, name = stringResource(R.string.ui_switch_1_games_folder),
                what = stringResource(R.string.ui_your_switch_1_games_new_nups),
                value = s1 ?: stringResource(R.string.ui_not_set),
            ) { OutlinedButton(onClick = { pick1.launch(null) }, enabled = all) { Text(if (s1 == null) stringResource(R.string.setup_choose) else stringResource(R.string.setup_change)) } }
            Step(
                done = s2 != null, n = 3, name = stringResource(R.string.ui_switch_2_games_dumps_folder_optional),
                what = stringResource(R.string.ui_your_switch_2_games_and_dumps),
                value = s2 ?: stringResource(R.string.ui_not_set),
            ) {
                Row {
                    OutlinedButton(onClick = { pick2.launch(null) }, enabled = all) { Text(if (s2 == null) stringResource(R.string.setup_choose) else stringResource(R.string.setup_change)) }
                    if (s2 != null) TextButton(onClick = { GlobalFolders.setSwitch2(ctx, null); tick++ }) { Text(stringResource(R.string.setup_clear)) }
                }
            }
            Step(
                done = se != null, n = 4, name = stringResource(R.string.ui_eden_games_folder_optional),
                what = stringResource(R.string.ui_where_nsz_files_for_eden_go),
                value = se ?: stringResource(R.string.ui_not_set),
            ) {
                Row {
                    OutlinedButton(onClick = { pickE.launch(null) }, enabled = all) { Text(if (se == null) stringResource(R.string.setup_choose) else stringResource(R.string.setup_change)) }
                    if (se != null) TextButton(onClick = { GlobalFolders.setEden(ctx, null); tick++ }) { Text(stringResource(R.string.setup_clear)) }
                }
            }
            Step(
                done = sx != null, n = 5, name = stringResource(R.string.ui_extract_folder_optional),
                what = stringResource(R.string.ui_where_extract_puts_files),
                value = sx ?: stringResource(R.string.ui_not_set),
            ) {
                Row {
                    OutlinedButton(onClick = { pickX.launch(null) }, enabled = all) { Text(if (sx == null) stringResource(R.string.setup_choose) else stringResource(R.string.setup_change)) }
                    if (sx != null) TextButton(onClick = { GlobalFolders.setExtract(ctx, null); tick++ }) { Text(stringResource(R.string.setup_clear)) }
                }
            }
            Step(
                done = sn != null, n = 6, name = stringResource(R.string.ui_native_saves_folder_optional),
                what = stringResource(R.string.saves_native_hint),
                value = sn ?: stringResource(R.string.ui_not_set),
            ) {
                Row {
                    OutlinedButton(onClick = { pickN.launch(null) }, enabled = all) { Text(if (sn == null) stringResource(R.string.setup_choose) else stringResource(R.string.setup_change)) }
                    if (sn != null) TextButton(onClick = { GlobalFolders.setNativeSaves(ctx, null); tick++ }) { Text(stringResource(R.string.setup_clear)) }
                }
                Text("⚠ " + stringResource(R.string.saves_banana_warning), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            if (!all) Text(stringResource(R.string.setup_allow_all_files_access_first_the), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (err != 0) Text(stringResource(R.string.setup_that_folder_isn_t_on_the), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
private fun Step(done: Boolean, n: Int, name: String, what: String, value: String, action: @Composable () -> Unit) {
    Column(Modifier.padding(vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (done) "✓" else "$n", style = MaterialTheme.typography.titleSmall,
                color = if (done) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(end = 10.dp))
            Column(Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.titleSmall)
                Text(value, style = MaterialTheme.typography.bodySmall, color = if (done) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
            }
            action()
        }
        Text(what, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 22.dp, top = 2.dp))
    }
}
