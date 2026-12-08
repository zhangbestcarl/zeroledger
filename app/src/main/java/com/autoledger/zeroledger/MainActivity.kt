package com.autoledger.zeroledger

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.autoledger.zeroledger.ui.AppNavigation
import com.autoledger.zeroledger.ui.CrashReportScreen
import com.autoledger.zeroledger.ui.theme.ZeroLedgerTheme
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.MutableStateFlow

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    /**
     * 冷启动 / 热启动共用的启动请求。
     *
     * 原先只在 onCreate 里读一次 intent，带来两个问题：
     *  - App 已在前台时再次从别的应用分享文本，走 onNewIntent，界面毫无反应；
     *  - 磁贴与桌面小组件塞的 open_quick_add 没人消费，点进来不会弹快速记账。
     * 统一收敛成 StateFlow，onNewIntent 也写入，Compose 侧按 requestId 响应。
     */
    private val launchRequest = MutableStateFlow(LaunchRequest())

    data class LaunchRequest(
        /** 每次新请求取一个不同的 id，用于让 Compose 侧区分"同一个值"和"又发生了一次" */
        val id: Long = 0L,
        val shareText: String? = null,
        /** 其他应用分享进来的截图；OCR 在界面层做，这里只传 Uri */
        val imageUri: String? = null,
        val quickAdd: Boolean = false
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashLog.stage(this, "activity.onCreate")
        launchRequest.value = parse(intent)
        setContent {
            ZeroLedgerTheme {
                // 组合成功即视为启动成功；原生崩溃不会留下 Java 堆栈，
                // 只能靠"上一次有没有走到这里"来判断
                LaunchedEffect(Unit) { CrashLog.stage(this@MainActivity, CrashLog.READY_MARK) }
                // 有上次崩溃记录就先只显示崩溃页：它不创建 ViewModel、不打开数据库，
                // 所以即使主界面必崩，这一页也能稳定显示出来给人截图。
                var crashText by remember {
                    mutableStateOf(
                        CrashLog.read(this@MainActivity)
                            ?: CrashLog.abnormalTrail?.let { trail ->
                                "上次启动没有走到界面，且没有 Java 异常堆栈——\n" +
                                    "通常是原生库崩溃或进程被系统杀掉。\n\n--- 启动轨迹 ---\n" + trail
                            }
                    )
                }
                val pendingCrash = crashText
                if (pendingCrash != null) {
                    CrashReportScreen(
                        text = pendingCrash,
                        onDismiss = {
                            CrashLog.clear(this@MainActivity)
                            crashText = null
                        }
                    )
                } else {
                    val request by launchRequest.collectAsState()
                    AppNavigation(
                        initialShareText = request.shareText,
                        initialQuickAdd = request.quickAdd,
                        initialImageUri = request.imageUri,
                        requestId = request.id
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // 让 getIntent() 反映最新一次，避免 Activity 重建后又拿到旧的分享文本
        setIntent(intent)
        launchRequest.value = parse(intent)
    }

    private fun parse(intent: Intent?): LaunchRequest {
        if (intent == null) return LaunchRequest()
        var shared: String? = null
        var image: String? = null
        if (Intent.ACTION_SEND == intent.action) {
            shared = intent.getStringExtra(Intent.EXTRA_TEXT)
            // 支付成功页分享进来的是图片而不是文本：manifest 声明了 image/*，
            // 但原来只读 EXTRA_TEXT，所以分享截图进 App 毫无反应。
            val stream = runCatching {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra<android.net.Uri>(Intent.EXTRA_STREAM)
            }.getOrNull()
            if (shared.isNullOrBlank() && stream != null) {
                image = stream.toString()
            }
        }
        val quickAdd = intent.getBooleanExtra(EXTRA_QUICK_ADD, false)
        val hasRequest = !shared.isNullOrBlank() || !image.isNullOrBlank() || quickAdd
        return LaunchRequest(
            id = if (hasRequest) System.nanoTime() else 0L,
            shareText = shared,
            imageUri = image,
            quickAdd = quickAdd
        )
    }

    companion object {
        const val EXTRA_QUICK_ADD = "open_quick_add"
    }
}
