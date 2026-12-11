package com.autoledger.zeroledger.data.io

import com.autoledger.zeroledger.data.db.DiffType
import com.autoledger.zeroledger.data.db.LedgerDatabase
import com.autoledger.zeroledger.data.db.ReconcileItemEntity
import com.autoledger.zeroledger.data.db.ReconcileReportEntity
import com.autoledger.zeroledger.data.db.TxChannel
import com.autoledger.zeroledger.data.db.TxDirection
import com.autoledger.zeroledger.data.db.TxTimeSource
import com.autoledger.zeroledger.data.db.TransactionEntity
import com.autoledger.zeroledger.data.parser.CategoryGuesser
import com.autoledger.zeroledger.data.parser.ParsedTransaction
import com.autoledger.zeroledger.data.parser.RuleSet
import com.autoledger.zeroledger.data.repository.IngestResult
import com.autoledger.zeroledger.data.repository.LedgerRepository
import java.math.BigDecimal
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.GregorianCalendar
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import javax.inject.Inject
import javax.inject.Singleton

data class BillRow(
    val occurredAt: Long,
    val amountCents: Long,
    val direction: String,
    val merchant: String,
    val externalId: String?,
    val channel: String
)

/** 解析结果 + 自证信息：商店/用户反馈"导不进去"时，这几项能直接说明卡在哪一步 */
data class BillParseResult(
    val rows: List<BillRow>,
    val format: String,
    val encoding: String,
    /** 表头在第几行（0 基）；-1 表示没找到表头 */
    val headerRow: Int,
    val skippedRows: Int,
    /** 表头识别到的列名，用于排查"列没认出来" */
    val columns: Map<String, String> = emptyMap()
) {
    val ok: Boolean get() = headerRow >= 0 && rows.isNotEmpty()
    fun describe(): String = buildString {
        append(format).append(" · ").append(encoding)
        if (headerRow >= 0) append(" · 表头第 ${headerRow + 1} 行")
        append(" · 识别 ${rows.size} 行")
        if (skippedRows > 0) append(" · 跳过 $skippedRows 行")
    }
}

/**
 * 支付宝/微信账单解析（CSV 与 XLSX 同一套列映射）。
 *
 * 老实现有三个致命问题，这也是"CSV 导不进去"的完整原因：
 *  1. 用 UTF-8 硬读——支付宝导出是 GBK，中文列名全成乱码，匹配不到列直接返回 0 行；
 *  2. 把第一行当表头——支付宝前面有 4 行说明、微信有十几行说明，表头根本不在首行；
 *  3. 列名只认半角括号——导出文件里是「金额（元）」，`金额(元)` 匹配不上。
 * 现在：编码嗅探 + 表头扫描 + 归一化匹配（去空白、全角转半角、同义词表）。
 */
object BillParser {

    /** 让解析器自己从文件前言与「支付方式」列判断渠道 */
    const val AUTO_CHANNEL = "AUTO"

    private val ZIP_MAGIC = byteArrayOf(0x50, 0x4B, 0x03, 0x04) // "PK\x03\x04"

    // 列名同义词。顺序即优先级，靠前的先匹配
    private val TIME_KEYS = listOf("交易时间", "交易创建时间", "付款时间", "创建时间", "交易日期", "时间")
    private val AMOUNT_KEYS = listOf("金额(元)", "金额", "发生金额", "交易金额", "金额(元)")
    // 「方向」是零账自己导出的列名：不加它，备份 CSV 重新导入时收入/退款会全变支出
    private val DIRECTION_KEYS = listOf("收/支", "收支", "收付", "借贷标志", "方向")
    // 「商户」放最后：支付宝账单里还有「商户订单号」，靠前面的「交易对方」先命中才不会串列
    private val MERCHANT_KEYS = listOf("交易对方", "商户名称", "对方", "交易对象", "商品名称", "商品", "商户")
    private val ID_KEYS = listOf("交易单号", "交易号", "订单号", "商户单号")
    private val STATUS_KEYS = listOf("交易状态", "当前状态", "状态")
    private val PAY_METHOD_KEYS = listOf("支付方式", "付款方式", "收/付款方式", "付款方")

    /** 这些状态的行不入账：钱根本没动，或者已经回退 */
    private val DEAD_STATUS = listOf("交易关闭", "已关闭", "支付失败", "交易失败", "已撤销", "已取消", "已过期")

    fun parseBytes(bytes: ByteArray, channel: String): BillParseResult {
        if (bytes.size >= 4 && bytes.copyOfRange(0, 4).contentEquals(ZIP_MAGIC)) {
            val rows = XlsxReader.readRows(bytes)
            return parseTable(rows, channel, "XLSX", "—")
        }
        val decoded = TextDecode.decode(bytes)
        // 兜底：某些渠道把 CSV 存成 .xlsx，实际是纯文本
        if (decoded.text.startsWith("PK") && bytes.size > 4) {
            runCatching { XlsxReader.readRows(bytes) }.getOrNull()?.let { rows ->
                if (rows.isNotEmpty()) return parseTable(rows, channel, "XLSX", "—")
            }
        }
        return parseTable(CsvRows.parse(decoded.text), channel, "CSV", decoded.charset)
    }

