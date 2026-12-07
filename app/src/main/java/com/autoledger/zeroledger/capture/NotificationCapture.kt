package com.autoledger.zeroledger.capture

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.autoledger.zeroledger.data.db.CaptureSource
import com.autoledger.zeroledger.data.db.TxChannel
import com.autoledger.zeroledger.data.parser.RawCapture
import com.autoledger.zeroledger.data.parser.RuleEngine
import com.autoledger.zeroledger.data.repository.LedgerRepository
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * 通道1：通知监听。功耗最低的主路径。
 * 第一步必须做包名白名单过滤，不在白名单立即 return，不做任何节点解析。
 */
@AndroidEntryPoint
class LedgerNotificationListenerService : NotificationListenerService() {

    @Inject lateinit var repository: LedgerRepository
    @Inject lateinit var ruleEngine: RuleEngine

    private val scope = CoroutineScope(Dispatchers.Default)

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val notification = sbn ?: return
        val pkg = notification.packageName

        // ① 包名白名单前置过滤 —— 保证低功耗的关键
        if (pkg !in WHITELIST) return

        val extras = notification.notification.extras ?: return
        val text = listOf(
            Notification.EXTRA_TEXT,
            Notification.EXTRA_TITLE,
            Notification.EXTRA_TICKER
        ).mapNotNull { key -> extras.getCharSequence(key)?.toString() }
            .filter { it.isNotBlank() }
            .joinToString(" ")

        if (text.isBlank()) return
        // ② 关键词快筛，避免把无关通知入库
        if (!ruleEngine.quickScreen(text)) return

        val channel = channelFor(pkg)
        scope.launch {
            runCatching {
                repository.ingest(
                    RawCapture(
                        source = CaptureSource.NOTIFICATION,
                        channel = channel,
                        packageName = pkg,
                        text = text,
                        capturedAt = notification.postTime
                    )
                )
            }
        }
    }

    companion object {
        val WHITELIST = setOf(
            "com.eg.android.AlipayGphone",
            "com.tencent.mm",
            "com.unionpay",
            "com.android.mms",
            "com.google.android.apps.messaging",
            "com.chinamobile.mcloud"
        )

        fun channelFor(pkg: String): String = when (pkg) {
            "com.eg.android.AlipayGphone" -> TxChannel.ALIPAY
            "com.tencent.mm" -> TxChannel.WECHAT
            "com.unionpay" -> TxChannel.UNIONPAY
            else -> TxChannel.BANK
        }
    }
}
