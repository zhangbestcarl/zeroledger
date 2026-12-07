package com.autoledger.zeroledger.di

import android.content.Context
import com.autoledger.zeroledger.capture.MlKitOcrEngine
import com.autoledger.zeroledger.capture.OcrEngine
import com.autoledger.zeroledger.data.crypto.KeyManager
import com.autoledger.zeroledger.data.db.AuditDao
import com.autoledger.zeroledger.data.db.BudgetDao
import com.autoledger.zeroledger.data.db.CandidateDao
import com.autoledger.zeroledger.data.db.EntitlementDao
import com.autoledger.zeroledger.data.db.LedgerDatabase
import com.autoledger.zeroledger.data.db.PowerStatsDao
import com.autoledger.zeroledger.data.db.ReconcileDao
import com.autoledger.zeroledger.data.db.RuleDao
import com.autoledger.zeroledger.data.db.SavingsGoalDao
import com.autoledger.zeroledger.data.db.TransactionDao
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AppModule {
    @Provides
    @Singleton
    fun provideDatabase(
        @ApplicationContext context: Context,
        keyManager: KeyManager
    ): LedgerDatabase = LedgerDatabase.get(context, keyManager.getOrCreatePassphrase())

    // DAO 全部由数据库实例派生，不单独持有状态。
    // 逐个提供而不是让调用方注入整库，注入面更窄、也便于单测替换。
    @Provides
    fun provideTransactionDao(db: LedgerDatabase): TransactionDao = db.transactionDao()

    @Provides
    fun provideCandidateDao(db: LedgerDatabase): CandidateDao = db.candidateDao()

    @Provides
    fun provideAuditDao(db: LedgerDatabase): AuditDao = db.auditDao()

    @Provides
    fun provideRuleDao(db: LedgerDatabase): RuleDao = db.ruleDao()

    @Provides
    fun provideReconcileDao(db: LedgerDatabase): ReconcileDao = db.reconcileDao()

    @Provides
    fun providePowerStatsDao(db: LedgerDatabase): PowerStatsDao = db.powerStatsDao()

    @Provides
    fun provideBudgetDao(db: LedgerDatabase): BudgetDao = db.budgetDao()

    @Provides
    fun provideSavingsGoalDao(db: LedgerDatabase): SavingsGoalDao = db.savingsGoalDao()

    @Provides
    fun provideEntitlementDao(db: LedgerDatabase): EntitlementDao = db.entitlementDao()
}

@Module
@InstallIn(SingletonComponent::class)
abstract class CaptureModule {
    /** OCR 是接口，默认实现走 ML Kit bundled 中文模型（完全离线） */
    @Binds
    @Singleton
    abstract fun bindOcrEngine(impl: MlKitOcrEngine): OcrEngine
}