    fun parseText(text: String, channel: String): BillParseResult {
        val trimmed = text.trimStart('\uFEFF')
        if (trimmed.startsWith("PK")) {
            return BillParseResult(emptyList(), "粘贴文本", "—", -1, 0)
        }
        return parseTable(CsvRows.parse(trimmed), channel, "CSV(粘贴)", "UTF-8")
    }

    private fun parseTable(
        table: List<List<String>>,
        channel: String,
        format: String,
        encoding: String
    ): BillParseResult {
        if (table.size < 2) return BillParseResult(emptyList(), format, encoding, -1, 0)

        val headerRow = detectHeader(table)
        if (headerRow < 0) {
            return BillParseResult(emptyList(), format, encoding, -1, 0)
        }

        val header = table[headerRow].map { normalizeHeader(it) }
        fun find(keys: List<String>): Int = keys.firstNotNullOfOrNull { key ->
            header.indexOfFirst { it.contains(key) }.takeIf { it >= 0 }
        } ?: -1

        val timeIdx = find(TIME_KEYS)
        val amountIdx = find(AMOUNT_KEYS)
        val dirIdx = find(DIRECTION_KEYS)
        val merchantIdx = find(MERCHANT_KEYS)
        val idIdx = find(ID_KEYS)
        val statusIdx = find(STATUS_KEYS)
        val payIdx = find(PAY_METHOD_KEYS)

        val columns = buildMap {
            if (timeIdx >= 0) put("时间", table[headerRow][timeIdx].trim())
            if (amountIdx >= 0) put("金额", table[headerRow][amountIdx].trim())
            if (dirIdx >= 0) put("收支", table[headerRow][dirIdx].trim())
            if (merchantIdx >= 0) put("对方", table[headerRow][merchantIdx].trim())
            if (idIdx >= 0) put("单号", table[headerRow][idIdx].trim())
        }

        if (timeIdx < 0 || amountIdx < 0) {
            return BillParseResult(emptyList(), format, encoding, -1, 0, columns)
        }

        // 渠道：显式指定就用指定值；AUTO 时先由文件前言判断，
        // 再被每行的「支付方式」覆盖（同一份银行卡账单里可能混着微信/支付宝消费）
        val fileChannel = if (channel == AUTO_CHANNEL) sniffChannel(table) else channel

        var skipped = 0
        val rows = mutableListOf<BillRow>()
        for (i in headerRow + 1 until table.size) {
            val cells = table[i]
            fun cell(idx: Int): String = if (idx in cells.indices) cells[idx].trim().trim('"') else ""

            val timeRaw = cell(timeIdx)
            val amountRaw = cell(amountIdx)
            if (timeRaw.isBlank() && amountRaw.isBlank()) { skipped++; continue }

            val cents = parseAmount(amountRaw)
            if (cents == null || cents <= 0L) { skipped++; continue }

            val status = if (statusIdx >= 0) cell(statusIdx) else ""
            if (DEAD_STATUS.any { status.contains(it) }) { skipped++; continue }

            val dirRaw = if (dirIdx >= 0) cell(dirIdx) else ""
            // 「不计收支」是转账/还款这类不影响收支平衡的记录，记进来会污染报表
            if (dirRaw.contains("不计") || dirRaw == "/" || dirRaw == "-") { skipped++; continue }

            val direction = when {
                dirRaw.contains("收入") -> TxDirection.INCOME
                dirRaw.contains("支出") -> TxDirection.EXPENSE
                status.contains("退款") -> TxDirection.INCOME
                else -> TxDirection.EXPENSE
            }

            val occurredAt = parseTime(timeRaw)
            if (occurredAt == null) { skipped++; continue }

            rows.add(
                BillRow(
                    occurredAt = occurredAt,
                    amountCents = cents,
                    direction = direction,
                    merchant = (if (merchantIdx >= 0) cell(merchantIdx) else "").ifBlank { "账单导入" },
                    externalId = if (idIdx >= 0) cell(idIdx).ifBlank { null } else null,
                    channel = refineChannel(if (payIdx >= 0) cell(payIdx) else "", fileChannel, dirRaw)
                )
            )
        }
        return BillParseResult(rows, format, encoding, headerRow, skipped, columns)
    }

