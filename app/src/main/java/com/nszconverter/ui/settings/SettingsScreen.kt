package com.nszconverter.ui.settings

import com.nszconverter.ui.theme.handheldClickable
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.Divider
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import kotlin.math.roundToInt
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import kotlinx.coroutines.launch
import com.nszconverter.ui.components.readableWidth
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nszconverter.BuildConfig
import com.nszconverter.R
import com.nszconverter.domain.model.KeysStatus
import com.nszconverter.domain.model.ThemeMode

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    padding: PaddingValues,
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    val pickKeys = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.onKeysSelected(uri)
    }
    val pickOutput = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) viewModel.onOutputSelected(uri)
    }

    Scaffold(
        modifier = Modifier.padding(padding),
        topBar = { CenterAlignedTopAppBar(title = { Text(stringResource(R.string.settings_title)) }) },
    ) { inner ->
        Column(
            modifier = Modifier
                .padding(inner)
                .readableWidth()
                .verticalScroll(rememberScrollState()),
        ) {
            // -------- Keys
            Section(stringResource(R.string.settings_section_keys)) {
                val keysLabel = when (val k = state.keysStatus) {
                    is KeysStatus.Valid -> stringResource(R.string.settings_keys_status_ok, k.keyCount)
                    is KeysStatus.Invalid -> stringResource(R.string.settings_keys_status_invalid)
                    KeysStatus.NotConfigured -> stringResource(R.string.settings_keys_status_missing)
                }
                Text(keysLabel, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                Button(onClick = { pickKeys.launch(arrayOf("*/*")) }) {
                    Text(stringResource(R.string.settings_keys_change))
                }
            }

            Divider()

            // -------- title.keys (optional)
            Section("Title keys (optional)") {
                val ctx = androidx.compose.ui.platform.LocalContext.current
                var n by androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(com.nszconverter.util.TitleKeys.count(ctx)) }
                val scope = androidx.compose.runtime.rememberCoroutineScope()
                val pickTitle = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
                    if (uri != null) scope.launch {
                        val added = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            val t = runCatching { ctx.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) } }.getOrNull().orEmpty()
                            com.nszconverter.util.TitleKeys.add(ctx, t)
                        }
                        n = com.nszconverter.util.TitleKeys.count(ctx)
                        android.widget.Toast.makeText(ctx, "$added new title keys, $n in total", android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
                Text(
                    "Only if Kumquat says a game's title key is missing.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(4.dp))
                Text(if (n > 0) "$n title keys" else "None added", style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(8.dp))
                androidx.compose.foundation.layout.Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { pickTitle.launch(arrayOf("*/*")) }) { Text(if (n > 0) "Add more" else "Add title.keys") }
                    if (n > 0) androidx.compose.material3.OutlinedButton(onClick = { com.nszconverter.util.TitleKeys.clear(ctx); n = 0 }) { Text("Remove") }
                }
            }

            Divider()

            com.nszconverter.update.UpdateCard()

            Divider()

            // -------- All files access + game folders
            com.nszconverter.ui.components.SetupCard(title = "Files and game folders")

            Divider()

            // -------- Extra folders searched for game files
            Section("Keep update files") {
                val ctx2 = androidx.compose.ui.platform.LocalContext.current
                var keep by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(com.nszconverter.util.UpdateKeep.get(ctx2)) }
                com.nszconverter.ui.components.UpdateKeepChooser(keep) { keep = it; com.nszconverter.util.UpdateKeep.set(ctx2, it) }
            }
            Section("Other folders to search") {
                com.nszconverter.ui.components.SearchFoldersEditor()
            }

            Divider()

            // -------- The native ports' game lists (moved here from Repack) and DLC names
            Section("Game lists") {
                val ctx3 = androidx.compose.ui.platform.LocalContext.current
                val scope3 = androidx.compose.runtime.rememberCoroutineScope()
                val p by com.nszconverter.nup.GameLists.peanuts.status.collectAsStateWithLifecycle()
                val b by com.nszconverter.nup.GameLists.banana.status.collectAsStateWithLifecycle()
                Text("Which games Peanuts Native and Banana Native play, and the version each is made for. Updated by itself once a day.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(6.dp))
                com.nszconverter.ui.repack.GameListStatus(listOf("Peanuts Native" to p, "Banana Native" to b)) {
                    scope3.launch(kotlinx.coroutines.Dispatchers.IO) { com.nszconverter.nup.GameLists.refreshAll(ctx3, force = true) }
                }
                Spacer(Modifier.height(10.dp))
                var dlcOnline by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(com.nszconverter.nup.DlcNames.enabled(ctx3)) }
                androidx.compose.foundation.layout.Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
                        Text("Look up DLC names online", style = MaterialTheme.typography.bodyLarge)
                        Text("DLC files carry no name. Kumquat asks the open Nlib title database (api.nlib.cc) once per DLC, sending only its title id. Off: DLC are shown by number.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    androidx.compose.material3.Switch(dlcOnline, { dlcOnline = it; com.nszconverter.nup.DlcNames.setEnabled(ctx3, it) })
                }
                val known by com.nszconverter.nup.DlcNames.names.collectAsStateWithLifecycle()
                val err by com.nszconverter.nup.DlcNames.lastError.collectAsStateWithLifecycle()
                if (dlcOnline) Text("${known.size} DLC names known" + (err?.let { " · last lookup failed: $it" } ?: ""),
                    style = MaterialTheme.typography.bodySmall, color = if (err != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
            }

            Divider()

            // -------- Output
            Section(stringResource(R.string.settings_section_output)) {
                val label = state.prefs.defaultOutputUri ?: stringResource(R.string.settings_output_folder_none)
                Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = { pickOutput.launch(null) }) {
                    Text(stringResource(R.string.settings_output_folder))
                }
                ToggleRow(
                    label = stringResource(R.string.settings_delete_source),
                    checked = state.prefs.deleteSourceOnSuccess,
                    onCheckedChange = viewModel::setDeleteSource,
                )
                ToggleRow(
                    label = stringResource(R.string.settings_verify_integrity),
                    checked = state.prefs.verifyIntegrity,
                    onCheckedChange = viewModel::setVerify,
                )
                Spacer(Modifier.height(8.dp))
                var level by remember(state.prefs.compressionLevel) {
                    mutableFloatStateOf(state.prefs.compressionLevel.toFloat())
                }
                Text(
                    stringResource(R.string.settings_compression_level, level.roundToInt()),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Slider(
                    value = level,
                    onValueChange = { level = it },
                    onValueChangeFinished = { viewModel.setCompressionLevel(level.roundToInt()) },
                    valueRange = 1f..22f,
                    steps = 20,
                )
                Text(
                    stringResource(R.string.settings_compression_level_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Divider()

            // -------- Appearance
            Section(stringResource(R.string.settings_section_appearance)) {
                Text(stringResource(R.string.settings_theme), style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThemeChip(state.prefs.themeMode, ThemeMode.SYSTEM, stringResource(R.string.settings_theme_system), viewModel::setTheme)
                    ThemeChip(state.prefs.themeMode, ThemeMode.LIGHT, stringResource(R.string.settings_theme_light), viewModel::setTheme)
                    ThemeChip(state.prefs.themeMode, ThemeMode.DARK, stringResource(R.string.settings_theme_dark), viewModel::setTheme)
                }
            }

            Divider()

            // -------- Advanced
            Section(stringResource(R.string.settings_section_advanced)) {
                ToggleRow(
                    label = stringResource(R.string.settings_keep_screen_on),
                    checked = state.prefs.keepScreenOn,
                    onCheckedChange = viewModel::setKeepScreenOn,
                )
                ToggleRow(
                    label = stringResource(R.string.settings_notifications),
                    checked = state.prefs.notificationsEnabled,
                    onCheckedChange = viewModel::setNotifications,
                )
            }

            Divider()

            // -------- About
            Section(stringResource(R.string.settings_section_about)) {
                androidx.compose.foundation.layout.Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    com.nszconverter.ui.components.KumquatIconTile(60.dp)
                    Spacer(Modifier.width(14.dp))
                    Column {
                        Text("Kumquat", style = MaterialTheme.typography.headlineSmall)
                        Text("Version ${BuildConfig.VERSION_NAME} · nsz ${state.nszVersion}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Spacer(Modifier.height(8.dp))
                LinkText(text = "github.com/halasik3/Kumquat", url = "https://github.com/halasik3/Kumquat")
                Spacer(Modifier.height(12.dp))
                Text(stringResource(R.string.settings_author), style = MaterialTheme.typography.bodyMedium)
                LinkText(
                    text = stringResource(R.string.settings_github_author),
                    url = "https://github.com/ArticunoFruna",
                )
                Spacer(Modifier.height(8.dp))
                Text(stringResource(R.string.settings_credits), style = MaterialTheme.typography.bodyMedium)
                LinkText(
                    text = stringResource(R.string.settings_github_nsz),
                    url = "https://github.com/nicoboss/nsz",
                )
                Spacer(Modifier.height(8.dp))
                Text("Fonts: Fredoka and Nunito (SIL Open Font License 1.1).", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(12.dp))
                Text(stringResource(R.string.settings_legal_full), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(8.dp))
        content()
    }
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun ThemeChip(current: ThemeMode, mode: ThemeMode, label: String, onSelect: (ThemeMode) -> Unit) {
    FilterChip(
        selected = current == mode,
        onClick = { onSelect(mode) },
        label = { Text(label) },
    )
}

@Composable
private fun LinkText(text: String, url: String) {
    val uriHandler = LocalUriHandler.current
    Text(
        text = text,
        modifier = Modifier
            .padding(vertical = 2.dp)
            .handheldClickable(MaterialTheme.shapes.small) { runCatching { uriHandler.openUri(url) } },
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.primary,
    )
}
