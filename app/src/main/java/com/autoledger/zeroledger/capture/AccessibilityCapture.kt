package com.autoledger.zeroledger.capture

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.core.content.ContextCompat
import com.autoledger.zeroledger.data.db.CaptureSource
import com.autoledger.zeroledger.data.db.DbHealth
import com.autoledger.zeroledger.data.db.TxChannel
import com.autoledger.zeroledger.data.parser.RawCapture
import com.autoledger.zeroledger.data.parser.RuleEngine
import com.autoledger.zeroledger.data.repository.LedgerRepository
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import javax.inject.Inject
import kotlin.coroutines.resume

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
        val needOcr = !containsAmountHint(nodeText) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
        val capturedAt = e.eventTime
        val sourcePkg = pkg
        val channel = LedgerNotificationListenerService.channelFor(pkg)

        scope.launch {
            // 采集链路同样会把异常送进数据库层：数据库不可用时不能让无障碍服务
            // 连带把整个进程带走（否则用户看到的是"开了无障碍就闪退"）
            runCatching {
                val screenshot: Bitmap? = if (needOcr) captureScreenshot() else null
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
            }.onFailure { ex ->
                Log.w("A11yCapture", "ingest failed: ${ex}")
                DbHealth.record("a11y:ingest", ex)
            }
        }
    }

    /**
     * API 30+ 只有回调式的 takeScreenshot(displayId, executor, callback)，没有无参重载。
     * FLAG_SECURE 窗口会走到 onFailure，统一降级成 null，由上层落 candidate 队列。
     * 硬件 Buffer 包出来的 Bitmap 是 HARDWARE 配置，ML Kit 不吃，先复制成 ARGB_8888 再释放。
     */
    private suspend fun captureScreenshot(): Bitmap? = suspendCancellableCoroutine { cont ->
        try {
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                ContextCompat.getMainExecutor(this@LedgerAccessibilityService),
                object : AccessibilityService.TakeScreenshotCallback {
                    override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                        val buffer = result.hardwareBuffer
                        val bitmap = try {
                            // 包出来的 Bitmap 是 HARDWARE 配置，ML Kit 不接受，复制成 ARGB_8888
                            Bitmap.wrapHardwareBuffer(buffer, result.colorSpace)
                                ?.copy(Bitmap.Config.ARGB_8888, false)
                        } catch (ex: Exception) {
                            Log.w("A11yCapture", "wrapHardwareBuffer failed: ${ex.message}")
                            null
                        } finally {
                            buffer.close()
                        }
                        if (cont.isActive) cont.resume(bitmap)
                    }

                    override fun onFailure(errorCode: Int) {
                        Log.w("A11yCapture", "takeScreenshot onFailure errorCode=$errorCode")
                        if (cont.isActive) cont.resume(null)
                    }
                }
            )
        } catch (ex: Exception) {
            // 未授予截图能力 / 系统版本不支持时可能直接抛异常
            Log.w("A11yCapture", "takeScreenshot threw: ${ex.message}")
            if (cont.isActive) cont.resume(null)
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