    /** 扫前 80 行找表头：必须同时有「时间」和「金额」两列才认 */
    private fun detectHeader(table: List<List<String>>): Int {
        val limit = minOf(table.size, 80)
        for (i in 0 until limit) {
            val normalized = table[i].map { normalizeHeader(it) }
            val hasTime = TIME_KEYS.any { key -> normalized.any { it.contains(key) } }
            val hasAmount = AMOUNT_KEYS.any { key -> normalized.any { it.contains(key) } }
            if (hasTime && hasAmount) return i
        }
        return -1
    }

    /** 去空白、去引号、全角括号转半角——导出文件里「金额（元）」是常态 */
    private fun normalizeHeader(raw: String): String = raw
        .trim()
        .trim('"')
        .replace("（", "(")
        .replace("）", ")")
        .replace(Regex("\\s+"), "")

    private fun parseAmount(raw: String): Long? {
        if (raw.isBlank()) return null
        var s = raw.trim()
            .replace("¥", "").replace("￥", "")
            .replace("元", "").replace(",", "").replace("，", "")
            .replace(" ", "")
        if (s.startsWith("-")) s = s.substring(1) // 支出在部分导出里带负号，方向由「收/支」列决定
        if (s.isBlank()) return null
        return RuleSet.toCents(s)
    }

    /**
     * 「支付方式」列只能把渠道细化到支付平台，不能细化到银行卡：
     * 微信账单里写「招商银行信用卡」的那笔，渠道仍然是微信，而不是银行卡。
     */
    private fun refineChannel(payMethod: String, fallback: String, dirRaw: String): String {
        val hint = "$payMethod $dirRaw"
        return when {
            hint.contains("微信") || hint.contains("零钱") -> TxChannel.WECHAT
            hint.contains("支付宝") || hint.contains("花呗") || hint.contains("余额宝") -> TxChannel.ALIPAY
            hint.contains("银联") || hint.contains("云闪付") -> TxChannel.UNIONPAY
            else -> fallback
        }
    }

    /** 从文件前几行判断这份账单来自哪个渠道（支付宝/微信导出的前言写法固定） */
    private fun sniffChannel(table: List<List<String>>): String {
        val head = table.take(25).joinToString(" ") { it.joinToString(" ") }
        return when {
            head.contains("微信") -> TxChannel.WECHAT
            head.contains("支付宝") -> TxChannel.ALIPAY
            head.contains("云闪付") || head.contains("银联") -> TxChannel.UNIONPAY
            else -> TxChannel.ALIPAY
        }
    }

    private fun parseTime(raw: String): Long? {
        val text = raw.trim()
        if (text.isBlank()) return null

        // Excel 把日期存成序列号（1899-12-30 起的天数）
        val numeric = text.toDoubleOrNull()
        if (numeric != null && numeric > 20_000 && numeric < 80_000) {
            val base = GregorianCalendar(1899, Calendar.DECEMBER, 30, 0, 0, 0).timeInMillis
            return base + (numeric * 86_400_000L).toLong()
        }

        val patterns = listOf(
            "yyyy-MM-dd HH:mm:ss", "yyyy/MM/dd HH:mm:ss",
            "yyyy-MM-dd HH:mm", "yyyy/MM/dd HH:mm",
            "yyyy-MM-dd'T'HH:mm:ss", "yyyy年MM月dd日 HH:mm:ss",
            "yyyy-MM-dd", "yyyy/MM/dd"
        )
        for (pattern in patterns) {
            runCatching {
                val fmt = SimpleDateFormat(pattern, Locale.CHINA).apply { isLenient = false }
                fmt.parse(text)?.let { return it.time }
            }
        }
        return null
    }
}

/** 导入结果：把"导入了多少 / 重复多少 / 跳过多少"如实回报，而不是只回一个数字 */
data class ImportOutcome(
    val imported: Int,
    val duplicate: Int,
    val pending: Int,
    val parse: BillParseResult
) {
    val total: Int get() = imported + duplicate + pending
    fun describe(): String = buildString {
        if (parse.headerRow < 0) {
            append("没找到表头：确认这是支付宝/微信导出的账单文件（需含「时间」和「金额」两列）")
        } else if (imported == 0 && duplicate > 0) {
            append("这 ${duplicate} 笔之前已经导入过，没有新增")
        } else {
            append("新增 $imported 笔")
            if (duplicate > 0) append("，重复跳过 $duplicate 笔")
            if (pending > 0) append("，待确认 $pending 笔")
        }
        append("\n").append(parse.describe())
    }
}

