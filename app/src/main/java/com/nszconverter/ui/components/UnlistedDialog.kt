package com.nszconverter.ui.components

import com.nszconverter.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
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
data class Unlisted(
    val key: String, val name: String, val experimental: Boolean = false, val supported: Boolean = false,
    val profiles: String? = null, val mismatch: String? = null,
    /** Updates to choose from (labels, newest first), what's wrong with each for native play (null: fine), and the one offered. */
    val updates: List<String> = emptyList(), val updateNotes: List<String?> = emptyList(), val defaultUpdate: Int = 0,
    /** The game can be left out of this build. */
    val canSkip: Boolean = false,
    /** Another update can be picked from disk (index 1 of [updates] once picked). */
    val canPickUpdate: Boolean = false,
    /** What of this game can't go in, and why (e.g. an update with no readable title key). */
    val leftOut: List<String> = emptyList(),
)

/**
 * Before a .nup is built: games that may not play from one. Each game is named, says why it's asked about,
 * and has two choices — .nup or .nsz — with what each means. Experimental games (a Banana Native
 * profile, not verified) start on .nup; not supported games (no game profile for native play) start on .nsz. [onDone] gets the keys to build as .nup.
 */
@Composable
fun UnlistedDialog(
    games: List<Unlisted>,
    nszNote: String = com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_nsz_note),
    /** A title of its own (e.g. "Queue 5 games?") and a line under the list (e.g. what was skipped). */
    title: String? = null,
    footer: String? = null,
    onDone: (Set<String>) -> Unit,
    onCancel: () -> Unit,
    /** Gets the update chosen per game and the games skipped too; used instead of [onDone] when set. */
    onDoneFull: ((Set<String>, Map<String, Int>, Set<String>) -> Unit)? = null,
    /** "Pick from disk" for a game's update. */
    onPickUpdate: ((String) -> Unit)? = null,
) {
    val keys = games.map { it.key }
    var upd by remember(keys) { mutableStateOf(games.associate { it.key to it.defaultUpdate }) }
    var skip by remember(keys) { mutableStateOf(emptySet<String>()) }
    // a profile for another version still starts on .nup: the right update can be added later (Edit a .nup)
    var asNup by remember(games.map { it.key }) { mutableStateOf(games.filter { it.experimental || it.supported }.map { it.key }.toSet()) }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(title ?: com.nszconverter.ui.components.plural(R.plurals.dialog_build_games_as_nup, games.size)) },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                Text(
                    stringResource(R.string.dialog_a_nup_only_plays_in_the),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(6.dp))
                Text(stringResource(R.string.dialog_nup_for_banana_native_peanuts_native), style = MaterialTheme.typography.bodySmall)
                Text(stringResource(R.string.dialog_nsz_1_s_plays_in_eden, nszNote), style = MaterialTheme.typography.bodySmall)
                if (games.size > 1) Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(top = 4.dp)) {
                    TextButton(onClick = { asNup = games.map { it.key }.toSet() }) { Text(stringResource(R.string.dialog_all_nup)) }
                    TextButton(onClick = { asNup = emptySet() }) { Text(stringResource(R.string.dialog_all_nsz)) }
                }
                games.forEachIndexed { i, g ->
                    if (i > 0 || games.size == 1) HorizontalDivider(Modifier.padding(vertical = 10.dp))
                    val nup = g.key in asNup
                    Text(g.name, style = MaterialTheme.typography.titleSmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    g.leftOut.forEach {
                        Text(stringResource(R.string.dialog_left_out_1_s, it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary, modifier = Modifier.padding(top = 2.dp))
                    }
                    val note = if (g.updates.isNotEmpty()) g.updateNotes.getOrNull(upd[g.key] ?: 0) else g.mismatch
                    note?.let {
                        Text(stringResource(R.string.dialog_other_version_1_s, it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 2.dp))
                    }
                    if (g.supported) Text(
                        stringResource(R.string.dialog_supported_game_profile_in_1_s, g.profiles ?: stringResource(R.string.ui_peanuts_native_banana_native)),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary, modifier = Modifier.padding(top = 2.dp),
                    ) else Text(
                        if (g.experimental) stringResource(R.string.dialog_experimental_game_profile_in_1_s, g.profiles ?: stringResource(R.string.ui_banana_native))
                        else stringResource(R.string.dialog_not_supported_no_game_profile_for),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (g.experimental) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 4.dp)) {
                        FilterChip(
                            selected = nup && g.key !in skip, onClick = { asNup = asNup + g.key; skip = skip - g.key },
                            label = { Text(if (g.supported) ".nup" else if (g.experimental) stringResource(R.string.dialog_nup_try_it) else stringResource(R.string.dialog_nup_anyway)) },
                            leadingIcon = if (nup && g.key !in skip) { { Icon(Icons.Outlined.Check, null) } } else null,
                        )
                        FilterChip(
                            selected = !nup && g.key !in skip, onClick = { asNup = asNup - g.key; skip = skip - g.key },
                            label = { Text(stringResource(R.string.dialog_nsz_for_eden)) },
                            leadingIcon = if (!nup && g.key !in skip) { { Icon(Icons.Outlined.Check, null) } } else null,
                        )
                        if (g.canSkip) FilterChip(
                            selected = g.key in skip, onClick = { skip = if (g.key in skip) skip - g.key else skip + g.key },
                            label = { Text(stringResource(R.string.dialog_skip)) },
                        )
                    }
                    if (g.key !in skip && (g.updates.isNotEmpty() || g.canPickUpdate)) {
                        // a newly picked file is the one used
                        androidx.compose.runtime.LaunchedEffect(g.updates.getOrNull(1)) { if (g.updates.size > 1) upd = upd + (g.key to 1) }
                        Text(stringResource(R.string.dialog_update), style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 4.dp))
                        g.updates.forEachIndexed { k, label ->
                            val on = (upd[g.key] ?: 0) == k
                            FilterChip(
                                selected = on, onClick = { upd = upd + (g.key to k) },
                                label = { Text(label + if (k == 0) stringResource(R.string.dialog_offered) else "", maxLines = 2) },
                                leadingIcon = if (on) { { Icon(Icons.Outlined.Check, null) } } else null,
                            )
                        }
                        if (g.updates.isEmpty()) Text(stringResource(R.string.dialog_no_update_found_the_game_is), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (g.canPickUpdate && onPickUpdate != null) TextButton(onClick = { onPickUpdate(g.key) }) { Text(stringResource(R.string.dialog_pick_another_update_from_disk)) }
                    }
                }
                footer?.let {
                    HorizontalDivider(Modifier.padding(vertical = 10.dp))
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        confirmButton = {
            val n = (asNup - skip).size
            TextButton(onClick = { val a = asNup - skip; if (onDoneFull != null) onDoneFull(a, upd, skip) else onDone(a) }) {
                Text(
                    when {
                        skip.size == games.size -> stringResource(R.string.dialog_done)
                        games.size == 1 -> if (n == 1) stringResource(R.string.dialog_build_nup) else stringResource(R.string.dialog_build_nsz)
                        else -> stringResource(R.string.dialog_add_1_s_to_the_queue, games.size - skip.size)
                    },
                    fontWeight = FontWeight.Bold,
                )
            }
        },
        dismissButton = { TextButton(onClick = onCancel) { Text(stringResource(R.string.dialog_cancel)) } },
    )
}
