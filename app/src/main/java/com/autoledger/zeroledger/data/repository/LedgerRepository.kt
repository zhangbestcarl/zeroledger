package com.autoledger.zeroledger.data.repository

import android.os.SystemClock
import com.autoledger.zeroledger.data.db.AuditAction
import com.autoledger.zeroledger.data.db.AuditDao
import com.autoledger.zeroledger.data.db.AuditLogEntity
import com.autoledger.zeroledger.data.db.CandidateDao
import com.autoledger.zeroledger.data.db.CandidateEntity
import com.autoledger.zeroledger.data.db.CaptureSource
import com.autoledger.zeroledger.data.db.DbHealth
import com.autoledger.zeroledger.data.db.LedgerDatabase
import com.autoledger.zeroledger.data.db.PowerStatEntity
import com.autoledger.zeroledger.data.db.RuleDao
import com.autoledger.zeroledger.data.db.TxDirection
import com.autoledger.zeroledger.data.db.TxStatus
import com.autoledger.zeroledger.data.db.TxTimeSource
import com.autoledger.zeroledger.data.db.TransactionDao
import com.autoledger.zeroledger.data.db.TransactionEntity
import com.autoledger.zeroledger.data.parser.ParsedTransaction
import com.autoledger.zeroledger.data.parser.RawCapture
import com.autoledger.zeroledger.data.parser.RuleEngine
import com.autoledger.zeroledger.data.parser.RuleSet
import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

sealed class IngestResult {
    data class Inserted(val id: Long, val confidence: Float, val status: String) : IngestResult()
    data class Merged(val id: Long) : IngestResult()
    object Candidate : IngestResult()
}

