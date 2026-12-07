package com.autoledger.zeroledger.capture

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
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
 * 通道2：无障碍节点树。只读，绝不注入点击/手势。
 * 三步过滤：包名白名单 → 事件文本关键词快筛 → 才遍历节点树。
 */
@AndroidEntryPoint
class LedgerAccessibilityService : AccessibilityService() {

    @Inject lateinit var repository: LedgerRepository
    @Inject lateinit var ruleEngine: RuleEngine
    @Inject lateinit var ocrEngine: OcrEngine

    private val scope = CoroutineScope(Dispatchers.Default)

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val e = event ?: return
        val pkg = e.packageName?.toString() ?: return

        // ① 包名白名单过滤
        if (pkg !in LedgerNotificationListenerService.WHITELIST) return

        // ② 事件文本关键词快筛
        val eventText = buildString {
            e.text?.forEach { append(it).append(' ') }
            e.contentDescription?.let { append(it).append(' ') }
        }
        if (!ruleEngine.quickScreen(eventText)) return

        val root = rootInActiveWindow ?: return
        val sb = StringBuilder()
        val started = SystemClock.elapsedRealtime()
        traverse(root, 0, sb)
        val nodeText = sb.toString().trim().ifBlank { eventText.trim() }
        if (nodeText.isEmpty()) return
        Log.d("A11yCapture", "traverse cost=${SystemClock.elapsedRealtime() - started}ms")

        // ③ 节点文本中没有金额时才启用 OCR，且只识别一次
        val needOcr = !containsAmountHint(nodeText) && Build.VERSION.SDK_INT >= 34
        val screenshot: Bitmap? = if (needOcr) {
            try {
                // FLAG_SECURE 窗口会返回 null 或抛异常，下面显式降级
                takeScreenshot()
            } catch (ex: Exception) {
                Log.w("A11yCapture", "takeScreenshot failed (FLAG_SECURE?): ${ex.message}")
                null
            }
        } else null

        val capturedAt = e.eventTime
        val sourcePkg = pkg
        val channel = LedgerNotificationListenerService.channelFor(pkg)

        scope.launch {
            var finalText = nodeText
            if (screenshot != null) {
                runCatching { ocrEngine.recognize(screenshot) }
                    .onSuccess { ocrText -> finalText = "$nodeText $ocrText" }
                    .onFailure { ex -> Log.w("A11yCapture", "OCR failed: ${ex.message}") }
                screenshot.recycle()
                repository.recordOcrCall()
            }
            // 截图失败时 finalText 只有节点文本，解析引擎拿不到金额 →
            // 自动落 candidate 队列并进入待确认，绝不猜测金额。
            repository.ingest(
                RawCapture(
                    source = CaptureSource.ACCESSIBILITY,
                    channel = channel,
                    packageName = sourcePkg,
                    text = finalText,
                    capturedAt = capturedAt
                )
            )
        }
    }

    override fun onInterrupt() {
        // 无需中断处理：本服务不做任何持续性操作
    }

    /** 深度上限 30，只取 text 与 contentDescription，不做 OCR */
    private fun traverse(node: AccessibilityNodeInfo?, depth: Int, sb: StringBuilder) {
        if (node == null || depth > 30) return
        node.text?.let { sb.append(it).append(' ') }
        node.contentDescription?.let { sb.append(it).append(' ') }
        val count = node.childCount
        for (i in 0 until count) {
            traverse(node.getChild(i), depth + 1, sb)
        }
    }

    private fun containsAmountHint(text: String): Boolean =
        text.contains("¥") || text.contains("￥") || text.contains("元") ||
            text.contains("CNY", ignoreCase = true) || text.contains("RMB", ignoreCase = true) ||
            Regex("\\d+\\.\\d{2}").containsMatchIn(text)
}
