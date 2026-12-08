package com.autoledger.zeroledger.data.io

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/**
 * 账单文件的编码嗅探。
 *
 * 这是"CSV 导不进来"的头号原因：支付宝导出的 .csv 是 GBK（GB18030 超集）而不是 UTF-8，
 * 用 UTF-8 硬读会把中文列名全部读成替换字符，后面的表头匹配必然失败、返回 0 行。
 * 微信导出是 UTF-8 带 BOM，Excel 另存又可能是 UTF-16。
 */
object TextDecode {

    data class Decoded(val text: String, val charset: String)

    fun decode(bytes: ByteArray): Decoded {
        // 1) BOM 优先，BOM 是作者显式声明，不需要猜
        if (bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()
        ) {
            return Decoded(String(bytes, 3, bytes.size - 3, Charsets.UTF_8), "UTF-8 BOM")
        }
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
            return Decoded(String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE), "UTF-16LE")
        }
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            return Decoded(String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE), "UTF-16BE")
        }

        // 2) 严格 UTF-8：遇到非法字节就判失败，不做替换字符静默降级
        strictUtf8(bytes)?.let { return Decoded(it, "UTF-8") }

        // 3) 国标：GB18030 兼容 GBK/GB2312，先试超集
        for (name in listOf("GB18030", "GBK", "GB2312")) {
            val charset = runCatching { Charset.forName(name) }.getOrNull() ?: continue
            val text = String(bytes, charset)
            // 解出大量替换字符说明猜错了，继续试下一个
            if (!text.contains('\uFFFD')) return Decoded(text, name)
        }

        return Decoded(String(bytes, Charsets.ISO_8859_1), "ISO-8859-1")
    }

    private fun strictUtf8(bytes: ByteArray): String? = try {
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        decoder.decode(ByteBuffer.wrap(bytes)).toString()
    } catch (e: CharacterCodingException) {
        null
    }
}

/**
 * RFC 4180 行解析。
 *
 * 不能按行 split：支付宝账单的「商品名称」里会出现引号包裹的换行，
 * 按 \n 切会把一条记录拆成两行，金额列错位后整份文件解析失败。
 */
object CsvRows {

    fun parse(text: String): List<List<String>> {
        val rows = ArrayList<List<String>>()
        var row = ArrayList<String>()
        val cell = StringBuilder()
        var quoted = false
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            when {
                quoted -> when {
                    ch == '"' && i + 1 < text.length && text[i + 1] == '"' -> {
                        cell.append('"'); i++
                    }
                    ch == '"' -> quoted = false
                    else -> cell.append(ch)
                }
                ch == '"' -> quoted = true
                ch == ',' -> { row.add(cell.toString()); cell.setLength(0) }
                ch == '\r' -> Unit
                ch == '\n' -> {
                    row.add(cell.toString()); cell.setLength(0)
                    rows.add(row); row = ArrayList()
                }
                else -> cell.append(ch)
            }
            i++
        }
        if (cell.isNotEmpty() || row.isNotEmpty()) {
            row.add(cell.toString())
            rows.add(row)
        }
        return rows.filter { r -> r.any { it.isNotBlank() } }
    }
}
