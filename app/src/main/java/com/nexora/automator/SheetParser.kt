package com.nexora.automator

import java.io.BufferedReader
import java.io.InputStream

data class TaskRow(
    val rowNumber: Int,
    val uid: String,
    val twoFa: String,
    val cookies: String
)

object SheetParser {
    fun parseCsv(input: InputStream): List<TaskRow> {
        val text = BufferedReader(input.reader()).use { it.readText() }
        val records = splitCsvRecords(text)
        val rows = mutableListOf<TaskRow>()

        records.drop(1).forEachIndexed { index, raw ->
            val fields = parseCsvLine(raw)
            if (fields.size >= 3) {
                val uid = fields[0].trim()
                val twoFa = fields[1].trim()
                val cookies = fields.drop(2).joinToString(",").trim()
                if (uid.isNotEmpty()) {
                    rows.add(TaskRow(index + 2, uid, twoFa, cookies))
                }
            }
        }
        return rows
    }

    private fun splitCsvRecords(text: String): List<String> {
        val out = mutableListOf<String>()
        val sb = StringBuilder()
        var inQuotes = false
        for (ch in text) {
            when (ch) {
                '"' -> {
                    inQuotes = !inQuotes
                    sb.append(ch)
                }
                '\n' -> {
                    if (inQuotes) sb.append(ch)
                    else {
                        val line = sb.toString().trimEnd('\r')
                        if (line.isNotBlank()) out.add(line)
                        sb.clear()
                    }
                }
                else -> sb.append(ch)
            }
        }
        val tail = sb.toString().trimEnd('\r')
        if (tail.isNotBlank()) out.add(tail)
        return out
    }

    private fun parseCsvLine(line: String): List<String> {
        val fields = mutableListOf<String>()
        val sb = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            when {
                ch == '"' -> {
                    if (inQuotes && i + 1 < line.length && line[i + 1] == '"') {
                        sb.append('"')
                        i++
                    } else {
                        inQuotes = !inQuotes
                    }
                }
                ch == ',' && !inQuotes -> {
                    fields.add(sb.toString())
                    sb.clear()
                }
                else -> sb.append(ch)
            }
            i++
        }
        fields.add(sb.toString())
        return fields
    }
}

object ResultStore {
    val submittedUids = mutableListOf<String>()
    val duplicateUids = mutableListOf<String>()
    val failedEntries = mutableListOf<String>()

    fun clear() {
        submittedUids.clear()
        duplicateUids.clear()
        failedEntries.clear()
    }
}
