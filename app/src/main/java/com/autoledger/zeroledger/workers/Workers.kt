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
import java.math.RoundingMode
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

/** 每日检查支出限额，超阈值发本地通知（不联网，功能免费） */
@HiltWorker
class BudgetAlertWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val db: LedgerDatabase
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = try {
        val prefs = applicationContext.getSharedPreferences("budget_alert", Context.MODE_PRIVATE)
        db.budgetDao().observeEnabled().first().forEach { budget ->
            // 用预算行自身的 year/month 计算区间：预算表里可能同时存着多个月份的行，
            // 若统一按"当前月"算，会把别的月份的额度也算到本月头上。
            val (from, to) = rangeOf(budget.period, budget.year, budget.month)
            val spent = db.transactionDao().observeExpenseSum(from, to).first()

            // 金额一律走 BigDecimal，避免 Long * Float 丢精度（限额可能上万，float 只有 24 位有效位）
            val thresholdCents = BigDecimal.valueOf(budget.limitCents)
                .multiply(BigDecimal.valueOf(budget.alertThreshold.toDouble()))
                .setScale(0, RoundingMode.HALF_UP)
                .toLong()
            if (spent < thresholdCents) return@forEach

            // 同一预算同一周期只提醒一次，否则每日巡检会天天弹
            val dedupeKey = "notified_${budget.id}_${budget.year}_${budget.month}"
            if (prefs.getBoolean(dedupeKey, false)) return@forEach
            prefs.edit().putBoolean(dedupeKey, true).apply()

            val pct = BigDecimal.valueOf(budget.alertThreshold.toDouble())
                .multiply(BigDecimal.valueOf(100))
                .setScale(0, RoundingMode.HALF_UP)
                .toPlainString()
            notify(
                id = budget.id.toInt(),
                title = "支出提醒",
                body = "${if (budget.period == "MONTHLY") "本月" else "本年"}已支出 ¥${
                    BigDecimal(spent).movePointLeft(2).toPlainString()
                }，已达限额 $pct%"
            )
        }
        Result.success()
    } catch (e: Exception) {
        Result.retry()
    }

    /** 按预算周期取 [start, end) 区间；月预算用自然月，年预算用自然年。 */
    private fun rangeOf(period: String, year: Int, month: Int): Pair<Long, Long> {
        val monthly = period == "MONTHLY"
        val start = Calendar.getInstance().apply {
            clear()
            if (monthly) set(year, month - 1, 1, 0, 0, 0) else set(year, Calendar.JANUARY, 1, 0, 0, 0)
        }
        val end = Calendar.getInstance().apply {
            clear()
            timeInMillis = start.timeInMillis
        }
        if (monthly) end.add(Calendar.MONTH, 1) else end.add(Calendar.YEAR, 1)
        return start.timeInMillis to end.timeInMillis
    }

    private fun notify(id: Int, title: String, body: String) {
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channelId = "budget_alert"
        manager.createNotificationChannel(
            NotificationChannel(channelId, "支出提醒", NotificationManager.IMPORTANCE_DEFAULT)
        )
        manager.notify(
            id,
            NotificationCompat.Builder(applicationContext, channelId)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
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
