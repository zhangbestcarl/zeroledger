package com.autoledger.zeroledger.data.io

import com.autoledger.zeroledger.data.db.CaptureSource
import com.autoledger.zeroledger.data.db.TxChannel
import com.autoledger.zeroledger.data.db.TxDirection
import com.autoledger.zeroledger.data.db.TxTimeSource
import com.autoledger.zeroledger.data.parser.ParsedTransaction
import com.autoledger.zeroledger.data.parser.RuleSet
import com.autoledger.zeroledger.data.repository.IngestResult
import com.autoledger.zeroledger.data.repository.LedgerRepository
import java.math.BigDecimal
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import javax.inject.Inject
import javax.inject.Singleton

/** 恢复结果：新增 / 已有 / 待确认，三项分开报，别只给一个数字 */
data class RestoreOutcome(
    val inserted: Int,
    val duplicate: Int,
    val pending: Int,
    val total: Int
) {
    fun describe(): String = buildString {
        append("新增 $inserted 笔")
        if (duplicate > 0) append("，已有 $duplicate 笔（按金额+时间+商户+渠道去重）")
        if (pending > 0) append("，$pending 笔进待确认")
        if (inserted == 0 && duplicate > 0) append("。这份备份之前已经恢复过")
    }
}

/**
 * 把「导出的加密备份 .zlb」恢复回本机账目。
 *
 * 存在的理由：debug 包每次 CI 构建的签名都不同，覆盖安装会被系统拒绝
 * （INSTALL_FAILED_UPDATE_INCOMPATIBLE），只能卸载再装，而卸载会删掉
 * /data/data/<pkg> 里的加密库。所以「导出 → 恢复」必须是闭环，
 * 否则迁移就是死路：能导出，导不回来。
 *
 * 恢复走 [LedgerRepository.importParsed]，与账单导入同一条写入路径：
 * 同样的指纹去重、同样的审计。因此同一份备份重复恢复不会产生重复账。
 */
@Singleton
class BackupRestore @Inject constructor(
    private val repository: LedgerRepository
) {

    suspend fun restore(bytes: ByteArray, password: String): RestoreOutcome {
        val plain = try {
            SecureBackup.open(bytes, password)
        } catch (e: javax.crypto.AEADBadTagException) {
            // GCM 校验失败：密码错，或文件被改过。不存在"解出半截乱码"的情况
            throw IllegalArgumentException("密码不对（或备份文件被改动过）")
        }
        val text = try {
            String(plain, Charsets.UTF_8)
        } finally {
            plain.fill(0)
        }

        val rows = BackupCsv.parse(text)
        if (rows.isEmpty()) throw IllegalArgumentException("备份里没有可恢复的记录")

        var inserted = 0
        var duplicate = 0
        var pending = 0
        rows.forEach { row ->
            // 原状态是待确认的，恢复后仍是待确认（不擅自替用户确认）
            val confidence = if (row.status.equals("PENDING", true)) {
                minOf(row.confidence, 0.5f)
            } else {
                maxOf(row.confidence, 0.6f)
            }
            val parsed = ParsedTransaction(
                amountCents = row.amountCents,
                direction = row.direction,
                merchant = row.merchant,
                merchantNormalized = RuleSet.normalizeMerchant(row.merchant),
                channel = row.channel,
                cardLast4 = null,
                occurredAt = row.occurredAt,
                timeSource = TxTimeSource.INFERRED,
                category = row.category.ifBlank { "其他" },
                categorySource = "RESTORE",
                confidence = confidence,
                rawText = "备份恢复",
                sourceChannel = CaptureSource.IMPORT
            )
            when (repository.importParsed(parsed)) {
                is IngestResult.Inserted -> inserted++
                is IngestResult.Merged -> duplicate++
                else -> pending++
            }
        }
        return RestoreOutcome(inserted, duplicate, pending, rows.size)
    }
}

/**
 * 解析自己导出的备份 CSV（BackupCrypto.exportCsv 的产物），纯函数便于单测。
 *
 * 列：时间,方向,金额(元),商户,渠道,类别,状态,置信度,来源
 * 与账单导入不同，这里**按列名精确对应**，不做同义词猜测——格式是我们自己定的。
 */
object BackupCsv {

    data class Row(
        val occurredAt: Long,
        val direction: String,
        val amountCents: Long,
        val merchant: String,
        val channel: String,
        val category: String,
        val status: String,
        val confidence: Float
    )

