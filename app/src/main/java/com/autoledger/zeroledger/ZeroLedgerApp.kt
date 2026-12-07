package com.autoledger.zeroledger

import android.app.Application
import android.util.Log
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
        get() {
            val builder = Configuration.Builder().setMinimumLoggingLevel(Log.INFO)
            // 这个 getter 可能在 Hilt 注入完成之前就被访问（例如默认初始化器仍然生效、
            // 或某个依赖在建图早期触发 WorkManager）。lateinit 字段此时还没赋值，
            // 直接读会抛 UninitializedPropertyAccessException 把整个进程启动打断，
            // 所以必须判一下 isInitialized。
            if (this::workerFactory.isInitialized) {
                builder.setWorkerFactory(workerFactory)
            } else {
                Log.w(TAG, "workManagerConfiguration 早于 Hilt 注入被访问，本次跳过自定义 WorkerFactory")
            }
            return builder.build()
        }

    override fun onCreate() {
        super.onCreate()
        // 先装崩溃落盘，后面任何异常都能在下次启动时看到堆栈
        CrashLog.install(this)
        // 每轮冷启动重置轨迹；原生崩溃不留 Java 堆栈，只能靠这些标记反推死在哪个阶段
        CrashLog.beginBoot(this)
        CrashLog.stage(this, "app.onCreate")
        // manifest 里已移除默认的 WorkManagerInitializer（它只会用默认配置初始化，
        // 不带 HiltWorkerFactory，@HiltWorker 的 Worker 到运行时会创建失败），
        // 因此这里必须自己初始化一次，且要早于任何 getInstance 调用。
        runCatching { WorkManager.initialize(this, workManagerConfiguration) }
            .onFailure { Log.w(TAG, "WorkManager initialize failed: ${it.message}", it) }
        CrashLog.stage(this, "app.workManager")
        // 排程失败不能拖垮启动
        runCatching { scheduleDailyJobs() }
            .onFailure { Log.w(TAG, "scheduleDailyJobs failed: ${it.message}", it) }
        CrashLog.stage(this, "app.scheduled")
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

    private companion object {
        const val TAG = "ZeroLedgerApp"
    }
}
