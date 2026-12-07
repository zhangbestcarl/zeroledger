package com.autoledger.zeroledger.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.autoledger.zeroledger.data.db.BudgetLimitEntity
import com.autoledger.zeroledger.data.db.LedgerDatabase
import com.autoledger.zeroledger.data.db.SavingsGoalEntity
import com.autoledger.zeroledger.data.io.BackupCrypto
import com.autoledger.zeroledger.data.io.BillImporter
import com.autoledger.zeroledger.data.io.ReconcileEngine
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
    private val repository: LedgerRepository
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

    fun importCsv(text: String, channel: String) {
        viewModelScope.launch {
            val n = importer.import(text, channel)
            _message.emit("已导入 $n 笔")
        }
    }

    fun reconcileCsv(text: String, channel: String) {
        viewModelScope.launch {
            reconciler.reconcile(text, channel)
            _message.emit("对账完成")
        }
    }

    suspend fun exportCsv(): String = crypto.exportCsv(repository.allForExport())

    /** 写出 CSV 到应用私有目录并通过 FileProvider 返回可分享 Uri */
    suspend fun exportCsvFile(context: android.content.Context): android.net.Uri {
        val text = exportCsv()
        val dir = java.io.File(context.filesDir, "exports")
        dir.mkdirs()
        val file = java.io.File(dir, "ledger_${System.currentTimeMillis()}.csv")
        file.writeText(text, Charsets.UTF_8)
        return androidx.core.content.FileProvider.getUriForFile(
            context, "${context.packageName}.fileprovider", file
        )
    }
}
