package com.autoledger.zeroledger.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.autoledger.zeroledger.MainActivity
import com.autoledger.zeroledger.R
import com.autoledger.zeroledger.data.repository.LedgerRepository
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.math.BigDecimal

/** 桌面小组件：显示今日支出合计，点击一键补记 */
class TodayWidgetReceiver : AppWidgetProvider() {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface WidgetEntryPoint {
        fun repository(): LedgerRepository
    }

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val repo = runCatching {
            EntryPointAccessors.fromApplication(context, WidgetEntryPoint::class.java).repository()
        }.getOrNull() ?: return

        val (from, to) = LedgerRepository.dayRange(System.currentTimeMillis())
        CoroutineScope(Dispatchers.IO).launch {
            val sum = runCatching { repo.observeExpenseSum(from, to).first() }.getOrDefault(0L)
            ids.forEach { id ->
                val views = RemoteViews(context.packageName, R.layout.widget_today)
                val amount = BigDecimal(sum).movePointLeft(2).toPlainString()
                views.setTextViewText(R.id.widget_loading, "今日支出 ¥$amount")
                val intent = Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                    putExtra(MainActivity.EXTRA_QUICK_ADD, true)
                }
                val pending = PendingIntent.getActivity(
                    context, 0, intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                views.setOnClickPendingIntent(R.id.widget_root, pending)
                manager.updateAppWidget(id, views)
            }
        }
    }
}
