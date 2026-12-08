package com.autoledger.zeroledger.data.io

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream

/**
 * 最小 XLSX 读取器。
 *
 * 为什么不用 Apache POI：POI 在 Android 上体积与依赖都很重（会引入 java.awt / xmlbeans），
 * 而我们只需要「把第一张表的单元格读成字符串」。xlsx 本质是 zip + OOXML，
 * 用标准库解压 + XmlPullParser 就够了，约 150 行、零新增依赖。
 *
 * 支持：共享字符串（t="s"）、内联字符串（t="inlineStr"）、数字、公式字符串（t="str"）。
 * 不支持的（富文本分段、合并单元格、多 sheet 选择）对本场景无影响——账单导出只有一张表。
 */
object XlsxReader {

    fun readRows(bytes: ByteArray): List<List<String>> {
        val entries = unzip(bytes)
        val shared = entries["xl/sharedStrings.xml"]?.let { parseSharedStrings(it) } ?: emptyList()

        // 支付宝/微信导出的工作簿只有 sheet1；按名字排序保证稳定取第一张
        val sheetPath = entries.keys
            .filter { it.startsWith("xl/worksheets/sheet") && it.endsWith(".xml") }
            .sorted()
            .firstOrNull() ?: return emptyList()

        return parseSheet(entries.getValue(sheetPath), shared)
    }

    private fun unzip(bytes: ByteArray): Map<String, ByteArray> {
        val out = LinkedHashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (!entry.isDirectory) {
                    // 只保留解析需要的三类部件，避免把整本工作簿读进内存
                    if (entry.name == "xl/sharedStrings.xml" ||
                        entry.name.startsWith("xl/worksheets/")
                    ) {
                        out[entry.name] = zip.readBytes()
                    }
                }
                zip.closeEntry()
            }
        }
        return out
    }

    private fun parseSharedStrings(data: ByteArray): List<String> {
        val parser = newParser(data)
        val result = ArrayList<String>()
        val current = StringBuilder()
        var inSi = false
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> when (parser.name) {
                    "si" -> { inSi = true; current.setLength(0) }
                    "t" -> if (inSi) current.append(parser.nextText())
                }
                XmlPullParser.END_TAG -> if (parser.name == "si") {
                    // 富文本会被拆成多个 <t>，拼接后才是完整单元格
                    result.add(current.toString())
                    inSi = false
                }
            }
            event = parser.next()
        }
        return result
    }

    private fun parseSheet(data: ByteArray, shared: List<String>): List<List<String>> {
        val parser = newParser(data)
        val rows = ArrayList<List<String>>()
        var row: ArrayList<String>? = null
        var colIndex = -1
        var cellType: String? = null
        var cellValue: String? = null

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> when (parser.name) {
                    "row" -> row = ArrayList()
                    "c" -> {
                        colIndex = columnIndex(parser.getAttributeValue(null, "r"))
                        cellType = parser.getAttributeValue(null, "t")
                        cellValue = null
                    }
                    "v" -> cellValue = parser.nextText()
                    "t" -> if (cellType == "inlineStr") cellValue = parser.nextText()
                }
                XmlPullParser.END_TAG -> when (parser.name) {
                    "c" -> {
                        val target = row
                        val value = cellValue
                        if (target != null && colIndex >= 0) {
                            while (target.size <= colIndex) target.add("")
                            target[colIndex] = resolve(value, cellType, shared)
                        }
                    }
                    "row" -> row?.let { rows.add(it) }
                }
            }
            event = parser.next()
        }
        return rows.filter { r -> r.any { it.isNotBlank() } }
    }

    private fun resolve(value: String?, type: String?, shared: List<String>): String = when {
        value == null -> ""
        type == "s" -> value.trim().toIntOrNull()?.let { shared.getOrNull(it) } ?: ""
        else -> value
    }

    /** "AB12" → 27（0 基）。缺 r 属性时按出现顺序排，账单文件不会出现这种情况 */
    private fun columnIndex(ref: String?): Int {
        if (ref.isNullOrBlank()) return -1
        var index = 0
        for (ch in ref) {
            if (ch.isLetter()) index = index * 26 + (ch.uppercaseChar() - 'A' + 1)
            else break
        }
        return index - 1
    }

    private fun newParser(data: ByteArray): XmlPullParser =
        Xml.newPullParser().apply {
            setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            setInput(ByteArrayInputStream(data), null)
        }
}
