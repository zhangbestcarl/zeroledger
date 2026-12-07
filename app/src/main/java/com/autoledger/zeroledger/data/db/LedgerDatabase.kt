package com.autoledger.zeroledger.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import net.sqlcipher.database.SQLiteDatabase
import net.sqlcipher.database.SupportFactory

@Database(
    entities = [
        TransactionEntity::class,
        CandidateEntity::class,
        AuditLogEntity::class,
        RuleOverrideEntity::class,
        ReconcileReportEntity::class,
        ReconcileItemEntity::class,
        PowerStatEntity::class,
        BudgetLimitEntity::class,
        SavingsGoalEntity::class,
        EntitlementEntity::class
    ],
    version = 1,
    exportSchema = true
)
abstract class LedgerDatabase : RoomDatabase() {
    abstract fun transactionDao(): TransactionDao
    abstract fun candidateDao(): CandidateDao
    abstract fun auditDao(): AuditDao
    abstract fun ruleDao(): RuleDao
    abstract fun reconcileDao(): ReconcileDao
    abstract fun powerStatsDao(): PowerStatsDao
    abstract fun budgetDao(): BudgetDao
    abstract fun savingsGoalDao(): SavingsGoalDao
    abstract fun entitlementDao(): EntitlementDao

    companion object {
        @Volatile
        private var instance: LedgerDatabase? = null

        fun get(context: Context, passphrase: ByteArray): LedgerDatabase {
            return instance ?: synchronized(this) {
                instance ?: build(context, passphrase).also { instance = it }
            }
        }

        private fun build(context: Context, passphrase: ByteArray): LedgerDatabase {
            // SQLCipher 原生库必须先加载
            SQLiteDatabase.loadLibs(context.applicationContext)
            val factory = SupportFactory(passphrase)
            return Room.databaseBuilder(
                context.applicationContext,
                LedgerDatabase::class.java,
                "ledger.db"
            )
                .openHelperFactory(factory)
                .addCallback(object : Callback() {
                    override fun onOpen(db: SupportSQLiteDatabase) {
                        super.onOpen(db)
                        // WAL 在加密库下同样生效；同步级别 NORMAL 降低功耗
                        db.execSQL("PRAGMA journal_mode=WAL")
                        db.execSQL("PRAGMA synchronous=NORMAL")
                    }
                })
                // version 1 为基线；后续升级在此追加显式 Migration，禁止破坏性迁移
                .build()
        }
    }
}
