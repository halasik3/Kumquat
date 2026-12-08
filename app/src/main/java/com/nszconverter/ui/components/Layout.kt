package com.nszconverter.ui.components

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * Full height, and as wide as the screen up to a readable width, centered: forms and lists in landscape (Thor, Odin) keep
 * lines short enough to read instead of stretching across the whole screen.
 */
fun Modifier.readableWidth(max: Int = 760) = this.fillMaxSize().wrapContentWidth(Alignment.CenterHorizontally).widthIn(max = max.dp).fillMaxWidth()

/** A plural text from res/values*/strings.xml (<plurals>): the right form for [n] in the app's language ("1 item", "2 items"; Polish has three). */
@androidx.compose.runtime.Composable
fun plural(@androidx.annotation.PluralsRes id: Int, n: Int, vararg args: Any): String =
    androidx.compose.ui.platform.LocalContext.current.resources.getQuantityString(id, n, *(if (args.isEmpty()) arrayOf<Any>(n) else args))
