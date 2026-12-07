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

    fun file(context: Context): File = File(context.filesDir, FILE_NAME)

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
                            .append(" / API ").append(android.os.Build.SDK_INT).append("\n\n")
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
