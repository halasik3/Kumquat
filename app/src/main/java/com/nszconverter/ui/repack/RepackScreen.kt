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
    val list by com.nszconverter.nup.PeanutsSupport.status.collectAsState()
    val snack = androidx.compose.runtime.remember { androidx.compose.material3.SnackbarHostState() }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.nszconverter.nup.PeanutsSupport.refresh(ctx) }
    }
    var shown by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableIntStateOf(0) }
    androidx.compose.runtime.LaunchedEffect(list.changeSerial) {
        if (list.changeSerial > shown && list.changes != null) {
            shown = list.changeSerial
            snack.showSnackbar("Peanuts game list updated: ${list.changes}")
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
                        "Updates/DLC installed in Eden → From Eden.",
                        "NSP / NSZ / XCI files of a Switch 1 game → Game files → .nup.",
                        "A Switch 2 dump folder → Dump folder → .nup.",
                        "A big .nup Peanuts made itself → Compress a .nup.",
                        "A .nup that needs a newer update or another DLC → Edit a .nup.",
                    ),
                )
            }
            item {
                GameListStatus(list) {
                    scope.launch(kotlinx.coroutines.Dispatchers.IO) { com.nszconverter.nup.PeanutsSupport.refresh(ctx, force = true) }
                }
            }
            item { MenuTile("From Eden", "Get installed updates & DLC out of Eden — as one .nup or as files", Icons.Outlined.Inventory2, red) { open(RepackRoutes.EDEN) } }
            item { MenuTile("Game files → .nup", "Switch 1 · Peanuts Native · NSP / NSZ / XCI / XCZ", Icons.Outlined.SportsEsports, red) { open(RepackRoutes.GAME) } }
            item { MenuTile("Dump folder → .nup", "Switch 2 · BananaNative · frees space as it packs", Icons.Outlined.FolderZip, blue) { open(RepackRoutes.FOLDER) } }
            item { MenuTile("Edit a .nup", "Add an update or DLC, remove old updates — in place", Icons.Outlined.Layers, blue) { open(RepackRoutes.EDIT) } }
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

/** "Peanuts Native game list · 153 games · checked 2 h ago" with Update now. */
@Composable
private fun GameListStatus(s: com.nszconverter.nup.PeanutsSupport.Status, onUpdate: () -> Unit) {
    Card(
        Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Row(Modifier.padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Peanuts Native game list · ${s.games} games", style = MaterialTheme.typography.labelLarge)
                val line = when {
                    s.updating -> "Updating…"
                    s.failed != null -> "Couldn't update (${s.failed}) — using the copy from ${ago(s.listDate)}"
                    s.checked > 0 -> "Up to date · checked ${ago(s.checked)}" + if (s.source == "downloaded") " · list from ${ago(s.listDate)}" else ""
                    else -> "Built-in copy from ${ago(s.listDate)} · not checked yet"
                }
                Text(line, style = MaterialTheme.typography.bodySmall,
                    color = if (s.failed != null) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (s.updating) androidx.compose.material3.CircularProgressIndicator(Modifier.padding(12.dp).size(20.dp), strokeWidth = 2.dp)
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