@Singleton
class BillImporter @Inject constructor(
    private val repository: LedgerRepository
) {
    suspend fun importBytes(bytes: ByteArray, channel: String): ImportOutcome =
        persist(BillParser.parseBytes(bytes, channel))

    suspend fun importText(text: String, channel: String): ImportOutcome =
        persist(BillParser.parseText(text, channel))

    private suspend fun persist(result: BillParseResult): ImportOutcome {
        var imported = 0
        var duplicate = 0
        var pending = 0
        result.rows.forEach { row ->
            val parsed = ParsedTransaction(
                amountCents = row.amountCents,
                direction = row.direction,
                merchant = row.merchant,
                merchantNormalized = RuleSet.normalizeMerchant(row.merchant),
                channel = row.channel,
                cardLast4 = null,
                occurredAt = row.occurredAt,
                timeSource = TxTimeSource.SCREEN,
                category = CategoryGuesser.guess(row.merchant, row.direction),
                categorySource = "IMPORT",
                confidence = 0.95f,
                rawText = "账单导入 ${row.externalId ?: ""}".trim(),
                sourceChannel = com.autoledger.zeroledger.data.db.CaptureSource.IMPORT
            )
            when (repository.importParsed(parsed)) {
                is IngestResult.Inserted -> imported++
                is IngestResult.Merged -> duplicate++
                else -> pending++
            }
        }
        return ImportOutcome(imported, duplicate, pending, result)
    }
}

@Singleton
class ReconcileEngine @Inject constructor(private val db: LedgerDatabase) {

    suspend fun reconcile(text: String, channel: String): Long =
        reconcileRows(BillParser.parseText(text, channel).rows, channel)

    suspend fun reconcileBytes(bytes: ByteArray, channel: String): Long =
        reconcileRows(BillParser.parseBytes(bytes, channel).rows, channel)

    private suspend fun reconcileRows(rows: List<BillRow>, channel: String): Long {
        val reportId = db.reconcileDao().insertReport(
            ReconcileReportEntity(
                createdAt = System.currentTimeMillis(),
                sourceFile = channel,
                total = rows.size
            )
        )
        val items = mutableListOf<ReconcileItemEntity>()

        // 外部账单内部重复
        rows.groupBy { it.externalId ?: "${it.amountCents}|${it.occurredAt / 60000L}|${it.merchant}" }
            .filter { it.value.size > 1 }
            .forEach { (key, group) ->
                items.add(
                    ReconcileItemEntity(
                        reportId = reportId, type = DiffType.DUPLICATE,
                        externalId = key, txnId = null,
                        expectedCents = group.first().amountCents, actualCents = null,
                        detail = "账单中出现 ${group.size} 次"
                    )
                )
            }

        // 与本地流水交叉比对
        rows.forEach { row ->
            val matches = db.transactionDao().findNearby(
                amount = row.amountCents,
                channel = row.channel,
                merchant = RuleSet.normalizeMerchant(row.merchant),
                from = row.occurredAt - 120_000L,
                to = row.occurredAt + 120_000L
            )
            if (matches.isEmpty()) {
                items.add(
                    ReconcileItemEntity(
                        reportId = reportId, type = DiffType.MISSING,
                        externalId = row.externalId, txnId = null,
                        expectedCents = row.amountCents, actualCents = null,
                        detail = "本地缺少该笔记录"
                    )
                )
            } else if (matches.none { it.amountCents == row.amountCents }) {
                val found = matches.first()
                items.add(
                    ReconcileItemEntity(
                        reportId = reportId, type = DiffType.AMOUNT_MISMATCH,
                        externalId = row.externalId, txnId = found.id,
                        expectedCents = row.amountCents, actualCents = found.amountCents,
                        detail = "金额不符"
                    )
                )
            }
        }
        db.reconcileDao().insertItems(items)
        return reportId
    }
}

@Singleton
class BackupCrypto @Inject constructor() {
    fun exportCsv(transactions: List<TransactionEntity>): String {
        val sb = StringBuilder("\uFEFF") // UTF-8 BOM，Excel 中文不乱码
        sb.append("时间,方向,金额(元),商户,渠道,类别,状态,置信度,来源\n")
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA)
        transactions.forEach { t ->
            val amount = BigDecimal(t.amountCents).movePointLeft(2).toPlainString()
            sb.append(listOf(
                fmt.format(Date(t.occurredAt)), t.direction, amount,
                t.merchant, t.channel, t.category, t.status,
                t.confidence.toString(), t.sources
            ).joinToString(",") { "\"${it.replace("\"", "\"\"")}\"" }).append('\n')
        }
        return sb.toString()
    }

    fun encrypt(plain: String, password: CharArray): ByteArray {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val spec = PBEKeySpec(password, salt, 120_000, 256)
        val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(spec).encoded
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"))
        return salt + cipher.iv + cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
    }

    fun decrypt(blob: ByteArray, password: CharArray): String {
        val salt = blob.copyOfRange(0, 16)
        val iv = blob.copyOfRange(16, 28)
        val spec = PBEKeySpec(password, salt, 120_000, 256)
        val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(spec).encoded
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        return String(cipher.doFinal(blob.copyOfRange(28, blob.size)), Charsets.UTF_8)
    }
}
