package com.nszconverter.ui.components

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.nszconverter.nup.GameLists

/**
 * Whether the native port has a profile for this game, as a round badge: 🥜 Peanuts Native for Switch 1 games, 🍌 BananaNative for Switch 2
 * (title ids 04…), with ✓ (supported at this version), ✗ (no profile, or one for another version — then which), or ~ (experimental).
 */
@Composable
fun PortBadge(appId: String, ncmVersion: Long?, display: String?, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val sw2 = appId.trim().startsWith("04")
    val info = remember(appId, ncmVersion, display) {
        val listed = GameLists.listed(ctx, appId)
        val mism = if (listed) GameLists.mismatch(ctx, appId, ncmVersion?.takeIf { it > 0 }, display?.ifEmpty { null }) else null
        val vers = GameLists.forTitle(appId).load(ctx)[appId.lowercase()]?.versions?.takeIf { it.isNotBlank() }
        when {
            listed && mism == null -> "✓" to null
            listed -> "✗" to (vers?.let { "made for $it" } ?: "other version")
            GameLists.experimental(ctx, appId) -> "~" to "experimental"
            else -> "✗" to null
        }
    }
    val (mark, note) = info
    val c = MaterialTheme.colorScheme
    val (bg, fg) = when {
        mark == "✓" -> c.secondaryContainer to c.onSecondaryContainer
        mark == "~" -> c.tertiaryContainer to c.onTertiaryContainer
        note != null -> c.errorContainer to c.onErrorContainer
        else -> c.surfaceContainerHighest to c.onSurfaceVariant
    }
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Surface(color = bg, shape = RoundedCornerShape(50)) {
            Text((if (sw2) "🍌" else "🥜") + " " + mark, color = fg, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp))
        }
        note?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = c.onSurfaceVariant, modifier = Modifier.padding(start = 6.dp)) }
    }
}
