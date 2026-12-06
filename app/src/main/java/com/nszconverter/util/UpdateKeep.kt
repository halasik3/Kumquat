package com.nszconverter.util

import android.content.Context

/**
 * Which update files Clean up keeps for each game, so you can switch a .nup between versions later without hunting for files:
 * the newest one (e.g. for Eden), the one Peanuts Native / Banana Native supports, both (one file when they're the same), or neither.
 * Unset until the user answers (first start, or a one-time question after updating Kumquat).
 */
object UpdateKeep {
    const val BOTH = "both"; const val NEWEST = "newest"; const val NATIVE = "native"; const val NEITHER = "neither"
    private fun sp(ctx: Context) = ctx.getSharedPreferences("update_keep", Context.MODE_PRIVATE)
    fun get(ctx: Context): String? = sp(ctx).getString("keep", null)
    fun set(ctx: Context, v: String) = sp(ctx).edit().putString("keep", v).apply()
    fun keepsNewest(ctx: Context) = get(ctx).let { it == BOTH || it == NEWEST }
    fun keepsNative(ctx: Context) = get(ctx).let { it == BOTH || it == NATIVE }
    fun label(v: String?) = when (v) {
        BOTH -> "Newest + the native port's version"; NEWEST -> "Newest only"; NATIVE -> "The native port's version only"; NEITHER -> "Neither"; else -> "Not chosen yet"
    }
}
