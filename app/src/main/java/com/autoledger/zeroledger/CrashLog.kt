package com.autoledger.zeroledger

import android.content.Context
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter

/**
 * 崩溃兜底：把未捕获异常的完整堆栈落到 filesDir/crash_last.txt。
 *
 * 手机端闪退过去只能靠 adb logcat 才能定位，普通用户拿不到；
 * 落盘后下次启动由界面读出来展示，一次装机就能把问题带回来。
 * 只记录堆栈，不采集任何业务数据。
 */
object CrashLog {

    private const val FILE_NAME = "crash_last.txt"
    private const val TRACE_NAME = "boot_trace.txt"

    /** 界面首帧渲染完成才算这一次启动成功；缺了这个标记就认定上次异常结束 */
    const val READY_MARK = "app.ui_ready"

    fun file(context: Context): File = File(context.filesDir, FILE_NAME)

    private fun traceFile(context: Context): File = File(context.filesDir, TRACE_NAME)

    /**
     * 记录启动阶段。
     *
     * Java 层崩溃能被下面的 UncaughtExceptionHandler 抓到，但原生崩溃（libsqlcipher、
     * libmlkit 之类）不会走 Java 异常，进程直接 SIGSEGV 消失，什么也留不下。
     * 于是每过一个关键节点就打一个标记，下次启动时就能看出"上次死在哪一步"。
     */
    fun stage(context: Context, name: String) {
        runCatching {
            traceFile(context).appendText("${System.currentTimeMillis()} $name\n")
        }
    }

    fun trace(context: Context): String =
        runCatching { traceFile(context).takeIf { it.exists() }?.readText() ?: "" }.getOrDefault("")

    /**
     * 上一条启动轨迹如果没走到 ready 标记，说明上次是异常结束
     * （进程被杀、原生崩溃、或整机 OOM），把轨迹留下来给界面展示。
     */
    @Volatile
    var abnormalTrail: String? = null
        private set

    fun beginBoot(context: Context) {
        val previous = trace(context)
        // 上一轮没有 ready 标记才算异常；不保留超过一天前的旧轨迹，避免误报
        abnormalTrail = if (previous.isNotBlank() &&
            !previous.contains(READY_MARK) &&
            System.currentTimeMillis() - firstTimestamp(previous) < 24 * 3600 * 1000L
        ) previous else null
        runCatching { traceFile(context).writeText("") }
    }

    private fun firstTimestamp(trace: String): Long =
        trace.lineSequence().firstOrNull()?.substringBefore(' ')?.toLongOrNull() ?: 0L

    fun install(context: Context) {
        val appContext = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                val buffer = StringWriter()
                PrintWriter(buffer).use { error.printStackTrace(it) }
                file(appContext).writeText(
                    buildString {
                        append("time=").append(System.currentTimeMillis()).append('\n')
                        append("thread=").append(thread.name).append('\n')
                        append("device=").append(android.os.Build.MODEL)
                            .append(" / API ").append(android.os.Build.VERSION.SDK_INT).append("\n\n")
                        append("--- 启动轨迹 ---\n")
                        append(trace(appContext))
                        append("\n--- 异常 ---\n")
                        append(buffer.toString())
                    }
                )
            }
            // 仍然交给系统处理，不要吞掉崩溃让进程处于半死状态
            previous?.uncaughtException(thread, error)
        }
    }

    fun read(context: Context): String? =
        runCatching { file(context).takeIf { it.exists() }?.readText() }.getOrNull()

    fun clear(context: Context) {
        runCatching { file(context).delete() }
    }
}
