package org.jamovi.mobile.codegen

import java.io.File

/**
 * Lightweight GNU gettext `.po` parser for `jmv/jamovi/i18n` and `plots/jamovi/i18n` catalogs.
 */
internal object JamoviPoParser {

    fun parsePoFile(file: File): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        var currentKey = StringBuilder()
        var currentVal = StringBuilder()
        var state = 0 // 0=none, 1=msgid, 2=msgstr

        fun flush() {
            if (state == 2) {
                val k = currentKey.toString()
                val v = currentVal.toString()
                if (k.isNotEmpty() && v.isNotEmpty()) {
                    result[k] = v
                }
            }
            currentKey = StringBuilder()
            currentVal = StringBuilder()
            state = 0
        }

        for (rawLine in file.readLines(Charsets.UTF_8)) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) {
                flush()
                continue
            }
            when {
                line.startsWith("msgid ") -> {
                    flush()
                    state = 1
                    currentKey.append(unquotePoString(line.removePrefix("msgid ").trim()))
                }
                line.startsWith("msgstr ") -> {
                    state = 2
                    currentVal.append(unquotePoString(line.removePrefix("msgstr ").trim()))
                }
                line.startsWith("\"") && line.endsWith("\"") -> {
                    val segment = unquotePoString(line)
                    if (state == 1) currentKey.append(segment)
                    else if (state == 2) currentVal.append(segment)
                }
            }
        }
        flush()
        return result
    }

    private fun unquotePoString(quoted: String): String {
        if (quoted.length < 2 || !quoted.startsWith("\"") || !quoted.endsWith("\"")) return quoted
        val inner = quoted.substring(1, quoted.length - 1)
        val out = StringBuilder(inner.length)
        var i = 0
        while (i < inner.length) {
            val ch = inner[i]
            if (ch == '\\' && i + 1 < inner.length) {
                when (val next = inner[i + 1]) {
                    'n' -> out.append('\n')
                    'r' -> out.append('\r')
                    't' -> out.append('\t')
                    '"' -> out.append('"')
                    '\\' -> out.append('\\')
                    else -> out.append(next)
                }
                i += 2
            } else {
                out.append(ch)
                i++
            }
        }
        return out.toString()
    }
}
