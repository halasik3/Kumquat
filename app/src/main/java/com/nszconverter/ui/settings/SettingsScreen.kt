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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.material3.TextButton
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

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    padding: PaddingValues,
    onLanguage: () -> Unit = {},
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
                    Text(stringResource(if (state.keysStatus is KeysStatus.Valid) R.string.settings_keys_change else R.string.onboarding_select_keys))
                }
            }

            Divider()

            // -------- title.keys (optional)
            Section(stringResource(R.string.settings_title_keys_optional)) {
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
                        android.widget.Toast.makeText(ctx, com.nszconverter.util.Tr.s(R.string.msg_1_s_new_title_keys_2, added, n), android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
                Text(
                    stringResource(R.string.settings_only_if_kumquat_says_a_game),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(4.dp))
                Text(if (n > 0) stringResource(R.string.settings_1_s_title_keys, n) else stringResource(R.string.settings_none_added), style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(8.dp))
                androidx.compose.foundation.layout.Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { pickTitle.launch(arrayOf("*/*")) }) { Text(if (n > 0) stringResource(R.string.settings_add_more) else stringResource(R.string.settings_add_title_keys)) }
                    if (n > 0) androidx.compose.material3.OutlinedButton(onClick = { com.nszconverter.util.TitleKeys.clear(ctx); n = 0 }) { Text(stringResource(R.string.settings_remove)) }
                }
            }

            Divider()

            com.nszconverter.update.UpdateCard()

            Divider()

            // -------- All files access + game folders
            com.nszconverter.ui.components.SetupCard(title = stringResource(R.string.ui_files_and_game_folders))

            Divider()

            // -------- Extra folders searched for game files
            Section(stringResource(R.string.settings_keep_update_files)) {
                val ctx2 = androidx.compose.ui.platform.LocalContext.current
                var keep by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(com.nszconverter.util.UpdateKeep.get(ctx2)) }
                com.nszconverter.ui.components.UpdateKeepChooser(keep) { keep = it; com.nszconverter.util.UpdateKeep.set(ctx2, it) }
            }
            Section(stringResource(R.string.settings_other_folders_to_search)) {
                com.nszconverter.ui.components.SearchFoldersEditor()
            }

            Divider()

            // -------- Language: Android 13+ has a per-app language setting (the list comes from the languages Kumquat has)
            Section(stringResource(R.string.settings_language)) {
                val ctxL = androidx.compose.ui.platform.LocalContext.current
                Text(stringResource(R.string.settings_language_body), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val now = remember { com.nszconverter.util.Lang.current(ctxL) }
                androidx.compose.material3.TextButton(onClick = onLanguage) {
                    Text(stringResource(R.string.settings_language_change, if (now.isEmpty()) stringResource(R.string.language_phone)
                        else com.nszconverter.util.Lang.name(now.substringBefore(','))))
                }
                // translators: see their strings.xml in the app straight away, before sending it in
                fun activity(c: android.content.Context): android.app.Activity? {
                    var x: android.content.Context? = c
                    while (x is android.content.ContextWrapper) { if (x is android.app.Activity) return x; x = x.baseContext }
                    return null
                }
                val pick = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
                    if (uri != null) runCatching { com.nszconverter.util.TranslationPreview.load(ctxL, uri) }
                        .onSuccess { activity(ctxL)?.recreate() }
                        .onFailure { android.widget.Toast.makeText(ctxL, it.message, android.widget.Toast.LENGTH_LONG).show() }
                }
                if (com.nszconverter.util.TranslationPreview.active) {
                    Text(stringResource(R.string.settings_translation_showing), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                    androidx.compose.foundation.layout.Row {
                        androidx.compose.material3.TextButton(onClick = { pick.launch(arrayOf("text/xml", "application/xml", "text/plain", "*/*")) }) { Text(stringResource(R.string.settings_translation_reload)) }
                        androidx.compose.material3.TextButton(onClick = { com.nszconverter.util.TranslationPreview.stop(ctxL); activity(ctxL)?.recreate() }) { Text(stringResource(R.string.settings_translation_stop)) }
                    }
                } else androidx.compose.material3.TextButton(onClick = { pick.launch(arrayOf("text/xml", "application/xml", "text/plain", "*/*")) }) {
                    Text(stringResource(R.string.settings_translation_try))
                }
            }

            Divider()

            // -------- The native ports' game lists (moved here from Repack) and DLC names
            Section(stringResource(R.string.settings_game_lists)) {
                val ctx3 = androidx.compose.ui.platform.LocalContext.current
                val scope3 = androidx.compose.runtime.rememberCoroutineScope()
                val p by com.nszconverter.nup.GameLists.peanuts.status.collectAsStateWithLifecycle()
                val b by com.nszconverter.nup.GameLists.banana.status.collectAsStateWithLifecycle()
                Text(stringResource(R.string.settings_which_games_peanuts_native_and_banana),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(6.dp))
                com.nszconverter.ui.repack.GameListStatus(listOf("Peanuts Native" to p, "Banana Native" to b), onUpdate = null)
                Spacer(Modifier.height(10.dp))
                ForkListsEditor()
                Spacer(Modifier.height(10.dp))
                var dlcOnline by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(com.nszconverter.nup.DlcNames.enabled(ctx3)) }
                // the switch beside its title only; the explanation runs full width below it
                androidx.compose.foundation.layout.Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Text(stringResource(R.string.settings_look_up_dlc_names_online), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    androidx.compose.material3.Switch(dlcOnline, { dlcOnline = it; com.nszconverter.nup.DlcNames.setEnabled(ctx3, it) })
                }
                Text(stringResource(R.string.settings_dlc_files_carry_no_name_kumquat),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(10.dp))
                var artOnline by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(com.nszconverter.nup.GameIcons.onlineEnabled(ctx3)) }
                androidx.compose.foundation.layout.Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Text(stringResource(R.string.art_online), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    androidx.compose.material3.Switch(artOnline, { artOnline = it; com.nszconverter.nup.GameIcons.setOnlineEnabled(ctx3, it) })
                }
                Text(stringResource(R.string.art_online_note),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(10.dp))
                SteamGridKey()
                androidx.compose.runtime.LaunchedEffect(Unit) { com.nszconverter.nup.DlcNames.request(ctx3, emptyList()) }
                val known by com.nszconverter.nup.DlcNames.names.collectAsStateWithLifecycle()
                val err by com.nszconverter.nup.DlcNames.lastError.collectAsStateWithLifecycle()
                if (dlcOnline) Text(stringResource(R.string.settings_1_s_dlc_names_known, known.size) + (err?.let { stringResource(R.string.settings_last_lookup_failed_1_s, it) } ?: ""),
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
                Text(stringResource(R.string.opt_nsz_level_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val o = com.nszconverter.util.Opts
                Choice(stringResource(R.string.opt_nup_level), listOf(1 to stringResource(R.string.opt_nup_level_1), 3 to stringResource(R.string.opt_nup_level_3),
                    9 to stringResource(R.string.opt_nup_level_9), 19 to stringResource(R.string.opt_nup_level_19)), o.nupLevel, o::useNupLevel,
                    stringResource(R.string.opt_nup_level_note))
                val cores = o.cores()
                Choice(stringResource(R.string.opt_threads), listOf(0 to stringResource(R.string.opt_threads_auto)) + listOf(1, 2, 4, 6, 8).filter { it <= cores }.map { it to "$it" },
                    o.threads, o::useThreads, stringResource(R.string.opt_threads_note, cores))
                Choice(stringResource(R.string.opt_names), listOf("detailed" to "Title (game + update 1.5.0 + 3 DLCs)", "id" to "Title [0100…] (game + update 1.5.0 + 3 DLCs)", "plain" to "Title"),
                    o.nameStyle, o::useNameStyle, stringResource(R.string.opt_names_note))
                if (o.nameStyle == "plain") Choice(stringResource(R.string.opt_name_taken), listOf("replace" to stringResource(R.string.opt_name_taken_replace), "number" to stringResource(R.string.opt_name_taken_number)),
                    o.nameTaken, o::useNameTaken, stringResource(R.string.opt_name_taken_note))
            }

            Divider()

            // -------- Other devices: on, or this device only (no pairing, sending or network use)
            Section(stringResource(R.string.opt_other_devices)) {
                val o = com.nszconverter.util.Opts
                Choice(stringResource(R.string.opt_other_devices_use), listOf(true to stringResource(R.string.opt_other_devices_on), false to stringResource(R.string.opt_other_devices_off)),
                    o.linkEnabled, o::useLinkEnabled, stringResource(if (o.linkEnabled) R.string.opt_other_devices_on_note else R.string.opt_other_devices_off_note))
            }

            Divider()

            // -------- Clean up
            Section(stringResource(R.string.opt_cleanup)) {
                val o = com.nszconverter.util.Opts
                Choice(stringResource(R.string.opt_cleanup_how), listOf("delete" to stringResource(R.string.opt_cleanup_delete), "trash" to stringResource(R.string.opt_cleanup_trash)),
                    o.cleanup, o::useCleanup, stringResource(R.string.opt_cleanup_trash_note))
                ToggleRow(label = stringResource(R.string.opt_cleanup_tick), checked = o.cleanupTick, onCheckedChange = o::useCleanupTick)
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
                val ctx = androidx.compose.ui.platform.LocalContext.current
                val ds = com.nszconverter.util.DateStyle
                val system = stringResource(R.string.settings_theme_system)
                Spacer(Modifier.height(16.dp))
                Text(stringResource(R.string.settings_date_format), style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(8.dp))
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ds.dates.forEach { v ->
                        val sample = ds.date(ds.sample, v)
                        FilterChip(selected = ds.date == v, onClick = { ds.setDate(ctx, v) },
                            label = { Text(if (v == ds.SYSTEM) "$system ($sample)" else sample) })
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(stringResource(R.string.settings_time_format), style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(8.dp))
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ds.times.forEach { v ->
                        val sample = ds.time(ds.sample, v)
                        FilterChip(selected = ds.time == v, onClick = { ds.setTime(ctx, v) },
                            label = { Text(if (v == ds.SYSTEM) "$system ($sample)" else sample) })
                    }
                }
                Text(stringResource(R.string.settings_date_format_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            Divider()

            // -------- Advanced
            Section(stringResource(R.string.settings_section_advanced)) {
                ToggleRow(
                    label = stringResource(R.string.settings_keep_screen_on),
                    checked = state.prefs.keepScreenOn,
                    onCheckedChange = viewModel::setKeepScreenOn,
                )
                if (state.prefs.keepScreenOn) {
                    Text(stringResource(R.string.settings_wait_screen), style = MaterialTheme.typography.bodyMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("off" to R.string.settings_wait_off, "dim" to R.string.settings_wait_dim, "black" to R.string.settings_wait_black).forEach { (k, r) ->
                            androidx.compose.material3.FilterChip(selected = com.nszconverter.util.Opts.waitScreen == k, onClick = { com.nszconverter.util.Opts.useWaitScreen(k) }, label = { Text(stringResource(r)) })
                        }
                    }
                    Text(stringResource(R.string.settings_wait_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                ToggleRow(
                    label = stringResource(R.string.settings_notifications),
                    checked = state.prefs.notificationsEnabled,
                    onCheckedChange = viewModel::setNotifications,
                )
                ToggleRow(label = stringResource(R.string.opt_vibrate), checked = com.nszconverter.util.Opts.vibrate, onCheckedChange = com.nszconverter.util.Opts::useVibrate)
            }

            Divider()

            // -------- About
            Section(stringResource(R.string.settings_section_about)) {
                androidx.compose.foundation.layout.Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    com.nszconverter.ui.components.KumquatIconTile(60.dp)
                    Spacer(Modifier.width(14.dp))
                    Column {
                        Text(stringResource(R.string.settings_kumquat), style = MaterialTheme.typography.headlineSmall)
                        Text(stringResource(R.string.settings_version_1_s_nsz_2_s, BuildConfig.VERSION_NAME, state.nszVersion), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Spacer(Modifier.height(8.dp))
                LinkText(text = "github.com/halasik3/Kumquat", url = "https://github.com/halasik3/Kumquat")
                Spacer(Modifier.height(12.dp))
                Text(stringResource(R.string.settings_author), style = MaterialTheme.typography.bodyMedium)
                LinkText(
                    text = "github.com/ArticunoFruna/nsz-to-nsp-android",
                    url = "https://github.com/ArticunoFruna/nsz-to-nsp-android",
                )
                Spacer(Modifier.height(8.dp))
                Text(stringResource(R.string.settings_credits), style = MaterialTheme.typography.bodyMedium)
                LinkText(
                    text = stringResource(R.string.settings_github_nsz),
                    url = "https://github.com/nicoboss/nsz",
                )
                Spacer(Modifier.height(8.dp))
                Text(stringResource(R.string.settings_fonts_fredoka_and_nunito_sil_open), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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

/** A setting picked from a few chips, with a note under it. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun <T> Choice(title: String, options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit, note: String? = null) {
    Spacer(Modifier.height(12.dp))
    Text(title, style = MaterialTheme.typography.bodyMedium)
    Spacer(Modifier.height(6.dp))
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (v, l) -> FilterChip(selected = v == selected, onClick = { onSelect(v) }, label = { Text(l, maxLines = 1) }) }
    }
    if (note != null) Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** Native forks' game lists: each on or off, custom ones removable, and Add a fork with a Check of what its link holds. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun ForkListsEditor() {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val changed by com.nszconverter.nup.ForkLists.changed.collectAsStateWithLifecycle()
    val forks = androidx.compose.runtime.remember(changed) { com.nszconverter.nup.ForkLists.all(ctx) }
    var tick by remember { mutableStateOf(0) }
    var adding by remember { mutableStateOf(false) }
    Text(stringResource(R.string.fork_title), style = MaterialTheme.typography.bodyLarge)
    Text(stringResource(R.string.fork_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    androidx.compose.runtime.LaunchedEffect(changed) { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.nszconverter.nup.ForkLists.refreshAll(ctx) }; tick++ }
    forks.forEach { f ->
        val st by f.status.collectAsStateWithLifecycle()
        var on by remember(f.key, tick) { mutableStateOf(f.enabled(ctx)) }
        androidx.compose.foundation.layout.Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
            Column(Modifier.weight(1f)) {
                Text(f.label + if (f.builtIn) " · " + stringResource(R.string.fork_built_in) else "", style = MaterialTheme.typography.bodyMedium)
                Text(when {
                    st.updating -> stringResource(R.string.fork_checking)
                    st.failed != null && st.games == 0 -> stringResource(R.string.fork_failed, st.failed!!)
                    st.games == 0 -> stringResource(R.string.fork_not_fetched)
                    else -> stringResource(R.string.fork_games, st.games)
                }, style = MaterialTheme.typography.bodySmall, color = if (st.failed != null && st.games == 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (!f.builtIn) TextButton(onClick = { com.nszconverter.nup.ForkLists.remove(ctx, f.key) }) { Text(stringResource(R.string.fork_remove)) }
            Switch(checked = on, onCheckedChange = { on = it; f.setEnabled(ctx, it) })
        }
    }
    androidx.compose.foundation.layout.Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
        OutlinedButton(onClick = { adding = true }) { Text(stringResource(R.string.fork_add)) }
        TextButton(onClick = { scope.launch(kotlinx.coroutines.Dispatchers.IO) { com.nszconverter.nup.GameLists.refreshAll(ctx, force = true) } }) { Text(stringResource(R.string.fork_update_all)) }
    }
    if (adding) AddForkDialog { adding = false }
}

@Composable
private fun AddForkDialog(onDone: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    var link by remember { mutableStateOf("") }
    var checking by remember { mutableStateOf(false) }
    var found by remember { mutableStateOf<List<com.nszconverter.nup.ListParser.Row>?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    androidx.compose.material3.AlertDialog(onDismissRequest = onDone,
        title = { Text(stringResource(R.string.fork_add)) },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            androidx.compose.material3.OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.fork_name)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            androidx.compose.material3.OutlinedTextField(link, { link = it; found = null; err = null }, label = { Text(stringResource(R.string.fork_link)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Text(stringResource(R.string.fork_link_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (checking) androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth())
            err?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            found?.let { rows ->
                if (rows.isEmpty()) Text(stringResource(R.string.fork_none), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                else {
                    Text(stringResource(R.string.fork_found, rows.size, rows.count { it.id.startsWith("01") }, rows.count { it.id.startsWith("04") }), style = MaterialTheme.typography.bodyMedium)
                    val ex = rows.count { it.status == "Experimental" }; val br = rows.count { it.status == "Broken" }
                    if (ex + br > 0) Text(stringResource(R.string.fork_found_status, ex, br), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    rows.take(4).forEach { r -> Text("· ${r.name}" + (if (r.versions.isNotBlank()) " — ${r.versions}" else "") + (if (r.status.isNotBlank()) " (${r.status.lowercase()})" else ""),
                        style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) }
                }
            }
        } },
        confirmButton = {
            val ok = found?.isNotEmpty() == true && name.isNotBlank()
            if (ok) Button(onClick = {
                val f = com.nszconverter.nup.ForkLists.add(ctx, name, link)
                scope.launch(kotlinx.coroutines.Dispatchers.IO) { f.refresh(ctx, force = true) }
                onDone()
            }) { Text(stringResource(R.string.fork_add_it)) }
            else TextButton(enabled = link.isNotBlank() && !checking, onClick = {
                checking = true; err = null
                scope.launch {
                    val r = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { com.nszconverter.nup.ForkLists.check(link) } }
                    checking = false
                    r.onSuccess { found = it }.onFailure { err = it.message ?: it.javaClass.simpleName }
                }
            }) { Text(stringResource(R.string.fork_check)) }
        },
        dismissButton = { TextButton(onClick = onDone) { Text(stringResource(R.string.link_cancel)) } })
}

/** The optional SteamGridDB key: typed in hidden, saved, tested. Saving looks up games with no artwork again. */
@Composable
private fun SteamGridKey() {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var saved by remember { mutableStateOf(com.nszconverter.nup.SteamGrid.key(ctx)) }
    var text by remember { mutableStateOf(saved) }
    var result by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }
    val okText = stringResource(R.string.sgdb_ok)
    Text(stringResource(R.string.sgdb_title), style = MaterialTheme.typography.bodyLarge)
    Text(stringResource(R.string.sgdb_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    androidx.compose.material3.OutlinedTextField(text, { text = it; result = null }, singleLine = true,
        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
    androidx.compose.foundation.layout.Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        OutlinedButton(enabled = text.trim() != saved, onClick = {
            com.nszconverter.nup.SteamGrid.setKey(ctx, text); saved = text.trim(); result = null
            com.nszconverter.nup.GameIcons.retryOnline(ctx)
        }) { Text(stringResource(R.string.sgdb_save)) }
        TextButton(enabled = saved.isNotEmpty() && !testing, onClick = {
            testing = true
            scope.launch { val e = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.nszconverter.nup.SteamGrid.test(ctx) }
                result = e?.let { com.nszconverter.util.Tr.s(R.string.sgdb_bad, it) } ?: okText; testing = false }
        }) { Text(stringResource(R.string.sgdb_test)) }
        if (saved.isNotEmpty()) TextButton(onClick = { com.nszconverter.nup.SteamGrid.setKey(ctx, ""); saved = ""; text = ""; result = null }) { Text(stringResource(R.string.sgdb_remove)) }
    }
    result?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = if (it == okText) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error) }
}
