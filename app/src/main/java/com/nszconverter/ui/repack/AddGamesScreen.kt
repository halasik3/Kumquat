package com.nszconverter.ui.repack

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.nszconverter.R
import com.nszconverter.ui.eden.EdenExportScreen
import com.nszconverter.ui.nup.NupScreen
import com.nszconverter.ui.nup.NupTool

/**
 * Add games: one page for the three ways a game comes in — game files (.nsp / .nsz / .xci / .xcz, Switch 1 or 2),
 * a dump folder, or what's installed in Eden. Each tab is the tool page it always was; only the source differs.
 */
@Composable
fun AddGamesScreen(padding: PaddingValues, start: Int, onBack: () -> Unit) {
    var tab by rememberSaveable { mutableIntStateOf(start.coerceIn(0, 2)) }
    val header: @Composable () -> Unit = {
        TabRow(selectedTabIndex = tab) {
            listOf(R.string.add_tab_files, R.string.add_tab_folder, R.string.add_tab_eden).forEachIndexed { i, r ->
                Tab(selected = tab == i, onClick = { tab = i }, text = { Text(stringResource(r)) })
            }
        }
    }
    when (tab) {
        0 -> NupScreen(padding = padding, tool = NupTool.GAME, onBack = onBack, header = header)
        1 -> NupScreen(padding = padding, tool = NupTool.FOLDER, onBack = onBack, header = header)
        else -> EdenExportScreen(padding = padding, onBack = onBack, header = header)
    }
}
