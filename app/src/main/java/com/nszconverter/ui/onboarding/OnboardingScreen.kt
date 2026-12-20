package com.nszconverter.ui.onboarding

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.background
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.SettingsSuggest
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nszconverter.R
import com.nszconverter.domain.model.KeysStatus
import kotlinx.coroutines.launch

@OptIn(ExperimentalFoundationApi::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun OnboardingScreen(
    onFinished: () -> Unit,
    viewModel: OnboardingViewModel = hiltViewModel(),
) {
    val keys by viewModel.keys.collectAsStateWithLifecycle()
    val importing by viewModel.importing.collectAsStateWithLifecycle()
    val pagerState = rememberPagerState(pageCount = { 3 })
    val scope = rememberCoroutineScope()
    // Switch 2 dump folders are already decrypted: someone who only has those can go on without prod.keys
    // (the tools that need keys still ask for them; Settings › prod.keys adds them later)
    var skipKeys by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    // re-read on return from Android's settings, so Get started lights up once access is given
    var allFiles by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(com.nszconverter.util.GlobalFolders.allFilesAccess()) }
    val owner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(owner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) allFiles = com.nszconverter.util.GlobalFolders.allFilesAccess() }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }

    val pickKeys = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.onKeysSelected(uri)
    }

    Column(modifier = Modifier.fillMaxSize().padding(top = 24.dp, bottom = 16.dp)) {
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) { page ->
            when (page) {
                0 -> PageColumn(Modifier.padding(horizontal = 24.dp), Alignment.CenterHorizontally) {
                    com.nszconverter.ui.components.KumquatHero(stringResource(R.string.onboarding_title_1))
                    Spacer(Modifier.height(20.dp))
                    Text(
                        stringResource(R.string.onboarding_body_1),
                        style = MaterialTheme.typography.bodyLarge,
                        textAlign = TextAlign.Center,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    run {
                        Spacer(Modifier.height(16.dp))
                        Text(
                            stringResource(R.string.onboarding_disclaimer),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 24.dp),
                        )
                    }
                }
                1 -> OnboardingPage(
                    icon = Icons.Outlined.Key,
                    title = stringResource(R.string.onboarding_title_3),
                    body = stringResource(R.string.onboarding_body_2) + "\n\n" + stringResource(R.string.onboarding_body_3),
                    extra = {
                        Spacer(Modifier.height(24.dp))
                        // the skip sits beside the keys button (not under the status line), so it shows wherever the button does
                        androidx.compose.foundation.layout.FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (importing) CircularProgressIndicator()
                            else Button(onClick = { pickKeys.launch(arrayOf("*/*")) }) { Text(stringResource(R.string.onboarding_select_keys)) }
                            if (keys !is KeysStatus.Valid && !skipKeys) OutlinedButton(onClick = { skipKeys = true; scope.launch { pagerState.animateScrollToPage(2) } }) {
                                Text(stringResource(R.string.setup_skip_keys_switch2))
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        KeysStatusLine(keys)
                        if (keys !is KeysStatus.Valid && skipKeys) {
                            Spacer(Modifier.height(8.dp))
                            Text(stringResource(R.string.setup_keys_skipped), style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                        }
                    },
                )
                2 -> PageColumn(Modifier.padding(horizontal = 16.dp), Alignment.Start) {
                    Text(stringResource(R.string.setup_files_and_folders), style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(bottom = 8.dp))
                    Text(stringResource(R.string.setup_set_these_once_every_tool_then),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(12.dp))
                    com.nszconverter.ui.components.SetupCard(title = stringResource(R.string.ui_setup))
                    Spacer(Modifier.height(12.dp))
                    val ctx = androidx.compose.ui.platform.LocalContext.current
                    var keep by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(com.nszconverter.util.UpdateKeep.get(ctx) ?: com.nszconverter.util.UpdateKeep.BOTH) }
                    androidx.compose.runtime.LaunchedEffect(Unit) { if (com.nszconverter.util.UpdateKeep.get(ctx) == null) com.nszconverter.util.UpdateKeep.set(ctx, keep) }
                    Text(stringResource(R.string.setup_keep_update_files), style = MaterialTheme.typography.titleMedium)
                    com.nszconverter.ui.components.UpdateKeepChooser(keep) { keep = it; com.nszconverter.util.UpdateKeep.set(ctx, it) }
                }
            }
        }

        PagerIndicator(pagerState.currentPage, 3)
        Spacer(Modifier.height(16.dp))

        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            if (pagerState.currentPage > 0) {
                OutlinedButton(onClick = { scope.launch { pagerState.animateScrollToPage(pagerState.currentPage - 1) } }) {
                    Text(stringResource(R.string.onboarding_back))
                }
            } else {
                Spacer(Modifier.width(1.dp))
            }

            if (pagerState.currentPage < 2) {
                Button(onClick = { scope.launch { pagerState.animateScrollToPage(pagerState.currentPage + 1) } }) {
                    Text(stringResource(R.string.onboarding_next))
                }
            } else {
                Button(
                    onClick = { viewModel.finishOnboarding(onFinished) },
                    enabled = (keys is KeysStatus.Valid || skipKeys) && allFiles,
                ) {
                    Text(when {
                        keys !is KeysStatus.Valid && !skipKeys -> stringResource(R.string.setup_add_prod_keys_first_page_2)
                        !allFiles -> stringResource(R.string.setup_allow_all_files_access_first)
                        else -> stringResource(R.string.onboarding_finish)
                    })
                }
            }
        }
    }
}

@Composable
private fun OnboardingPage(
    icon: ImageVector,
    title: String,
    body: String,
    extra: @Composable () -> Unit = {},
) {
    PageColumn(Modifier.padding(horizontal = 24.dp), Alignment.CenterHorizontally) {
        Icon(
            icon, null,
            modifier = Modifier.size(72.dp),
            tint = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.height(24.dp))
        Text(title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        Spacer(Modifier.height(12.dp))
        Text(
            body,
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        extra()
    }
}

/** A setup page: centred when it fits, scrolls when it doesn't (small screens, big font sizes, longer translations) instead of cutting text off. */
@Composable
private fun PageColumn(modifier: Modifier, align: Alignment.Horizontal, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
        val h = maxHeight
        Column(
            Modifier.fillMaxSize().verticalScroll(androidx.compose.foundation.rememberScrollState())
                .heightIn(min = h).then(modifier).padding(vertical = 8.dp),
            horizontalAlignment = align,
            verticalArrangement = Arrangement.Center,
            content = content,
        )
    }
}

@Composable
private fun PagerIndicator(currentPage: Int, total: Int) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Center,
    ) {
        repeat(total) { i ->
            val active = i == currentPage
            Box(
                modifier = Modifier
                    .padding(4.dp)
                    .size(if (active) 10.dp else 8.dp)
                    .clip(CircleShape)
                    .background(
                        if (active) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.surfaceVariant,
                    )
            )
        }
    }
}

@Composable
private fun KeysStatusLine(status: KeysStatus) {
    val text = when (status) {
        is KeysStatus.Valid -> "✓ " + com.nszconverter.util.Tr.s(com.nszconverter.R.string.settings_keys_status_ok, status.keyCount)
        is KeysStatus.Invalid -> "✗ " + com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_invalid_file, status.rawError)
        KeysStatus.NotConfigured -> ""
    }
    if (text.isNotEmpty()) {
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}
