package com.nszconverter.nup

/**
 * "Title (game + update 1.5.0) + 3 DLCs.nup" — the name of a combined .nup: it holds the whole game with that update,
 * not the update alone. No update: "Title + 3 DLCs.nup"; one DLC: "+ 1 DLC"; neither: "Title.nup".
 * Without a display version the update's version number is used ("update v327680").
 * Names made before 1.4.2 said "(Update 1.5.0)": [matches] accepts those too, so they aren't flagged.
 */
object NupNaming {
    fun fileName(title: String, updateDisplay: String?, updateVersion: Long?, dlcCount: Int): String =
        make(title, updateDisplay, updateVersion, dlcCount, " (game + update ")

    /** The name before 1.4.2. */
    fun oldFileName(title: String, updateDisplay: String?, updateVersion: Long?, dlcCount: Int): String =
        make(title, updateDisplay, updateVersion, dlcCount, " (Update ")

    /** A file's own name is right in either style. */
    fun matches(name: String, title: String, updateDisplay: String?, updateVersion: Long?, dlcCount: Int): Boolean =
        name == fileName(title, updateDisplay, updateVersion, dlcCount) || name == oldFileName(title, updateDisplay, updateVersion, dlcCount)

    /** The title part of a name in either style. */
    fun titleOf(name: String): String = name.substringBefore(" (game + update").substringBefore(" (Update").substringBefore(" + ")

    private fun make(title: String, updateDisplay: String?, updateVersion: Long?, dlcCount: Int, upd: String): String {
        val sb = StringBuilder(title.trim().ifEmpty { "Game" })
        if (updateVersion != null && updateVersion > 0) {
            val v = updateDisplay?.trim().orEmpty()
            sb.append(upd).append(if (v.isNotEmpty()) v else "v$updateVersion").append(')')
        }
        if (dlcCount > 0) sb.append(" + ").append(dlcCount).append(if (dlcCount == 1) " DLC" else " DLCs")
        return sanitize(sb.toString()) + ".nup"
    }

    /** Characters Android's FAT/exFAT storage and Windows refuse. */
    fun sanitize(s: String): String =
        s.replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001f]"), " ").replace(Regex("\\s+"), " ").trim().take(180)
}