    private val TIME_FORMATS = listOf("yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd HH:mm")

    fun parse(text: String): List<Row> {
        val table = CsvRows.parse(text.trimStart('\uFEFF'))
        if (table.size < 2) return emptyList()

        val headerIdx = table.indexOfFirst { row ->
            val cells = row.map { normalize(it) }
            cells.any { it == "时间" || it == "交易时间" } &&
                cells.any { it.startsWith("金额") }
        }
        if (headerIdx < 0) return emptyList()

        val header = table[headerIdx].map { normalize(it) }
        fun col(vararg names: String): Int =
            header.indexOfFirst { h -> names.any { h == it } }

        val timeIdx = col("时间", "交易时间")
        val amountIdx = col("金额(元)", "金额")
        val dirIdx = col("方向", "收支")
        val merchantIdx = col("商户", "对方", "交易对方")
        val channelIdx = col("渠道")
        val categoryIdx = col("类别")
        val statusIdx = col("状态")
        val confIdx = col("置信度")

        if (timeIdx < 0 || amountIdx < 0) return emptyList()

        val rows = mutableListOf<Row>()
        for (i in headerIdx + 1 until table.size) {
            val cells = table[i]
            fun cell(idx: Int): String = if (idx in cells.indices) cells[idx].trim() else ""
            val occurredAt = parseTime(cell(timeIdx)) ?: continue
            val cents = parseCents(cell(amountIdx)) ?: continue
            rows.add(
                Row(
                    occurredAt = occurredAt,
                    direction = normalizeDirection(cell(dirIdx)),
                    amountCents = cents,
                    merchant = cell(merchantIdx).ifBlank { "备份恢复" },
                    channel = normalizeChannel(cell(channelIdx)),
                    category = cell(categoryIdx).ifBlank { "其他" },
                    status = cell(statusIdx).ifBlank { "CONFIRMED" },
                    confidence = cell(confIdx).toFloatOrNull() ?: 1f
                )
            )
        }
        return rows
    }

    private fun normalize(raw: String): String = raw.trim().trim('"').replace(Regex("\\s+"), "")

    private fun parseCents(raw: String): Long? {
        val s = raw.trim().replace("¥", "").replace("￥", "").replace("元", "").replace(",", "")
        if (s.isBlank()) return null
        return runCatching {
            BigDecimal(s).movePointRight(2).setScale(0, java.math.RoundingMode.HALF_UP).longValueExact()
        }.getOrNull()?.takeIf { it > 0 }
    }

    /** 导出的是 EXPENSE/INCOME/REFUND；也容忍中文与大小写差异 */
    private fun normalizeDirection(raw: String): String {
        val t = raw.trim()
        return when {
            t.contains("退款") || t.equals(TxDirection.REFUND, true) -> TxDirection.REFUND
            t.contains("收入") || t.equals(TxDirection.INCOME, true) -> TxDirection.INCOME
            else -> TxDirection.EXPENSE
        }
    }

    private fun normalizeChannel(raw: String): String {
        val t = raw.trim()
        return when {
            t.contains("微信") || t.equals(TxChannel.WECHAT, true) -> TxChannel.WECHAT
            t.contains("支付宝") || t.equals(TxChannel.ALIPAY, true) -> TxChannel.ALIPAY
            t.contains("银联") || t.contains("云闪付") || t.equals(TxChannel.UNIONPAY, true) -> TxChannel.UNIONPAY
            t.contains("银行") || t.equals(TxChannel.BANK, true) -> TxChannel.BANK
            t.contains("现金") || t.equals(TxChannel.CASH, true) -> TxChannel.CASH
            else -> TxChannel.ALIPAY
        }
    }

    private fun parseTime(raw: String): Long? {
        val text = raw.trim()
        if (text.isBlank()) return null
        // 导出时按本地时区格式化，恢复也按本地时区解析：同一台设备/同一时区迁移不会偏移
        for (pattern in TIME_FORMATS) {
            runCatching {
                val fmt = SimpleDateFormat(pattern, Locale.CHINA)
                    .apply { isLenient = false; timeZone = TimeZone.getDefault() }
                fmt.parse(text)?.let { return it.time }
            }
        }
        text.toLongOrNull()?.let { return it } // 容错：毫秒时间戳
        return null
    }
}
