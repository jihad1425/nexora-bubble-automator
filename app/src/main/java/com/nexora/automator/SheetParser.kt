package com.nexora.automator

import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.BufferedReader
import java.io.InputStream
import java.math.BigDecimal
import java.util.zip.ZipInputStream

data class TaskRow(
    val rowNumber: Int,
    val uid: String,
    val twoFa: String,
    val cookies: String
)

object SheetParser {

    fun parse(input: InputStream, fileName: String = ""): List<TaskRow> {
        val bytes = input.readBytes()
        val isXlsx = fileName.endsWith(".xlsx", ignoreCase = true) ||
            (bytes.size >= 2 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte())

        val matrix: List<List<String>> = if (isXlsx) {
            parseXlsxMatrix(bytes.inputStream())
        } else {
            parseCsvMatrix(bytes.inputStream())
        }

        val rows = mutableListOf<TaskRow>()
        val startIdx = if (matrix.isNotEmpty() && looksLikeHeader(matrix[0])) 1 else 0

        for (i in startIdx until matrix.size) {
            val cols = matrix[i]
            val uid = normalizeNumericId(cols.getOrElse(0) { "" })
            val twoFa = cols.getOrElse(1) { "" }.trim()
            val cookies = if (cols.size > 2) cols.drop(2).joinToString(";").trim() else ""
            if (uid.isNotEmpty()) {
                rows.add(TaskRow(rowNumber = i + 1, uid = uid, twoFa = twoFa, cookies = cookies))
            }
        }
        return rows
    }

    private fun normalizeNumericId(raw: String): String {
        val cleaned = raw.trim()
        if (cleaned.isEmpty()) return ""
        return try {
            if (cleaned.contains('e', ignoreCase = true) || cleaned.endsWith(".0")) {
                BigDecimal(cleaned).stripTrailingZeros().toPlainString()
            } else {
                cleaned
            }
        } catch (_: Exception) {
            cleaned
        }
    }

    private fun looksLikeHeader(row: List<String>): Boolean {
        val joined = row.joinToString(" ").lowercase()
        return joined.contains("uid") || joined.contains("2fa") || joined.contains("cookie")
    }

    private fun parseCsvMatrix(input: InputStream): List<List<String>> {
        val text = BufferedReader(input.reader()).use { it.readText() }
        return text.lines()
            .filter { it.isNotBlank() }
            .map { line -> line.split(",", "\t").map { it.trim().removeSurrounding("\"") } }
    }

    private fun parseXlsxMatrix(input: InputStream): List<List<String>> {
        val sharedStrings = mutableListOf<String>()
        var sheetXml: ByteArray? = null

        ZipInputStream(input).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                val name = entry.name.lowercase()
                when {
                    name == "xl/sharedstrings.xml" -> {
                        sharedStrings.addAll(parseSharedStrings(zip.readBytes().inputStream()))
                    }
                    name == "xl/worksheets/sheet1.xml" ||
                        (sheetXml == null && name.startsWith("xl/worksheets/sheet") && name.endsWith(".xml")) -> {
                        sheetXml = zip.readBytes()
                    }
                }
                entry = zip.nextEntry
            }
        }

        val xml = sheetXml ?: return emptyList()
        return parseSheetXml(xml.inputStream(), sharedStrings)
    }

    private fun parseSharedStrings(input: InputStream): List<String> {
        val list = mutableListOf<String>()
        val factory = XmlPullParserFactory.newInstance()
        val parser = factory.newPullParser()
        parser.setInput(input, "UTF-8")

        var event = parser.eventType
        val current = StringBuilder()
        var inSi = false

        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> if (parser.name == "si") {
                    inSi = true
                    current.clear()
                }
                XmlPullParser.TEXT -> if (inSi) current.append(parser.text)
                XmlPullParser.END_TAG -> if (parser.name == "si") {
                    list.add(current.toString())
                    inSi = false
                }
            }
            event = parser.next()
        }
        return list
    }

    private fun parseSheetXml(input: InputStream, sharedStrings: List<String>): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        var currentRow = mutableMapOf<Int, String>()

        val factory = XmlPullParserFactory.newInstance()
        val parser = factory.newPullParser()
        parser.setInput(input, "UTF-8")

        var event = parser.eventType
        var cellType: String? = null
        var colIndex = 0
        var inV = false
        val valueBuf = StringBuilder()

        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> when (parser.name) {
                    "row" -> currentRow = mutableMapOf()
                    "c" -> {
                        cellType = parser.getAttributeValue(null, "t")
                        val ref = parser.getAttributeValue(null, "r") ?: "A1"
                        colIndex = colRefToIndex(ref)
                        valueBuf.clear()
                    }
                    "v", "t" -> inV = true
                }
                XmlPullParser.TEXT -> if (inV) valueBuf.append(parser.text)
                XmlPullParser.END_TAG -> when (parser.name) {
                    "v", "t" -> inV = false
                    "c" -> {
                        val raw = valueBuf.toString()
                        val resolved = if (cellType == "s") {
                            sharedStrings.getOrElse(raw.toIntOrNull() ?: -1) { raw }
                        } else {
                            raw
                        }
                        currentRow[colIndex] = resolved
                    }
                    "row" -> if (currentRow.isNotEmpty()) {
                        val maxCol = currentRow.keys.maxOrNull() ?: 0
                        rows.add((0..maxCol).map { currentRow[it] ?: "" })
                    }
                }
            }
            event = parser.next()
        }
        return rows
    }

    private fun colRefToIndex(ref: String): Int {
        var idx = 0
        for (ch in ref) {
            if (ch.isLetter()) idx = idx * 26 + (ch.uppercaseChar().code - 'A'.code + 1) else break
        }
        return (idx - 1).coerceAtLeast(0)
    }
}

object ResultStore {
    val submittedUids = mutableListOf<String>()
    val duplicateUids = mutableListOf<String>()

    fun clear() {
        submittedUids.clear()
        duplicateUids.clear()
    }
}
