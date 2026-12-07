package com.autoledger.zeroledger.data.db

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface TransactionDao {
    @Query("SELECT * FROM transactions WHERE occurredAt >= :from AND occurredAt < :to ORDER BY occurredAt DESC")
    fun observeRange(from: Long, to: Long): Flow<List<TransactionEntity>>

    @Query("SELECT * FROM transactions ORDER BY occurredAt DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<TransactionEntity>>

    @Query("SELECT * FROM transactions WHERE status = 'PENDING' ORDER BY occurredAt DESC")
    fun observePending(): Flow<List<TransactionEntity>>

    @Query("SELECT COUNT(*) FROM transactions WHERE status = 'PENDING'")
    fun observePendingCount(): Flow<Int>

    @Query("SELECT * FROM transactions ORDER BY occurredAt DESC")
    suspend fun getAll(): List<TransactionEntity>

    @Query("SELECT * FROM transactions WHERE id = :id")
    suspend fun getById(id: Long): TransactionEntity?

    @Query("SELECT * FROM transactions WHERE fingerprint = :fp LIMIT 1")
    suspend fun getByFingerprint(fp: String): TransactionEntity?

    @Query("""SELECT * FROM transactions WHERE amountCents = :amount AND channel = :channel
        AND merchantNormalized = :merchant AND occurredAt BETWEEN :from AND :to""")
    suspend fun findNearby(amount: Long, channel: String, merchant: String, from: Long, to: Long): List<TransactionEntity>

    @Query("SELECT * FROM transactions WHERE merchantNormalized LIKE '%' || :q || '%' ORDER BY occurredAt DESC LIMIT 50")
    suspend fun search(q: String): List<TransactionEntity>

    @Query("SELECT * FROM transactions WHERE channel = :channel ORDER BY occurredAt DESC LIMIT :limit")
    suspend fun byChannel(channel: String, limit: Int): List<TransactionEntity>

    @Query("""SELECT COALESCE(SUM(amountCents),0) FROM transactions
        WHERE direction = 'EXPENSE' AND status = 'CONFIRMED' AND occurredAt >= :from AND occurredAt < :to""")
    fun observeExpenseSum(from: Long, to: Long): Flow<Long>

    @Query("""SELECT COALESCE(SUM(amountCents),0) FROM transactions
        WHERE direction = 'INCOME' AND status = 'CONFIRMED' AND occurredAt >= :from AND occurredAt < :to""")
    fun observeIncomeSum(from: Long, to: Long): Flow<Long>

    @Upsert
    suspend fun upsert(t: TransactionEntity): Long

    @Update
    suspend fun update(t: TransactionEntity)

    @Delete
    suspend fun delete(t: TransactionEntity)

    @Query("DELETE FROM transactions")
    suspend fun deleteAll()

    @Query("SELECT COUNT(*) FROM transactions")
    suspend fun count(): Int
}

@Dao
interface CandidateDao {
    @Query("SELECT * FROM candidates WHERE status = 'WAITING' ORDER BY capturedAt ASC LIMIT :limit")
    suspend fun waiting(limit: Int): List<CandidateEntity>

    @Query("SELECT * FROM candidates WHERE status = 'WAITING' ORDER BY capturedAt ASC LIMIT :limit")
    fun observeWaiting(limit: Int): Flow<List<CandidateEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(c: CandidateEntity): Long

    @Query("UPDATE candidates SET status = :status, lastError = :error, retryCount = retryCount + 1 WHERE id = :id")
    suspend fun mark(id: Long, status: String, error: String?)

    @Query("DELETE FROM candidates WHERE status = 'RESOLVED' AND capturedAt < :before")
    suspend fun purgeResolved(before: Long)
}

@Dao
interface AuditDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(a: AuditLogEntity): Long

    @Query("SELECT * FROM audit_log ORDER BY at DESC LIMIT :limit")
    fun observe(limit: Int): Flow<List<AuditLogEntity>>

    @Query("UPDATE audit_log SET rawText = NULL WHERE at < :before")
    suspend fun expireRawText(before: Long)
}

@Dao
interface RuleDao {
    @Query("SELECT * FROM rules WHERE enabled = 1 ORDER BY priority DESC")
    fun observeEnabled(): Flow<List<RuleOverrideEntity>>

    @Upsert
    suspend fun upsert(r: RuleOverrideEntity)

    @Query("DELETE FROM rules WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface ReconcileDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertReport(report: ReconcileReportEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertItems(items: List<ReconcileItemEntity>)

    @Query("SELECT * FROM reconcile_reports ORDER BY createdAt DESC")
    fun observeReports(): Flow<List<ReconcileReportEntity>>

    @Query("SELECT * FROM reconcile_items WHERE reportId = :reportId")
    fun observeItems(reportId: Long): Flow<List<ReconcileItemEntity>>

    @Query("SELECT * FROM reconcile_items WHERE reportId = :reportId")
    suspend fun items(reportId: Long): List<ReconcileItemEntity>
}

@Dao
interface PowerStatsDao {
    @Upsert
    suspend fun upsert(s: PowerStatEntity)

    @Query("SELECT * FROM power_stats ORDER BY date DESC LIMIT 7")
    fun observeRecent(): Flow<List<PowerStatEntity>>

    @Query("SELECT * FROM power_stats WHERE date = :date")
    suspend fun get(date: String): PowerStatEntity?
}

@Dao
interface BudgetDao {
    @Query("SELECT * FROM budget_limits WHERE enabled = 1")
    fun observeEnabled(): Flow<List<BudgetLimitEntity>>

    @Query("SELECT * FROM budget_limits WHERE period = :period AND year = :year AND month = :month LIMIT 1")
    suspend fun find(period: String, year: Int, month: Int): BudgetLimitEntity?

    @Upsert
    suspend fun upsert(b: BudgetLimitEntity)

    @Query("DELETE FROM budget_limits WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface SavingsGoalDao {
    @Query("SELECT * FROM savings_goals WHERE archived = 0 ORDER BY createdAt DESC")
    fun observeActive(): Flow<List<SavingsGoalEntity>>

    @Upsert
    suspend fun upsert(g: SavingsGoalEntity)

    @Query("DELETE FROM savings_goals WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface EntitlementDao {
    @Query("SELECT * FROM entitlements WHERE key = :key")
    fun observe(key: String): Flow<EntitlementEntity?>

    @Query("SELECT * FROM entitlements WHERE key = :key")
    suspend fun get(key: String): EntitlementEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun save(e: EntitlementEntity)
}
