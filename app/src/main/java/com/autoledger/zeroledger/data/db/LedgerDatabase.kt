package com.autoledger.zeroledger.data.db

import android.content.Context
import android.util.Log
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import com.autoledger.zeroledger.data.crypto.KeyManager
// sqlcipher-android 4.5.5 起包名由 net.sqlcipher.database 改为 net.zetetic.database.sqlcipher，
// SupportFactory 更名为 SupportOpenHelperFactory，且不再提供 loadLibs()，
// 需要自己加载随 AAR 打包进来的 libsqlcipher.so
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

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
            // SQLCipher 原生库必须先加载；新版工件不再提供 loadLibs()，直接加载 so
            System.loadLibrary("sqlcipher")

            // 口令被重置过说明旧库已经无法解密（典型场景：系统备份还原后 Keystore 密钥丢失）。
            // 留着旧文件只会让每次启动都在开库这一步失败，先清掉再重建。
            val prefs = context.getSharedPreferences(KeyManager.PREFS_NAME, Context.MODE_PRIVATE)
            if (prefs.getBoolean(KeyManager.REGENERATED_FLAG, false)) {
                deleteStaleFiles(context)
                prefs.edit().putBoolean(KeyManager.REGENERATED_FLAG, false).apply()
            }

            val factory = SupportOpenHelperFactory(passphrase)
            return Room.databaseBuilder(
                context.applicationContext,
                LedgerDatabase::class.java,
                "ledger.db"
            )
                .openHelperFactory(factory)
                .addCallback(object : Callback() {
                    override fun onOpen(db: SupportSQLiteDatabase) {
                        super.onOpen(db)
                        // WAL 在加密库下同样生效；同步级别 NORMAL 降低功耗。
                        // 这两句只是性能调优，不能因为它们失败就让整个数据库打不开——
                        // 某些 SQLCipher/文件系统组合下切换 journal_mode 会抛异常，
                        // 那样会把首次查询连带打死，现象就是启动即闪退。
                        // 注意：这里失败绝不能调用 DbHealth.record()——调优失败不等于数据库坏了，
                        // 否则会凭空弹出一个"数据库未能正常打开"的红色横幅（实测踩过）。
                        runCatching { db.execSQL("PRAGMA journal_mode=WAL") }
                            .onFailure { Log.w("LedgerDatabase", "WAL 调优跳过：${it.message}") }
                        runCatching { db.execSQL("PRAGMA synchronous=NORMAL") }
                            .onFailure { Log.w("LedgerDatabase", "synchronous 调优跳过：${it.message}") }
                    }
                })
                // version 1 为基线；后续升级在此追加显式 Migration，禁止破坏性迁移
                .build()
        }

        /** 清掉旧口令加密的库文件（含 WAL/SHM/journal 配套文件） */
        private fun deleteStaleFiles(context: Context) {
            val base = context.getDatabasePath("ledger.db").path
            listOf("", "-wal", "-shm", "-journal").forEach { suffix ->
                runCatching { java.io.File(base + suffix).delete() }
            }
        }
    }
}
