package com.autoledger.zeroledger

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.autoledger.zeroledger.workers.AuditCleanupWorker
import com.autoledger.zeroledger.workers.BudgetAlertWorker
import com.autoledger.zeroledger.workers.ReconcileWorker
import dagger.hilt.android.HiltAndroidApp
import java.util.concurrent.TimeUnit
import javax.inject.Inject

@HiltAndroidApp
class ZeroLedgerApp : Application(), Configuration.Provider {

    @Inject lateinit var workerFactory: HiltWorkerFactory

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .build()

    override fun onCreate() {
        super.onCreate()
        scheduleDailyJobs()
    }

    private fun scheduleDailyJobs() {
        // 关键：NOT_REQUIRED 等价于永不联网，避免无谓唤醒
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.NOT_REQUIRED)
            .setRequiresBatteryNotLow(true)
            .build()

        val reconcile = PeriodicWorkRequestBuilder<ReconcileWorker>(1, TimeUnit.DAYS)
            .setConstraints(constraints)
            .build()
        val cleanup = PeriodicWorkRequestBuilder<AuditCleanupWorker>(1, TimeUnit.DAYS)
            .setConstraints(constraints)
            .build()
        val budgetAlert = PeriodicWorkRequestBuilder<BudgetAlertWorker>(1, TimeUnit.DAYS)
            .setConstraints(constraints)
            .build()

        WorkManager.getInstance(this).apply {
            enqueueUniquePeriodicWork("daily_reconcile", ExistingPeriodicWorkPolicy.KEEP, reconcile)
            enqueueUniquePeriodicWork("daily_audit_cleanup", ExistingPeriodicWorkPolicy.KEEP, cleanup)
            enqueueUniquePeriodicWork("daily_budget_alert", ExistingPeriodicWorkPolicy.KEEP, budgetAlert)
        }
    }
}
