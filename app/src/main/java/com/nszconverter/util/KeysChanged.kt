package com.nszconverter.util

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Bumped whenever prod.keys is picked (Settings or setup), so screens that show "prod.keys isn't set up" re-check at once. */
object KeysChanged {
    private val _n = MutableStateFlow(0)
    val n: StateFlow<Int> = _n
    fun bump() { _n.value++ }
}
