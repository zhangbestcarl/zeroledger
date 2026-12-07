package com.autoledger.zeroledger.workers

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.autoledger.zeroledger.data.db.LedgerDatabase
import com.autoledger.zeroledger.data.repository.LedgerRepository
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.flow.first
import java.math.BigDecimal
import java.util.Calendar

/** 每日对账：重扫 candidate 队列。不联网、要求电量充足 */
@HiltWorker
class ReconcileWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val repository: LedgerRepository
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = try {
        repository.reprocessCandidates()
        Result.success()
    } catch (e: Exception) {
        Result.retry()
    }
}

/** 高级版：每日检查支出限额，超阈值发本地通知（不联网） */
@HiltWorker
class BudgetAlertWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val db: LedgerDatabase
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = try {
        val cal = Calendar.getInstance()
        val year = cal.get(Calendar.YEAR)
        val month = cal.get(Calendar.MONTH) + 1
        db.budgetDao().observeEnabled().first().forEach { budget ->
            val (from, to) = if (budget.period == "MONTHLY") {
                val start = Calendar.getInstance().apply {
                    set(year, month - 1, 1, 0, 0, 0); set(Calendar.MILLISECOND, 0)
                }.timeInMillis
                val end = Calendar.getInstance().apply {
                    set(year, month, 1, 0, 0, 0); set(Calendar.MILLISECOND, 0)
                }.timeInMillis
                start to end
            } else {
                val start = Calendar.getInstance().apply {
                    set(year, 0, 1, 0, 0, 0); set(Calendar.MILLISECOND, 0)
                }.timeInMillis
                val end = Calendar.getInstance().apply {
                    set(year + 1, 0, 1, 0, 0, 0); set(Calendar.MILLISECOND, 0)
                }.timeInMillis
                start to end
            }
            val spent = db.transactionDao().observeExpenseSum(from, to).first()
            val threshold = (budget.limitCents * budget.alertThreshold).toLong()
            if (spent >= threshold) {
                notify("支出提醒", "${if (budget.period == "MONTHLY") "本月" else "本年"}已支出 ¥${
                    BigDecimal(spent).movePointLeft(2).toPlainString()
                }，已达限额 ${(budget.alertThreshold * 100).toInt()}%")
            }
        }
        Result.success()
    } catch (e: Exception) {
        Result.retry()
    }

    private fun notify(title: String, body: String) {
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channelId = "budget_alert"
        manager.createNotificationChannel(
            NotificationChannel(channelId, "支出提醒", NotificationManager.IMPORTANCE_LOW)
        )
        manager.notify(
            channelId.hashCode(),
            NotificationCompat.Builder(applicationContext, channelId)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(title)
                .setContentText(body)
                .setAutoCancel(true)
                .build()
        )
    }
}

/** 审计日志原始文本 30 天后清空，行保留 */
@HiltWorker
class AuditCleanupWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val db: LedgerDatabase
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = try {
        val before = System.currentTimeMillis() - 30L * 24 * 3600 * 1000
        db.auditDao().expireRawText(before)
        db.candidateDao().purgeResolved(before)
        Result.success()
    } catch (e: Exception) {
        Result.retry()
    }
}
