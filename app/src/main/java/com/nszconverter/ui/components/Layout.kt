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
