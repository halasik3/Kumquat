package com.nszconverter.nup

/**
 * Reads a native fork's game list however it's written, into rows of (title id, name, versions, status):
 *  - Markdown tables: columns found by their headers ("Game", "Title ID", "Version"/"Update", "Status"); without headers, the cell with
 *    a title id, the name before it and the versions after it. A section heading over a table gives its rows a status
 *    ("### Switch 2, experimental" → Experimental) when the row has none.
 *  - HTML tables (<tr><td>…), CSV / TSV with a header line, JSON (any objects with a title id in them), and plain lines like
 *    "- Name (0100ABCD…) 1.2.0".
 * Title ids are 16 hex digits starting 01 (Switch 1) or 04 (Switch 2). Statuses come out as Supported, Experimental or Broken
 * (or "" when the list doesn't say).
 */
object ListParser {
    data class Row(val id: String, val name: String, val versions: String, val status: String)

    private val idAny = Regex("""(?<![0-9A-Fa-f])(0[14][0-9A-Fa-f]{14})(?![0-9A-Fa-f])""")

    fun parse(text: String): List<Row> {
        val t = text.trim().removePrefix("\uFEFF")
        val rows = if (t.startsWith("{") || t.startsWith("[")) runCatching { json(t) }.getOrElse { lines(t) } else lines(htmlToRows(t))
        return rows.filter { it.name.isNotBlank() && it.name.length <= 150 }.distinctBy { it.id }
    }

    /** A status word as one of Supported / Experimental / Broken, or "". */
    fun normStatus(s: String): String {
        val l = s.lowercase()
        return when {
            l.isBlank() -> ""
            listOf("broken", "not working", "unplayable", "doesn't", "does not", "crash", "❌", "no").any { l.contains(it) && (it != "no" || l.trim() == "no") } -> "Broken"
            listOf("experimental", "untested", "wip", "partial", "in progress", "~", "⚠", "testing", "beta").any { l.contains(it) } -> "Experimental"
            listOf("supported", "yes", "works", "playable", "perfect", "great", "good", "ok", "✅", "✓", "verified").any { l.contains(it) } -> "Supported"
            else -> ""
        }
    }

    private fun clean(s: String) = s.replace(Regex("""\[([^\]]+)]\([^)]*\)"""), "$1").replace(Regex("""<!--.*?-->"""), "")
        .replace(Regex("""<[^>]+>"""), "").replace("`", "").replace("**", "").replace("\t", " ").trim()