/** 统一入库管道：三条采集通道共用同一份去重、事务与审计逻辑 */
@Singleton
class LedgerRepository @Inject constructor(
    private val db: LedgerDatabase,
    private val ruleEngine: RuleEngine
) {
    private val txDao: TransactionDao = db.transactionDao()
    private val candidateDao: CandidateDao = db.candidateDao()
    private val auditDao: AuditDao = db.auditDao()
    private val ruleDao: RuleDao = db.ruleDao()
    private val powerDao = db.powerStatsDao()

    suspend fun ingest(raw: RawCapture): IngestResult {
        val started = SystemClock.elapsedRealtime()
        val overrides = ruleDao.observeEnabled().first()
        val parsed = ruleEngine.parse(raw, overrides) ?: run {
            candidateDao.insert(
                CandidateEntity(
                    channel = raw.channel,
                    packageName = raw.packageName,
                    rawText = raw.text,
                    capturedAt = raw.capturedAt,
                    status = "WAITING"
                )
            )
            recordParse(SystemClock.elapsedRealtime() - started)
            return IngestResult.Candidate
        }
        return insertParsed(parsed, started)
    }

    private suspend fun insertParsed(parsed: ParsedTransaction, started: Long): IngestResult {
        val fingerprint = RuleSet.fingerprint(parsed)

        // 指纹精确命中
        txDao.getByFingerprint(fingerprint)?.let { return merge(it, parsed) }

        // 跨分钟补偿：同金额/渠道/商户/卡尾号，时间差 <= 2 分钟视为同一笔
        val nearby = txDao.findNearby(
            amount = parsed.amountCents,
            channel = parsed.channel,
            merchant = parsed.merchantNormalized,
            from = parsed.occurredAt - 120_000L,
            to = parsed.occurredAt + 120_000L
        ).firstOrNull { it.cardLast4 == parsed.cardLast4 }

        if (nearby != null) return merge(nearby, parsed)

        val status = if (parsed.confidence < 0.6f) TxStatus.PENDING else TxStatus.CONFIRMED
        val relatedId = if (parsed.direction == TxDirection.REFUND) {
            txDao.findNearby(
                amount = parsed.amountCents,
                channel = parsed.channel,
                merchant = parsed.merchantNormalized,
                from = parsed.occurredAt - 7L * 24 * 3600 * 1000,
                to = parsed.occurredAt
            ).firstOrNull { it.direction == TxDirection.EXPENSE }?.id
        } else null

        val now = System.currentTimeMillis()
        val entity = TransactionEntity(
            fingerprint = fingerprint,
            amountCents = parsed.amountCents,
            direction = parsed.direction,
            merchant = parsed.merchant,
            merchantNormalized = parsed.merchantNormalized,
            channel = parsed.channel,
            cardLast4 = parsed.cardLast4,
            occurredAt = parsed.occurredAt,
            timeSource = parsed.timeSource,
            category = parsed.category,
            categorySource = parsed.categorySource,
            confidence = parsed.confidence,
            status = status,
            sources = parsed.sourceChannel,
            relatedTxnId = relatedId,
            createdAt = now,
            updatedAt = now
        )

        val id = db.withTransaction {
            val newId = txDao.upsert(entity)
            auditDao.insert(
                AuditLogEntity(
                    txnId = newId,
                    action = AuditAction.INSERT,
                    at = now,
                    source = parsed.sourceChannel,
                    rawText = parsed.rawText,
                    confidence = parsed.confidence
                )
            )
            newId
        }
        recordParse(SystemClock.elapsedRealtime() - started)
        return IngestResult.Inserted(id, parsed.confidence, status)
    }

    private suspend fun merge(existing: TransactionEntity, parsed: ParsedTransaction): IngestResult {
        val sources = (existing.sources.split("|").filter { it.isNotEmpty() } + parsed.sourceChannel)
            .distinct().joinToString("|")
        val updated = existing.copy(sources = sources, updatedAt = System.currentTimeMillis())
        db.withTransaction {
            txDao.update(updated)
            auditDao.insert(
                AuditLogEntity(
                    txnId = existing.id,
                    action = AuditAction.MERGE,
                    at = System.currentTimeMillis(),
                    source = parsed.sourceChannel,
                    rawText = parsed.rawText,
                    confidence = parsed.confidence
                )
            )
        }
        return IngestResult.Merged(existing.id)
    }

    /** 账单 CSV 导入复用同一入库管道与去重逻辑 */
    suspend fun importParsed(parsed: ParsedTransaction): IngestResult =
        insertParsed(parsed, SystemClock.elapsedRealtime())

    /** 手动记账：置信度 1.0，直接确认 */
    suspend fun manualAdd(
        amountCents: Long,
        direction: String,
        merchant: String,
        channel: String,
        category: String
    ): Long {
        val now = System.currentTimeMillis()
        val parsed = ParsedTransaction(
            amountCents = amountCents,
            direction = direction,
            merchant = merchant,
            merchantNormalized = RuleSet.normalizeMerchant(merchant),
            channel = channel,
            cardLast4 = null,
            occurredAt = now,
            timeSource = TxTimeSource.INFERRED,
            category = category,
            categorySource = "USER",
            confidence = 1f,
            rawText = "手动录入",
            sourceChannel = CaptureSource.MANUAL
        )
        return when (val result = insertParsed(parsed, SystemClock.elapsedRealtime())) {
            is IngestResult.Inserted -> result.id
            is IngestResult.Merged -> result.id
            else -> -1L
        }
    }

    suspend fun updateTxn(t: TransactionEntity) {
        db.withTransaction {
            txDao.update(t.copy(version = t.version + 1, updatedAt = System.currentTimeMillis()))
            auditDao.insert(
                AuditLogEntity(
                    txnId = t.id, action = AuditAction.UPDATE, at = System.currentTimeMillis(),
                    source = "MANUAL", rawText = null, confidence = t.confidence
                )
            )
        }
    }

    suspend fun deleteTxn(t: TransactionEntity) {
        db.withTransaction {
            txDao.delete(t)
            auditDao.insert(
                AuditLogEntity(
                    txnId = t.id, action = AuditAction.DELETE, at = System.currentTimeMillis(),
                    source = "MANUAL", rawText = null, confidence = t.confidence
                )
            )
        }
    }

    suspend fun confirmPending(id: Long) {
        txDao.getById(id)?.let { updateTxn(it.copy(status = TxStatus.CONFIRMED, confidence = 1f)) }
    }

    suspend fun reprocessCandidates() {
        candidateDao.waiting(50).forEach { c ->
            runCatching {
                ingest(
                    RawCapture(
                        source = c.channel,
                        channel = c.channel,
                        packageName = c.packageName,
                        text = c.rawText,
                        capturedAt = c.capturedAt
                    )
                )
                candidateDao.mark(c.id, "RESOLVED", null)
            }.onFailure { e ->
                candidateDao.mark(c.id, "WAITING", e.message)
            }
        }
    }

    /**
     * Room 的查询流会在首个收集者到来时才真正打开数据库。
     * 一旦打开失败（加密库、口令、原生库任一环节），异常会顺着 Flow 抛到
     * Compose 的收集协程里，直接杀掉进程——现象就是"闪退，且没有任何信息"。
     *
     * 统一在这里兜住：记录异常并把界面降级成空数据，让应用还能进得去、还能把
     * 失败原因显示出来。修好之后再清掉这条记录。
     */
    private fun <T> guarded(tag: String, fallback: T, upstream: Flow<T>): Flow<T> =
        upstream.catch { t ->
            DbHealth.record(tag, t)
            emit(fallback)
        }

    fun observeRecent(limit: Int = 100): Flow<List<TransactionEntity>> =
        guarded("observeRecent", emptyList(), txDao.observeRecent(limit))

    fun observeRange(from: Long, to: Long): Flow<List<TransactionEntity>> =
        guarded("observeRange", emptyList(), txDao.observeRange(from, to))

    fun observePending(): Flow<List<TransactionEntity>> =
        guarded("observePending", emptyList(), txDao.observePending())

    fun observePendingCount(): Flow<Int> =
        guarded("observePendingCount", 0, txDao.observePendingCount())

    fun observeExpenseSum(from: Long, to: Long): Flow<Long> =
        guarded("observeExpenseSum", 0L, txDao.observeExpenseSum(from, to))

    fun observeIncomeSum(from: Long, to: Long): Flow<Long> =
        guarded("observeIncomeSum", 0L, txDao.observeIncomeSum(from, to))

    fun observePower(): Flow<List<PowerStatEntity>> =
        guarded("observePower", emptyList(), powerDao.observeRecent())
    /** 仅供诊断探针使用：直接把 RoomDatabase 交出去跑一次真实打开 */
    fun rawDatabase(): LedgerDatabase = db

    suspend fun search(q: String): List<TransactionEntity> = txDao.search(q)
    suspend fun count(): Int = txDao.count()
    suspend fun allForExport(): List<TransactionEntity> = txDao.getAll()

    suspend fun destroyAll() {
        db.withTransaction {
            txDao.deleteAll()
        }
    }

    suspend fun recordOcrCall() {
        val date = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())
        val current = powerDao.get(date) ?: PowerStatEntity(date = date)
        powerDao.upsert(current.copy(ocrCalls = current.ocrCalls + 1))
    }

    private suspend fun recordParse(elapsedMs: Long, ocr: Boolean = false) {
        val date = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())
        val current = powerDao.get(date) ?: PowerStatEntity(date = date)
        val avg = if (current.avgParseMs == 0L) elapsedMs else (current.avgParseMs * 3 + elapsedMs) / 4
        powerDao.upsert(
            current.copy(
                wakeups = current.wakeups + 1,
                ocrCalls = current.ocrCalls + if (ocr) 1 else 0,
                avgParseMs = avg
            )
        )
    }

    companion object {
        fun dayRange(ts: Long): Pair<Long, Long> {
            val cal = Calendar.getInstance()
            cal.timeInMillis = ts
            cal.set(Calendar.HOUR_OF_DAY, 0)
            cal.set(Calendar.MINUTE, 0)
            cal.set(Calendar.SECOND, 0)
            cal.set(Calendar.MILLISECOND, 0)
            val from = cal.timeInMillis
            cal.add(Calendar.DAY_OF_MONTH, 1)
            return from to cal.timeInMillis
        }
    }
}
