package com.nszconverter.util

/** Settings › Keep screen on, as last read (MainActivity keeps it current): screens that keep the display on while busy follow it. */
object KeepScreen {
    @Volatile var enabled: Boolean = true
}
