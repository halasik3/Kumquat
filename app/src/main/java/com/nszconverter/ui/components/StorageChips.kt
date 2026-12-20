package com.nszconverter.ui.components

import com.nszconverter.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import java.io.File

/**
 * The top bar's right side: free space on the phone storage and on each SD card with a games folder (what decides whether a build fits),
 * refreshed every few seconds, and a red chip only when the keys are missing or invalid.
 */
@Composable
fun StorageChips(keysOk: Boolean, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    var free by remember { mutableStateOf(emptyList<Pair<String, Long>>()) }
    LaunchedEffect(Unit) {
        while (true) {
            val vols = (listOf("/storage/emulated/0") + com.nszconverter.util.GlobalFolders.all(ctx))
                .map { com.nszconverter.tasks.SpaceGuard.volume(it) }.distinct()
            free = vols.mapNotNull { v ->
                val b = runCatching { android.os.StatFs(File(v).absolutePath).availableBytes }.getOrNull() ?: return@mapNotNull null
                (if (v.startsWith("/storage/emulated")) "Phone" else "SD") to b
            }
            delay(5000)
        }
    }
    val c = MaterialTheme.colorScheme
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        // no "keys missing" chip here: the queue needs no keys, and the tools that do say so themselves (Repack, From Eden)
        free.forEach { (name, b) ->
            val low = b < (8L shl 30)
            Chip("$name ${gb(b)} free", if (low) c.errorContainer else c.surfaceContainerHighest, if (low) c.onErrorContainer else c.onSurfaceVariant)
        }
    }
}

private fun gb(b: Long) = if (b >= 100L shl 30) "${b shr 30} GB" else "%.1f GB".format(b / (1L shl 30).toDouble())

@Composable
private fun Chip(text: String, bg: androidx.compose.ui.graphics.Color, fg: androidx.compose.ui.graphics.Color) {
    Surface(color = bg, shape = RoundedCornerShape(50)) {
        Text(text, color = fg, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp))
    }
}
