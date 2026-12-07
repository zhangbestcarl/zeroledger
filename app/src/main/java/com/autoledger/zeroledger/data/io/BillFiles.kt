package com.autoledger.zeroledger.data.io

import com.autoledger.zeroledger.data.db.DiffType
import com.autoledger.zeroledger.data.db.LedgerDatabase
import com.autoledger.zeroledger.data.db.ReconcileItemEntity
import com.autoledger.zeroledger.data.db.ReconcileReportEntity
import com.autoledger.zeroledger.data.db.TxChannel
import com.autoledger.zeroledger.data.db.TxDirection
import com.autoledger.zeroledger.data.db.TxTimeSource
import com.autoledger.zeroledger.data.db.TransactionEntity
import com.autoledger.zeroledger.data.parser.ParsedTransaction
import com.autoledger.zeroledger.data.parser.RuleSet
import com.autoledger.zeroledger.data.repository.LedgerRepository
import java.math.BigDecimal
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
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
    val externalId: String?
)

/** 支付宝/微信账单 CSV 解析（兼容两家常见导出列顺序） */
object BillCsvParser {
    fun parse(text: String, channel: String): List<BillRow> {
        val lines = text.lineSequence()
            .map { it.trimStart('\uFEFF') }
            .filter { it.isNotBlank() }
            .toList()
        if (lines.size < 2) return emptyList()
        val header = splitCsv(lines.first())
        fun idx(vararg names: String): Int = names.firstNotNullOfOrNull { n ->
            header.indexOfFirst { h -> h.replace("\\s".toRegex(), "").contains(n) }.takeIf { it >= 0 }
        } ?: -1

        val timeIdx = idx("交易时间", "交易创建时间", "付款时间")
        val amountIdx = idx("金额(元)", "金额（元）", "金额")
        val dirIdx = idx("收/支", "收支")
        val merchantIdx = idx("交易对方", "商户名称", "商品")
        val idIdx = idx("交易单号", "交易号")

        if (timeIdx < 0 || amountIdx < 0) return emptyList()

        return lines.drop(1).mapNotNull { line ->
            val cols = splitCsv(line)
            fun col(i: Int): String = if (i in cols.indices) cols[i].trim().trim('"') else ""
            val cents = RuleSet.toCents(col(amountIdx).removePrefix("¥").removePrefix("￥")) ?: return@mapNotNull null
            val dirRaw = if (dirIdx >= 0) col(dirIdx) else ""
            val direction = when {
                dirRaw.contains("收入") -> TxDirection.INCOME
                dirRaw.contains("支出") || dirRaw.contains("退款") -> TxDirection.EXPENSE
                else -> TxDirection.EXPENSE
            }
            val time = parseTime(col(timeIdx))
            BillRow(
                occurredAt = time,
                amountCents = cents,
                direction = direction,
                merchant = if (merchantIdx >= 0) col(merchantIdx) else "账单导入",
                externalId = if (idIdx >= 0) col(idIdx).ifBlank { null } else null
            )
        }
    }

    /** 简易 CSV 分割：支持双引号包裹的逗号 */
    private fun splitCsv(line: String): List<String> {
        val result = mutableListOf<String>()
        val current = StringBuilder()
        var quoted = false
        for (ch in line) {
            when {
                ch == '"' -> quoted = !quoted
                ch == ',' && !quoted -> {
                    result.add(current.toString())
                    current.clear()
                }
                else -> current.append(ch)
            }
        }
        result.add(current.toString())
        return result
    }

    private fun parseTime(raw: String): Long {
        val patterns = listOf(
            "yyyy-MM-dd HH:mm:ss", "yyyy/MM/dd HH:mm:ss", "yyyy-MM-dd HH:mm"
        )
        for (p in patterns) {
            runCatching {
                SimpleDateFormat(p, Locale.CHINA).parse(raw)?.let { return it.time }
            }
        }
        return System.currentTimeMillis()
    }
}

@Singleton
class BillImporter @Inject constructor(
    private val repository: LedgerRepository
) {
    suspend fun import(text: String, channel: String): Int {
        val rows = BillCsvParser.parse(text, channel)
        rows.forEach { row ->
            val parsed = ParsedTransaction(
                amountCents = row.amountCents,
                direction = row.direction,
                merchant = row.merchant,
                merchantNormalized = RuleSet.normalizeMerchant(row.merchant),
                channel = channel,
                cardLast4 = null,
                occurredAt = row.occurredAt,
                timeSource = TxTimeSource.SCREEN,
                category = "其他",
                categorySource = "IMPORT",
                confidence = 0.95f,
                rawText = "账单导入 ${row.externalId ?: ""}",
                sourceChannel = com.autoledger.zeroledger.data.db.CaptureSource.IMPORT
            )
            repository.importParsed(parsed)
        }
        return rows.size
    }
}

@Singleton
class ReconcileEngine @Inject constructor(private val db: LedgerDatabase) {
    suspend fun reconcile(text: String, channel: String): Long {
        val rows = BillCsvParser.parse(text, channel)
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
                channel = channel,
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
