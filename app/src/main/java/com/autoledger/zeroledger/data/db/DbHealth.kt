package com.autoledger.zeroledger.data.db

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.PrintWriter
import java.io.StringWriter

/**
 * 数据库健康状态。
 *
 * 背景：装机后闪退发生在「首次查询加密库」这一步，而 Debug APK 拿不到 logcat，
 * 只能靠应用自己把异常留住。
 *
 * 这里做两件事：
 *  1. 所有 Room 查询流都经过 guarded() 包裹，异常被接住并记录，不再让进程直接死掉；
 *  2. 界面可以主动 probe() 一次真实查询，把成功/失败原因直接显示出来。
 *
 * 只记录异常文本与技术信息，不涉及账目内容。
 */
object DbHealth {

    data class Issue(val stage: String, val message: String, val detail: String)

    private val _issue = MutableStateFlow<Issue?>(null)
    val issue: StateFlow<Issue?> = _issue.asStateFlow()

    private val _probeReport = MutableStateFlow<String?>(null)
    val probeReport: StateFlow<String?> = _probeReport.asStateFlow()

    fun record(stage: String, t: Throwable) {
        // 同一条异常会被多个 Flow 重复上报，避免来回刷新界面
        val message = t.toString()
        if (_issue.value?.let { it.stage == stage && it.message == message } == true) return
        val buffer = StringWriter()
        PrintWriter(buffer).use { t.printStackTrace(it) }
        _issue.value = Issue(stage = stage, message = message, detail = buffer.toString())
    }

    fun clear() {
        _issue.value = null
    }

    fun setProbeReport(text: String) {
        _probeReport.value = text
    }

    fun clearReport() {
        _probeReport.value = null
    }

    /**
     * 主动跑一次真实查询，把整条链路（加载 so → 打开加密库 → 建表 → 查询）走通。
     *
     * 分步记录，失败时能看出卡在哪一步：cipher_version 为空说明 SQLCipher 没生效，
     * 打不开说明口令/文件有问题，查询抛错说明表结构或语句有问题。
     */
    suspend fun probe(db: LedgerDatabase): String {
        val steps = StringBuilder()
        val report = withContext(Dispatchers.IO) {
            val opened = runCatching { db.openHelper.writableDatabase }
            if (opened.isFailure) {
                val t = opened.exceptionOrNull() ?: IllegalStateException("unknown")
                record("probe:open", t)
                return@withContext "打开加密库失败\n$t"
            }
            steps.append("打开加密库 OK\n")
            val writable = opened.getOrThrow()

            runCatching {
                writable.query("PRAGMA cipher_version").use { c ->
                    if (c.moveToFirst()) steps.append("cipher_version=").append(c.getString(0)).append('\n')
                }
            }.onFailure { steps.append("cipher_version 读取失败: ").append(it.message).append('\n') }

            val counted = runCatching {
                writable.query("SELECT count(*) FROM transactions").use { c ->
                    if (c.moveToFirst()) c.getLong(0) else -1L
                }
            }
            if (counted.isFailure) {
                val t = counted.exceptionOrNull() ?: IllegalStateException("unknown")
                record("probe:query", t)
                steps.append("查询失败: ").append(t).append('\n')
                return@withContext steps.toString()
            }

            steps.append("transactions 行数=").append(counted.getOrDefault(-1L)).append('\n')
            clear()
            steps.append("数据库连接正常")
            steps.toString()
        }
        setProbeReport(report)
        return report
    }
}
