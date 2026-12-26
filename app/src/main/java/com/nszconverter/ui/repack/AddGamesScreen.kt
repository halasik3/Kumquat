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
import com.nszconverter.ui.nup.NupScreen
import com.nszconverter.ui.nup.NupTool

/**
 * Build: a .nup / .nsz from game files (.nsp / .nsz / .xci / .xcz, with updates and DLC installed in Eden ticked in) or from a
 * dump folder. Each tab is the tool page it always was. What's installed in Eden on its own is Repack › Eden installs.
 */
@Composable
fun AddGamesScreen(padding: PaddingValues, start: Int, onBack: () -> Unit) {
    var tab by rememberSaveable { mutableIntStateOf(start.coerceIn(0, 1)) }
    val header: @Composable () -> Unit = {
        TabRow(selectedTabIndex = tab) {
            listOf(R.string.add_tab_files, R.string.add_tab_folder).forEachIndexed { i, r ->
                Tab(selected = tab == i, onClick = { tab = i }, text = { Text(stringResource(r)) })
            }
        }
    }
    when (tab) {
        0 -> NupScreen(padding = padding, tool = NupTool.GAME, onBack = onBack, header = header)
        else -> NupScreen(padding = padding, tool = NupTool.FOLDER, onBack = onBack, header = header)
    }
}
