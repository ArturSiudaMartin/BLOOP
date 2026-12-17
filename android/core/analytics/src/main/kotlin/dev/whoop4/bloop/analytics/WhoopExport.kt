package dev.whoop4.bloop.analytics

/**
 * Reads the CSV files of a WHOOP data export (requested in the WHOOP app, sent as a zip): physiological_cycles,
 * sleeps and workouts. Columns are found by their header names, ignoring case and spacing, so a reordered or
 * slightly different export still reads.
 */
object WhoopExport {
    class Table(val header: List<String>, val rows: List<List<String>>) {
        private val index = header.mapIndexed { i, h -> norm(h) to i }.toMap()

        fun has(name: String) = col(name) != null
        private fun col(name: String): Int? = index[norm(name)]
        fun str(row: List<String>, name: String): String? = col(name)?.let { row.getOrNull(it) }?.trim()?.takeIf { it.isNotEmpty() }
        fun num(row: List<String>, name: String): Double? = str(row, name)?.removeSuffix("%")?.trim()?.toDoubleOrNull()
        fun bool(row: List<String>, name: String): Boolean = str(row, name)?.lowercase() in setOf("true", "1", "yes")

        private fun norm(s: String) = s.lowercase().replace(Regex("\\s+"), " ").trim()
    }

    data class Files(val cycles: Table, val sleeps: Table?, val workouts: Table?)

    /** [named] maps file names to their text. Null when no physiological_cycles file is among them. */
    fun from(named: Map<String, String>): Files? {
        fun find(key: String) = named.entries.firstOrNull { it.key.lowercase().contains(key) }?.let { parseCsv(it.value) }
        val cycles = find("physiological_cycles") ?: return null
        return Files(cycles, find("sleeps"), find("workouts"))
    }

    /** RFC 4180 CSV: quoted fields may hold commas, quotes ("") and line breaks. */
    fun parseCsv(text: String): Table {
        val rows = ArrayList<List<String>>()
        var row = ArrayList<String>()
        val field = StringBuilder()
        var quoted = false
        var i = 0
        val t = text.removePrefix("﻿")
        while (i < t.length) {
            val c = t[i]
            if (quoted) {
                if (c == '"') {
                    if (i + 1 < t.length && t[i + 1] == '"') { field.append('"'); i++ } else quoted = false
                } else field.append(c)
            } else when (c) {
                '"' -> quoted = true
                ',' -> { row += field.toString(); field.clear() }
                '\r' -> Unit
                '\n' -> { row += field.toString(); field.clear(); if (row.any { it.isNotEmpty() }) rows += row; row = ArrayList() }
                else -> field.append(c)
            }
            i++
        }
        if (field.isNotEmpty() || row.isNotEmpty()) { row += field.toString(); if (row.any { it.isNotEmpty() }) rows += row }
        return Table(rows.firstOrNull() ?: emptyList(), rows.drop(1))
    }

    /** Minutes after midnight of a "yyyy-MM-dd HH:mm:ss" (or ISO "T") time; null if unreadable. */
    fun clockMinutes(s: String?): Double? {
        val m = Regex("(\\d{1,2}):(\\d{2})(?::(\\d{2}))?").find(s?.substringAfter('T')?.substringAfter(' ') ?: return null) ?: return null
        val (h, mi, se) = m.destructured
        return h.toInt() * 60 + mi.toInt() + (se.toIntOrNull() ?: 0) / 60.0
    }
}
