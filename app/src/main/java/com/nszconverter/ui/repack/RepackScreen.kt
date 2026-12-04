package com.nszconverter.ui.repack

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
            snack.showSnackbar("Peanuts Native's game list updated: ${peanuts.changes}")
        }
        if (banana.changeSerial > shownB && banana.changes != null) {
            shownB = banana.changeSerial
            snack.showSnackbar("Banana Native's game list updated: ${banana.changes}")
        }
    }
    val red = MaterialTheme.colorScheme.primary
    val blue = MaterialTheme.colorScheme.secondary
    val amber = MaterialTheme.colorScheme.tertiary
    Scaffold(
        modifier = Modifier.padding(padding),
        topBar = { CenterAlignedTopAppBar(title = { Text("Repack", style = MaterialTheme.typography.titleLarge) }) },
        snackbarHost = { androidx.compose.material3.SnackbarHost(snack) },
    ) { inner ->
        LazyColumn(
            Modifier.padding(inner).fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                GuideCard(
                    title = "Which one do I need?",
                    intro = "Repack turns your games into other forms. One .nup = a whole game (base + update + DLC) in one compressed file, " +
                        "which Peanuts Native and BananaNative play directly.",
                    tips = listOf(
                        "Updates/DLC installed in Eden → Eden installs.",
                        "NSP / NSZ / XCI files of a Switch 1 game → Game files → .nup.",
                        "A Switch 2 dump folder → Dump folder → .nup.",
                        "An uncompressed .nup → Compress a .nup.",
                        "A .nup that needs a newer update or another DLC → Edit a .nup.",
                        "A Switch 2 .nup that needs a new update or DLC: dump just that, then Edit a .nup → Add a dump folder.",
                        "A .nup you also want in Eden, a single game file as a .nup, or .nsp ⇄ .nsz → Convert files.",
                        "Every tool adds its work to the Queue tab: line up several games and leave it running.",
                    ),
                )
            }
            if (!com.nszconverter.ui.components.setupDone(ctx)) item { com.nszconverter.ui.components.SetupCard(title = "Finish setup") }
            item {
                GameListStatus(listOf("Peanuts Native" to peanuts, "Banana Native" to banana)) {
                    scope.launch(kotlinx.coroutines.Dispatchers.IO) { com.nszconverter.nup.GameLists.refreshAll(ctx, force = true) }
                }
            }
            item { MenuTile("Eden installs → .nup / .nsz", "Get installed updates & DLC out of Eden — as one .nup or as files", Icons.Outlined.Inventory2, red) { open(RepackRoutes.EDEN) } }
            item { MenuTile("Game files → .nup / .nsz", "Switch 1 · NSP / NSZ / XCI / XCZ → .nup for Peanuts, .nsz for Eden, or both", Icons.Outlined.SportsEsports, red) { open(RepackRoutes.GAME) } }
            item { MenuTile("Dump folder → .nup", "Switch 2 · BananaNative · frees space as it packs · new updates go in with Edit", Icons.Outlined.FolderZip, blue) { open(RepackRoutes.FOLDER) } }
            item { MenuTile("Convert files", ".nup → .nsz for Eden · game file → .nup · .nsp ⇄ .nsz — several at once", Icons.Outlined.SwapHoriz, red) { open(RepackRoutes.TO_EDEN) } }
            item { MenuTile("Edit a .nup / .nsz", "Add an update or DLC (Switch 1 files, a .nup, or a Switch 2 dump folder) · remove old ones", Icons.Outlined.Layers, blue) { open(RepackRoutes.EDIT) } }
            item { MenuTile("Compress a .nup", "Shrink a raw .nup — works even with no free space", Icons.Outlined.Compress, amber) { open(RepackRoutes.COMPRESS) } }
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
private fun GameListStatus(lists: List<Pair<String, com.nszconverter.nup.GameList.Status>>, onUpdate: () -> Unit) {
    Card(
        Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Row(Modifier.padding(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Game lists (for version checks)", style = MaterialTheme.typography.labelLarge)
                lists.forEach { (name, s) ->
                    val line = when {
                        s.updating -> "updating…"
                        s.failed != null -> "couldn't update (${s.failed}) — copy from ${ago(s.listDate)}"
                        s.checked > 0 -> "up to date · checked ${ago(s.checked)}"
                        else -> "built-in copy · not checked yet"
                    }
                    Text("$name · ${s.games} games · $line", style = MaterialTheme.typography.bodySmall,
                        color = if (s.failed != null) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (lists.any { it.second.updating }) androidx.compose.material3.CircularProgressIndicator(Modifier.padding(12.dp).size(20.dp), strokeWidth = 2.dp)
            else androidx.compose.material3.TextButton(onClick = onUpdate) { Text("Update now") }
        }
    }
}

private fun ago(t: Long): String {
    if (t <= 0) return "unknown"
    val m = (System.currentTimeMillis() - t) / 60000
    return when {
        m < 1 -> "just now"
        m < 60 -> "$m min ago"
        m < 48 * 60 -> "${m / 60} h ago"
        else -> "${m / 1440} days ago"
    }
}

/** The back arrow of a Repack page. */
@Composable
fun BackArrow(onBack: () -> Unit) {
    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") }
}
