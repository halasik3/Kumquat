package com.nszconverter.ui.repack

import com.nszconverter.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Compress
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.SportsEsports
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.nszconverter.ui.components.GuideCard
import com.nszconverter.ui.theme.handheldClickable

/** Repack: a short menu; each tool opens on a page of its own. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RepackScreen(padding: PaddingValues, open: (String) -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val peanuts by com.nszconverter.nup.GameLists.peanuts.status.collectAsState()
    val banana by com.nszconverter.nup.GameLists.banana.status.collectAsState()
    val snack = androidx.compose.runtime.remember { androidx.compose.material3.SnackbarHostState() }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.nszconverter.nup.GameLists.refreshAll(ctx) }
    }
    var shownP by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableIntStateOf(0) }
    var shownB by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableIntStateOf(0) }
    androidx.compose.runtime.LaunchedEffect(peanuts.changeSerial, banana.changeSerial) {
        if (peanuts.changeSerial > shownP && peanuts.changes != null) {
            shownP = peanuts.changeSerial
            snack.showSnackbar(com.nszconverter.util.Tr.s(R.string.msg_peanuts_native_s_game_list_updated, peanuts.changes))
        }
        if (banana.changeSerial > shownB && banana.changes != null) {
            shownB = banana.changeSerial
            snack.showSnackbar(com.nszconverter.util.Tr.s(R.string.msg_banana_native_s_game_list_updated, banana.changes))
        }
    }
    val red = MaterialTheme.colorScheme.primary
    val blue = MaterialTheme.colorScheme.secondary
    val amber = MaterialTheme.colorScheme.tertiary
    Scaffold(
        modifier = Modifier.padding(padding),
        topBar = { CenterAlignedTopAppBar(title = { Text(stringResource(R.string.repack_repack), style = MaterialTheme.typography.titleLarge) }) },
        snackbarHost = { androidx.compose.material3.SnackbarHost(snack) },
    ) { inner ->
        // as many columns as fit (2 in portrait, 3–4 in landscape), so every tool is on screen at once
        androidx.compose.foundation.lazy.grid.LazyVerticalGrid(
            columns = androidx.compose.foundation.lazy.grid.GridCells.Adaptive(minSize = 180.dp),
            modifier = Modifier.padding(inner).fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val full: (androidx.compose.foundation.lazy.grid.LazyGridItemSpanScope) -> androidx.compose.foundation.lazy.grid.GridItemSpan =
                { androidx.compose.foundation.lazy.grid.GridItemSpan(it.maxLineSpan) }
            item(span = full) {
                GuideCard(
                    title = stringResource(R.string.repack_which_one_do_i_need),
                    intro = stringResource(R.string.repack_repack_turns_your_games_into_other) +
                        stringResource(R.string.repack_which_peanuts_native_and_banana_native),
                    tips = listOf(
                        stringResource(R.string.repack_updates_dlc_installed_in_eden_eden),
                        stringResource(R.string.repack_switch_1_game_files_nsp_nsz),
                        stringResource(R.string.repack_a_switch_2_dump_folder_dump),
                        stringResource(R.string.repack_an_uncompressed_nup_compress),
                        stringResource(R.string.repack_a_nup_that_needs_another_update),
                        stringResource(R.string.repack_a_switch_2_nup_that_needs),
                        stringResource(R.string.repack_a_nup_for_eden_a_nup),
                        stringResource(R.string.repack_every_tool_adds_its_work_to),
                    ),
                )
            }
            if (!com.nszconverter.ui.components.setupDone(ctx)) item(span = full) { com.nszconverter.ui.components.SetupCard(title = stringResource(R.string.ui_finish_setup)) }
            item { GridTile(stringResource(R.string.repack_eden_installs), stringResource(R.string.repack_from_eden), Icons.Outlined.Inventory2, red) { open(RepackRoutes.EDEN) } }
            item { GridTile(stringResource(R.string.repack_game_files), stringResource(R.string.repack_switch_1_files), Icons.Outlined.SportsEsports, red) { open(RepackRoutes.GAME) } }
            item { GridTile(stringResource(R.string.repack_dump_folder), stringResource(R.string.repack_switch_2_dumps), Icons.Outlined.FolderZip, blue) { open(RepackRoutes.FOLDER) } }
            item { GridTile(stringResource(R.string.repack_convert_files), stringResource(R.string.repack_nup_nsz_and_more), Icons.Outlined.SwapHoriz, red) { open(RepackRoutes.TO_EDEN) } }
            item { GridTile(stringResource(R.string.repack_edit), stringResource(R.string.repack_updates_and_dlc), Icons.Outlined.Layers, blue) { open(RepackRoutes.EDIT) } }
            item { GridTile(stringResource(R.string.repack_compress), stringResource(R.string.repack_shrink_a_nup), Icons.Outlined.Compress, amber) { open(RepackRoutes.COMPRESS) } }
        }
    }
}

object RepackRoutes {
    const val HUB = "repack"
    const val EDEN = "repack/eden"
    const val GAME = "repack/game"
    const val FOLDER = "repack/folder"
    const val COMPRESS = "repack/compress"
    const val EDIT = "repack/edit"
    const val TO_EDEN = "repack/to-eden"
}

@Composable
private fun GridTile(title: String, subtitle: String, icon: ImageVector, accent: Color, onClick: () -> Unit) {
    Card(
        Modifier.fillMaxWidth().heightIn(min = 112.dp).handheldClickable(MaterialTheme.shapes.large, onClick = onClick),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.padding(16.dp)) {
            Box(Modifier.size(44.dp).clip(CircleShape).background(accent.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = accent)
            }
            Spacer(Modifier.height(12.dp))
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun MenuTile(title: String, subtitle: String, icon: ImageVector, accent: Color, onClick: () -> Unit) {
    Card(
        Modifier.fillMaxWidth().heightIn(min = 84.dp).handheldClickable(MaterialTheme.shapes.large, onClick = onClick),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(48.dp).clip(CircleShape).background(accent.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = accent)
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(Icons.Outlined.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** One line per game list ("Peanuts Native · 153 games · checked 2 h ago"), with Update now. */
@Composable
fun GameListStatus(lists: List<Pair<String, com.nszconverter.nup.GameList.Status>>, onUpdate: () -> Unit) {
    Card(
        Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Row(Modifier.padding(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.repack_game_lists_for_version_checks), style = MaterialTheme.typography.labelLarge)
                lists.forEach { (name, s) ->
                    val line = when {
                        s.updating -> com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_gl_updating)
                        s.failed != null -> com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_gl_failed, s.failed, ago(s.listDate))
                        s.checked > 0 -> com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_gl_uptodate, ago(s.checked))
                        else -> com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_gl_builtin)
                    }
                    Text(stringResource(R.string.repack_1_s_2_s_games_3, name, s.games, line), style = MaterialTheme.typography.bodySmall,
                        color = if (s.failed != null) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (lists.any { it.second.updating }) androidx.compose.material3.CircularProgressIndicator(Modifier.padding(12.dp).size(20.dp), strokeWidth = 2.dp)
            else androidx.compose.material3.TextButton(onClick = onUpdate) { Text(stringResource(R.string.repack_update_now)) }
        }
    }
}

private fun ago(t: Long): String {
    if (t <= 0) return com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_ago_unknown)
    val m = (System.currentTimeMillis() - t) / 60000
    return when {
        m < 1 -> com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_ago_now)
        m < 60 -> com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_ago_min, m)
        m < 48 * 60 -> com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_ago_h, m / 60)
        else -> com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_ago_days, m / 1440)
    }
}

/** The back arrow of a Repack page. */
@Composable
fun BackArrow(onBack: () -> Unit) {
    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.ui_back)) }
}
