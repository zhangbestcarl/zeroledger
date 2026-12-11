package com.autoledger.zeroledger.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.autoledger.zeroledger.data.db.BudgetLimitEntity
import com.autoledger.zeroledger.data.db.LedgerDatabase
import com.autoledger.zeroledger.data.db.SavingsGoalEntity
import com.autoledger.zeroledger.data.io.BackupCrypto
import com.autoledger.zeroledger.data.io.BackupRestore
import com.autoledger.zeroledger.data.io.BillImporter
import com.autoledger.zeroledger.data.io.ReconcileEngine
import com.autoledger.zeroledger.data.io.RestoreOutcome
import com.autoledger.zeroledger.data.io.SecureBackup
import com.autoledger.zeroledger.data.repository.LedgerRepository
import com.autoledger.zeroledger.premium.PremiumManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * 历史上是高级版功能的数据模型，现在全部功能免费开放。
 * 类名保留是为了不改调用点；购买/激活/恢复入口已全部移除。
 */
@HiltViewModel
class PremiumViewModel @Inject constructor(
    private val premium: PremiumManager,
    private val db: LedgerDatabase,
    private val importer: BillImporter,
    private val reconciler: ReconcileEngine,
    private val crypto: BackupCrypto,
    private val repository: LedgerRepository,
    private val restore: BackupRestore
) : ViewModel() {

    /** 恒为 true：界面不再需要付费门禁 */
    val isPremium = premium.observePremium()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    val budgets = db.budgetDao().observeEnabled()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val goals = db.savingsGoalDao().observeActive()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val reports = db.reconcileDao().observeReports()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _message = MutableSharedFlow<String>()
    val message = _message.asSharedFlow()

    fun items(reportId: Long) = db.reconcileDao().observeItems(reportId)

    fun setBudget(period: String, year: Int, month: Int, limitCents: Long) {
        viewModelScope.launch {
            // 先按业务唯一键查已有记录，避免 unique index(period,year,month) 冲突
            val existing = db.budgetDao().find(period, year, month)
            db.budgetDao().upsert(
                (existing ?: BudgetLimitEntity(period = period, year = year, month = month, limitCents = limitCents))
                    .copy(limitCents = limitCents, enabled = true)
            )
            _message.emit("限额已保存")
        }
    }

    fun addGoal(name: String, targetCents: Long, deadline: Long?) {
        viewModelScope.launch {
            db.savingsGoalDao().upsert(
                SavingsGoalEntity(
                    name = name, targetCents = targetCents,
                    deadline = deadline, createdAt = System.currentTimeMillis()
                )
            )
            _message.emit("目标已创建")
        }
    }

    fun addSaving(goal: SavingsGoalEntity, amountCents: Long) {
        viewModelScope.launch {
            db.savingsGoalDao().upsert(goal.copy(savedCents = goal.savedCents + amountCents))
            _message.emit("已存入")
        }
    }

    fun reconcileCsv(text: String, channel: String) {
        viewModelScope.launch {
            reconciler.reconcile(text, channel)
            _message.emit("对账完成")
        }
    }

    /** 导入账单文件（CSV / XLSX）：编码嗅探与表头识别都在 BillParser 里 */
    suspend fun importFile(bytes: ByteArray, channel: String) = importer.importBytes(bytes, channel)

    /** 粘贴文本导入（无文件时的手动路径） */
    suspend fun importPasted(text: String, channel: String) = importer.importText(text, channel)

    /** 用账单文件做交叉校验 */
    suspend fun reconcileFile(bytes: ByteArray, channel: String) = reconciler.reconcileBytes(bytes, channel)

    suspend fun exportCsv(): String = crypto.exportCsv(repository.allForExport())

    /**
     * 从加密备份恢复。
     *
     * 导出是单向的会毁掉迁移闭环：debug 包每次 CI 构建签名都不同，覆盖安装会被系统拒绝，
     * 只能卸载重装，而卸载会删掉加密库。所以恢复入口是迁移的必要条件，不是附加功能。
     * 重复恢复是安全的：走与账单导入相同的指纹去重。
     */
    suspend fun restoreBackup(bytes: ByteArray, password: String): RestoreOutcome =
        restore.restore(bytes, password)

    /**
     * 导出加密备份：CSV 明文只在内存里活一瞬间，落盘的是 PBKDF2 + AES-256-GCM 容器。
     * 同时按数量上限清理历史导出，避免明文/密文文件在私有目录里越积越多。
     */
    suspend fun exportBackup(context: android.content.Context, password: String): ExportResult {
        require(SecureBackup.isValidPassword(password)) { "备份密码至少 ${SecureBackup.MIN_PASSWORD_LENGTH} 位" }
        val plain = exportCsv().toByteArray(Charsets.UTF_8)
        val sealed = try {
            SecureBackup.seal(plain, password)
        } finally {
            plain.fill(0)
        }

        val dir = exportDir(context)
        val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US)
            .format(java.util.Date())
        val file = java.io.File(dir, "zeroledger-$stamp.${SecureBackup.FILE_EXT}")
        file.writeBytes(sealed)

        val removed = pruneExports(dir, keep = MAX_KEPT_EXPORTS)
        val uri = androidx.core.content.FileProvider.getUriForFile(
            context, "${context.packageName}.fileprovider", file
        )
        return ExportResult(uri = uri, bytes = sealed.size.toLong(), pruned = removed)
    }

    /** 清空导出目录，返回删除的文件数 */
    fun clearExports(context: android.content.Context): Int {
        val dir = exportDir(context)
        val files = dir.listFiles() ?: return 0
        var n = 0
        // 顺带覆盖旧版遗留的明文 CSV
        files.filter { it.isFile }.forEach { if (it.delete()) n++ }
        return n
    }

    private fun exportDir(context: android.content.Context): java.io.File =
        java.io.File(context.filesDir, "exports").apply { mkdirs() }

    /** 只保留最近 keep 份（按修改时间），返回删除数量 */
    private fun pruneExports(dir: java.io.File, keep: Int): Int {
        val files = dir.listFiles { f -> f.isFile }?.sortedByDescending { it.lastModified() } ?: return 0
        var n = 0
        files.drop(keep).forEach { if (it.delete()) n++ }
        return n
    }

    data class ExportResult(val uri: android.net.Uri, val bytes: Long, val pruned: Int)

    private companion object {
        /** 私有目录里最多留 3 份，防止反复导出把存储吃满 */
        const val MAX_KEPT_EXPORTS = 3
    }
}
