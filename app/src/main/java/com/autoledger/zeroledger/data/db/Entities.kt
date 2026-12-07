package com.autoledger.zeroledger.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

// 方向、渠道、时间来源等以字符串存储，避免枚举序数变化导致数据错位
object TxDirection {
    const val EXPENSE = "EXPENSE"
    const val INCOME = "INCOME"
    const val REFUND = "REFUND"
}

object TxChannel {
    const val ALIPAY = "ALIPAY"
    const val WECHAT = "WECHAT"
    const val UNIONPAY = "UNIONPAY"
    const val BANK = "BANK"
    const val CASH = "CASH"
}

object TxTimeSource {
    const val SCREEN = "SCREEN"
    const val NOTIFICATION = "NOTIFICATION"
    const val INFERRED = "INFERRED"
}

object TxStatus {
    const val CONFIRMED = "CONFIRMED"
    const val PENDING = "PENDING"
}

object CaptureSource {
    const val NOTIFICATION = "NOTIFICATION"
    const val ACCESSIBILITY = "ACCESSIBILITY"
    const val MANUAL = "MANUAL"
    const val IMPORT = "IMPORT"
}

object AuditAction {
    const val INSERT = "INSERT"
    const val UPDATE = "UPDATE"
    const val DELETE = "DELETE"
    const val MERGE = "MERGE"
}

object DiffType {
    const val MISSING = "MISSING"
    const val DUPLICATE = "DUPLICATE"
    const val AMOUNT_MISMATCH = "AMOUNT_MISMATCH"
}

/**
 * 交易主表。金额一律以「分」存储（Long），禁止浮点。
 */
@Entity(
    tableName = "transactions",
    indices = [
        Index(value = ["fingerprint"], unique = true),
        Index(value = ["occurredAt"]),
        Index(value = ["channel", "occurredAt"]),
        Index(value = ["merchantNormalized"]),
        Index(value = ["status", "occurredAt"]),
        Index(value = ["direction", "occurredAt"])
    ]
)
data class TransactionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val fingerprint: String,
    val amountCents: Long,
    val direction: String,
    val merchant: String,
    val merchantNormalized: String,
    val channel: String,
    val cardLast4: String?,
    val occurredAt: Long,
    val timeSource: String,
    val category: String,
    val categorySource: String,
    val confidence: Float,
    val status: String,
    val sources: String,
    val relatedTxnId: Long?,
    val createdAt: Long,
    val updatedAt: Long,
    val version: Int = 1
)

/** 候选队列：通道拿不到金额时先落这里，进程被杀后启动时重扫 */
@Entity(tableName = "candidates", indices = [Index(value = ["status"]), Index(value = ["capturedAt"])])
data class CandidateEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val channel: String,
    val packageName: String,
    val rawText: String,
    val capturedAt: Long,
    val retryCount: Int = 0,
    val lastError: String? = null,
    val status: String = "WAITING"
)

/** 审计日志：原始文本保留 30 天，之后由 Worker 置空，行保留 */
@Entity(tableName = "audit_log", indices = [Index(value = ["txnId"]), Index(value = ["at"])])
data class AuditLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val txnId: Long,
    val action: String,
    val at: Long,
    val source: String,
    var rawText: String?,
    val confidence: Float
)

/** 用户自定义规则覆盖，优先级高于 assets/rules.json */
@Entity(tableName = "rules", indices = [Index(value = ["ruleType", "packageName"])])
data class RuleOverrideEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val ruleType: String,
    val packageName: String,
    val keywordsJson: String,
    val priority: Int = 100,
    val enabled: Boolean = true,
    val updatedAt: Long
)

@Entity(tableName = "reconcile_reports")
data class ReconcileReportEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val createdAt: Long,
    val sourceFile: String,
    val total: Int
)

@Entity(tableName = "reconcile_items", indices = [Index(value = ["reportId"]), Index(value = ["type"])])
data class ReconcileItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val reportId: Long,
    val type: String,
    val externalId: String?,
    val txnId: Long?,
    val expectedCents: Long?,
    val actualCents: Long?,
    val detail: String
)

@Entity(tableName = "power_stats")
data class PowerStatEntity(
    @PrimaryKey val date: String,
    val wakeups: Int = 0,
    val cpuMs: Long = 0,
    val ocrCalls: Int = 0,
    val avgParseMs: Long = 0
)

/** MONTHLY / YEARLY 支出限额（全部免费） */
@Entity(tableName = "budget_limits", indices = [Index(value = ["period", "year", "month"], unique = true)])
data class BudgetLimitEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val period: String,
    val year: Int,
    val month: Int,
    val limitCents: Long,
    val alertThreshold: Float = 0.8f,
    val enabled: Boolean = true
)

/** 目标攒钱计划（全部免费） */
@Entity(tableName = "savings_goals")
data class SavingsGoalEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val targetCents: Long,
    val savedCents: Long = 0,
    val deadline: Long? = null,
    val createdAt: Long,
    val archived: Boolean = false
)

/** 历史授权状态表；现在全部功能免费，仅保留以兼容既有数据库版本 */
@Entity(tableName = "entitlements")
data class EntitlementEntity(
    @PrimaryKey val key: String,
    val active: Boolean,
    val source: String,
    val activatedAt: Long,
    val expiresAt: Long? = null
)