    /** HTML table rows become Markdown-style "| a | b |" lines (header cells too); the rest of the text stays as it is. */
    private fun htmlToRows(t: String): String {
        if (!t.contains("<td", true) && !t.contains("<th", true)) return t
        val out = StringBuilder()
        // headings stay as Markdown headings, so their status words still count
        var s = t.replace(Regex("""<h[1-6][^>]*>(.*?)</h[1-6]>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))) { "\n# " + it.groupValues[1] + "\n" }
        s = s.replace(Regex("""<tr[^>]*>(.*?)</tr>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))) { m ->
            val cells = Regex("""<t([hd])[^>]*>(.*?)</t[hd]>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).findAll(m.groupValues[1]).toList()
            val line = "| " + cells.joinToString(" | ") { clean(it.groupValues[2]).replace("\n", " ") } + " |"
            if (cells.isNotEmpty() && cells.all { it.groupValues[1].equals("h", true) }) "\n$line\n|" + "---|".repeat(cells.size) + "\n" else "\n$line\n"
        }
        out.append(s)
        return out.toString()
    }

    private fun lines(t: String): List<Row> {
        val out = mutableListOf<Row>()
        val ls = t.lines()
        var heading = ""
        var header: List<String>? = null          // the current Markdown table's header cells, lowercased
        var sepHeader: List<String>? = null       // CSV / TSV header
        var sep: Char? = null
        for ((i, raw) in ls.withIndex()) {
            val line = raw.trim()
            if (line.isEmpty()) { header = null; continue }
            if (line.startsWith("#")) { heading = line.trimStart('#').trim(); header = null; continue }
            if (line.startsWith("|")) {
                val cells = line.trim('|').split('|').map { it.trim() }
                val next = ls.getOrNull(i + 1)?.trim().orEmpty()
                if (Regex("""^\|?\s*:?-{2,}""").containsMatchIn(next) && idAny.find(line) == null) { header = cells.map { clean(it).lowercase() }; continue }
                if (cells.all { Regex("""^:?-{2,}:?$""").matches(it) }) continue
                tableRow(cells, header, heading)?.let { out += it }
                continue
            }
            // CSV / TSV: a header line without an id, then lines with one
            val s = when { line.count { it == '\t' } >= 1 -> '\t'; line.count { it == ',' } >= 2 -> ','; else -> null }
            if (s != null) {
                val cells = splitCsv(line, s)
                if (idAny.find(line) == null) { if (cells.size >= 2) { sepHeader = cells.map { clean(it).lowercase() }; sep = s }; continue }
                if (sep == s) { tableRow(cells, sepHeader, heading)?.let { out += it }; continue }
                tableRow(cells, null, heading)?.let { out += it }
                continue
            }
            // plain line: "- Name (0100…) 1.2.0, 1.3.0 — works"
            val m = idAny.find(line) ?: continue
            val name = clean(line.substring(0, m.range.first)).trimEnd('(', '[', '-', '–', '—', ':', ' ').trimStart('-', '*', '•', ' ')
            val after = clean(line.substring(m.range.last + 1)).trimStart(')', ']', ' ', '-', '–', '—', ':')
            val versions = Regex("""(?:update\s+\d{5,}(?:\s*\([^)]*\))?|v?\d+(?:\.\d+)+[a-z]?)""", RegexOption.IGNORE_CASE).findAll(after).joinToString(", ") { it.value }
            if (name.isNotEmpty()) out += Row(m.groupValues[1].lowercase(), name, versions, normStatus(after).ifEmpty { normStatus(heading) })
        }
        return out
    }

    private fun splitCsv(line: String, sep: Char): List<String> {
        if (sep == '\t') return line.split('\t').map { it.trim().trim('"') }
        val out = mutableListOf<String>(); val cur = StringBuilder(); var q = false
        for (c in line) when {
            c == '"' -> q = !q
            c == sep && !q -> { out += cur.toString().trim(); cur.clear() }
            else -> cur.append(c)
        }
        out += cur.toString().trim()
        return out
    }

    private fun col(header: List<String>?, vararg words: String, not: String? = null): Int =
        header?.indexOfFirst { h -> words.any { h.contains(it) } && (not == null || !h.contains(not)) } ?: -1

    private fun tableRow(cells: List<String>, header: List<String>?, heading: String): Row? {
        val idCol = col(header, "title id", "titleid", "program id", "tid", "id").takeIf { it >= 0 && idAny.containsMatchIn(cells.getOrElse(it) { "" }) }
            ?: cells.indexOfFirst { idAny.containsMatchIn(it) }
        if (idCol < 0) return null
        val id = idAny.find(cells[idCol])!!.groupValues[1].lowercase()
        val idAlone = clean(cells[idCol].replace(idAny, "")).trim('(', ')', ' ').isEmpty()
        val nameCol = col(header, "game", "name", "title", not = "id")
        val name = clean(when {
            nameCol >= 0 && nameCol != idCol -> cells.getOrElse(nameCol) { "" }
            !idAlone -> cells[idCol].replace(Regex("""\(?\s*`?${id}`?\s*\)?""", RegexOption.IGNORE_CASE), "")
            else -> cells.getOrElse(idCol - 1) { "" }
        })
        val verCol = col(header, "version", "update", "build", "ver")
        val versions = clean(if (verCol >= 0 && verCol != idCol) cells.getOrElse(verCol) { "" } else cells.getOrElse(idCol + 1) { "" })
        val stCol = col(header, "status", "state", "works", "playable", "compat")
        val status = (if (stCol >= 0) normStatus(clean(cells.getOrElse(stCol) { "" })) else "").ifEmpty { normStatus(heading) }
        if (name.isEmpty() || '`' in name) return null
        return Row(id, name, versions.takeUnless { idAny.containsMatchIn(it) }.orEmpty(), status)
    }

    private fun json(t: String): List<Row> {
        val out = mutableListOf<Row>()
        fun str(v: Any?): String = when (v) {
            is org.json.JSONArray -> (0 until v.length()).joinToString(", ") { v.opt(it).toString() }
            null, org.json.JSONObject.NULL -> ""
            else -> v.toString()
        }
        fun walk(v: Any?) {
            when (v) {
                is org.json.JSONArray -> for (i in 0 until v.length()) walk(v.opt(i))
                is org.json.JSONObject -> {
                    val keys = v.keys().asSequence().toList()
                    val idKey = keys.firstOrNull { k -> k.lowercase().contains("id") && idAny.matches(str(v.opt(k)).trim()) }
                        ?: keys.firstOrNull { k -> idAny.matches(str(v.opt(k)).trim()) }
                    if (idKey != null) {
                        val nameKey = keys.firstOrNull { k -> listOf("name", "title", "game").any { k.lowercase().contains(it) } && !k.lowercase().contains("id") }
                        val verKey = keys.firstOrNull { k -> listOf("version", "update", "build").any { k.lowercase().contains(it) } }
                        val stKey = keys.firstOrNull { k -> listOf("status", "state", "works", "playable", "compat").any { k.lowercase().contains(it) } }
                        out += Row(str(v.opt(idKey)).trim().lowercase(), clean(str(nameKey?.let { v.opt(it) })), clean(str(verKey?.let { v.opt(it) })),
                            normStatus(str(stKey?.let { v.opt(it) })))
                    } else {
                        // a map keyed by title id: { "0100…": { "name": …, "versions": … } }
                        for (k in keys) {
                            val o = v.opt(k)
                            if (idAny.matches(k) && o is org.json.JSONObject && !o.keys().asSequence().any { idAny.matches(str(o.opt(it))) }) o.put("id", k)
                            walk(o)
                        }
                    }
                }
            }
        }
        walk(if (t.startsWith("[")) org.json.JSONArray(t) else org.json.JSONObject(t))
        return out
    }
}
