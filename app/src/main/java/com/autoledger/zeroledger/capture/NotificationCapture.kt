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

        val inner = notification.notification
        val extras = inner.extras ?: return
        // 只取公开 SDK 里可见的 key；tickerText 是 Notification 的字段而不是 extra，
        // EXTRA_TICKER_TEXT 在公开 stub 里不可见，直接读字段更稳
        val text = listOf(
            Notification.EXTRA_TITLE,
            Notification.EXTRA_TEXT,
            Notification.EXTRA_SUB_TEXT,
            Notification.EXTRA_BIG_TEXT
        ).mapNotNull { key -> extras.getCharSequence(key)?.toString() }
            .plus(inner.tickerText?.toString() ?: "")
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
        /** 支付渠道 + 短信应用 + 主流银行 App。新增白名单需同步 accessibility_service_config.xml 与 rules.json */
        val PAY_PACKAGES = setOf(
            "com.eg.android.AlipayGphone",   // 支付宝
            "com.tencent.mm",                 // 微信
            "com.unionpay"                    // 云闪付
        )

        val SMS_PACKAGES = setOf(
            "com.android.mms",
            "com.google.android.apps.messaging",
            "com.chinamobile.mcloud"          // 移动和彩云短信备份
        )

        val BANK_PACKAGES = setOf(
            "com.icbc",                       // 工商银行
            "com.chinamworld.main",           // 建设银行
            "com.android.bankabc",            // 农业银行
            "com.chinamworld.bocmbci",        // 中国银行
            "cmb.pb",                         // 招商银行
            "com.bankcomm.Bankcomm",          // 交通银行
            "com.yitong.mbank.psbc",          // 邮储银行
            "com.cmbchina.ccd.pluto.cmbActivity" // 招商信用卡
        )

        val WHITELIST: Set<String> = PAY_PACKAGES + SMS_PACKAGES + BANK_PACKAGES

        fun channelFor(pkg: String): String = when (pkg) {
            "com.eg.android.AlipayGphone" -> TxChannel.ALIPAY
            "com.tencent.mm" -> TxChannel.WECHAT
            "com.unionpay" -> TxChannel.UNIONPAY
            else -> TxChannel.BANK
        }
    }
}
