package com.nszconverter.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** A game asked about in [UnlistedDialog]: its id (app id or file), the name shown, and its status (supported / experimental / not supported). */
data class Unlisted(val key: String, val name: String, val experimental: Boolean = false, val supported: Boolean = false, val profiles: String? = null, val mismatch: String? = null)

/**
 * Before a .nup is built: games that may not play from one. Each game is named, says why it's asked about,
 * and has two choices — .nup or .nsz — with what each means. Experimental games (a BananaNative
 * profile, not verified) start on .nup; not supported games (no game profile for native play) start on .nsz. [onDone] gets the keys to build as .nup.
 */
@Composable
fun UnlistedDialog(
    games: List<Unlisted>,
    nszNote: String = "a .nsz for Eden (game, update and DLC in one file)",
    /** A title of its own (e.g. "Queue 5 games?") and a line under the list (e.g. what was skipped). */
    title: String? = null,
    footer: String? = null,
    onDone: (Set<String>) -> Unit,
    onCancel: () -> Unit,
) {
    // a profile for another version still starts on .nup: the right update can be added later (Edit a .nup)
    var asNup by remember(games) { mutableStateOf(games.filter { it.experimental || it.supported }.map { it.key }.toSet()) }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(title ?: if (games.size == 1) "Build this game as .nup?" else "Build these ${games.size} games as .nup?") },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                Text(
                    "A .nup only plays in the native ports, and only for games they support. Choose for each game:",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(6.dp))
                Text("• .nup — for BananaNative / Peanuts Native", style = MaterialTheme.typography.bodySmall)
                Text("• .nsz — $nszNote; plays in Eden", style = MaterialTheme.typography.bodySmall)
                if (games.size > 1) Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(top = 4.dp)) {
                    TextButton(onClick = { asNup = games.map { it.key }.toSet() }) { Text("All .nup") }
                    TextButton(onClick = { asNup = emptySet() }) { Text("All .nsz") }
                }
                games.forEachIndexed { i, g ->
                    if (i > 0 || games.size == 1) HorizontalDivider(Modifier.padding(vertical = 10.dp))
                    val nup = g.key in asNup
                    Text(g.name, style = MaterialTheme.typography.titleSmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    g.mismatch?.let {
                        Text("OTHER VERSION — $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 2.dp))
                    }
                    if (g.supported) Text(
                        "Supported — game profile in ${g.profiles ?: "Peanuts Native / BananaNative"}.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary, modifier = Modifier.padding(top = 2.dp),
                    ) else Text(
                        if (g.experimental) "EXPERIMENTAL — game profile in ${g.profiles ?: "BananaNative"}, not verified as playable. As a .nup it may play in BananaNative, with glitches, or not start."
                        else "NOT SUPPORTED — no game profile for native play: neither Peanuts Native nor BananaNative has one for this game, so a .nup will most likely not play.",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (g.experimental) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
                        FilterChip(
                            selected = nup, onClick = { asNup = asNup + g.key },
                            label = { Text(if (g.supported) ".nup" else if (g.experimental) ".nup (try it)" else ".nup anyway") },
                            leadingIcon = if (nup) { { Icon(Icons.Outlined.Check, null) } } else null,
                        )
                        FilterChip(
                            selected = !nup, onClick = { asNup = asNup - g.key },
                            label = { Text(".nsz for Eden") },
                            leadingIcon = if (!nup) { { Icon(Icons.Outlined.Check, null) } } else null,
                        )
                    }
                }
                footer?.let {
                    HorizontalDivider(Modifier.padding(vertical = 10.dp))
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        confirmButton = {
            val n = asNup.size
            TextButton(onClick = { onDone(asNup) }) {
                Text(
                    when {
                        games.size == 1 -> if (n == 1) "Build .nup" else "Build .nsz"
                        else -> "Add to the queue"
                    },
                    fontWeight = FontWeight.Bold,
                )
            }
        },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
    )
}
