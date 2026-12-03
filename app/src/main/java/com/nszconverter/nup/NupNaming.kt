package com.nszconverter.nup

/**
 * "Title (Update 1.5.0) + 3 DLCs.nup" — the name of a combined .nup.
 * No update: "Title + 3 DLCs.nup"; one DLC: "+ 1 DLC"; neither: "Title.nup".
 * Without a display version the update's version number is used ("Update v327680").
 */
object NupNaming {
    fun fileName(title: String, updateDisplay: String?, updateVersion: Long?, dlcCount: Int): String {
        val sb = StringBuilder(title.trim().ifEmpty { "Game" })
        if (updateVersion != null && updateVersion > 0) {
            val v = updateDisplay?.trim().orEmpty()
            sb.append(" (Update ").append(if (v.isNotEmpty()) v else "v$updateVersion").append(')')
        }
        if (dlcCount > 0) sb.append(" + ").append(dlcCount).append(if (dlcCount == 1) " DLC" else " DLCs")
        return sanitize(sb.toString()) + ".nup"
    }

    /** Characters Android's FAT/exFAT storage and Windows refuse. */
    fun sanitize(s: String): String =
        s.replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001f]"), " ").replace(Regex("\\s+"), " ").trim().take(180)
}
