package com.nszconverter.nup

/**
 * "Title (game + update 1.5.0 + 3 DLCs).nup" — the name of a combined .nup: it holds the whole game with that update,
 * not the update alone. No update: "Title (3 DLCs).nup"; one DLC: "1 DLC"; neither: "Title.nup".
 * Everything but the title stays inside the brackets, so frontends that scrape by title (Cocoon) find the game.
 * Without a display version the update's version number is used ("update v327680").
 * Names made before 1.4.2 said "(Update 1.5.0)": [matches] accepts those too, so they aren't flagged.
 */
object NupNaming {
    /**
     * The name in Settings' style ([Opts.nameStyle]): "detailed" (above), "id" (the game's title ID after the title:
     * "Title [0100…] (game + update …)"), "plain" (the title alone).
     */
    fun fileName(title: String, updateDisplay: String?, updateVersion: Long?, dlcCount: Int, appId: String = "",
                 style: String = com.nszconverter.util.Opts.nameStyle): String = when (style) {
        "plain" -> sanitize(title.trim().ifEmpty { "Game" }) + ".nup"
        "id" -> if (appId.isBlank()) make(title, updateDisplay, updateVersion, dlcCount, " (game + update ")
            else make(title.trim() + " [" + appId.uppercase().padStart(16, '0') + "]", updateDisplay, updateVersion, dlcCount, " (game + update ")
        else -> make(title, updateDisplay, updateVersion, dlcCount, " (game + update ")
    }

    /** A name right for these contents in any style (so changing the style doesn't flag files named before). */
    fun matchesAny(name: String, title: String, updateDisplay: String?, updateVersion: Long?, dlcCount: Int, appId: String): Boolean =
        listOf("detailed", "id", "plain").any { name == fileName(title, updateDisplay, updateVersion, dlcCount, appId, it) } ||
            name == oldFileName(title, updateDisplay, updateVersion, dlcCount)

    /** The name before 1.4.2. */
    fun oldFileName(title: String, updateDisplay: String?, updateVersion: Long?, dlcCount: Int): String =
        make(title, updateDisplay, updateVersion, dlcCount, " (Update ")

    /** A file's own name is right in either style. */
    fun matches(name: String, title: String, updateDisplay: String?, updateVersion: Long?, dlcCount: Int): Boolean =
        name == fileName(title, updateDisplay, updateVersion, dlcCount) || name == oldFileName(title, updateDisplay, updateVersion, dlcCount)

    /** The title part of a name in either style. */
    fun titleOf(name: String): String = name.substringBefore(" (game + update").substringBefore(" (Update").substringBefore(" + ")
        .replace(Regex(""" \[[0-9A-Fa-f]{16}\]"""), "")
        .replace(Regex(""" \(\d+ DLCs?\)(\.nup)?$"""), "")

    private fun make(title: String, updateDisplay: String?, updateVersion: Long?, dlcCount: Int, upd: String): String {
        val sb = StringBuilder(title.trim().ifEmpty { "Game" })
        val dlc = if (dlcCount > 0) "$dlcCount " + (if (dlcCount == 1) "DLC" else "DLCs") else null
        if (updateVersion != null && updateVersion > 0) {
            val v = updateDisplay?.trim().orEmpty()
            sb.append(upd).append(if (v.isNotEmpty()) v else "v$updateVersion")
            if (dlc != null) sb.append(" + ").append(dlc)
            sb.append(')')
        } else if (dlc != null) sb.append(" (").append(dlc).append(')')
        return sanitize(sb.toString()) + ".nup"
    }

    private val oldDlc = Regex("""^(.*?)(?: \((?:game \+ update|Update) ([^)]*)\))? \+ (\d+) DLCs?\.(nup|nsz)$""")

    /**
     * The new name for a .nup or .nsz named before the DLC count moved inside the brackets
     * ("Title (game + update 1.5.0) + 3 DLCs.nup" → "Title (game + update 1.5.0 + 3 DLCs).nup",
     * "Title + 1 DLC.nup" → "Title (1 DLC).nup"); null when the name is fine. Only the name changes.
     */
    fun fixName(name: String): String? {
        val m = oldDlc.matchEntire(name) ?: return null
        val (title, upd, n, ext) = m.destructured
        val dlc = "$n " + (if (n == "1") "DLC" else "DLCs")
        return if (upd.isNotEmpty()) "$title (game + update $upd + $dlc).$ext" else "$title ($dlc).$ext"
    }

    /** Characters Android's FAT/exFAT storage and Windows refuse. */
    fun sanitize(s: String): String =
        s.replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001f]"), " ").replace(Regex("\\s+"), " ").trim().take(180)
}
