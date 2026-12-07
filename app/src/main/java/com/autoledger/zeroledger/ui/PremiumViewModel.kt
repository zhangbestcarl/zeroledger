package com.autoledger.zeroledger.ui

import android.app.Activity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.autoledger.zeroledger.data.db.BudgetDao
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

@HiltViewModel
class PremiumViewModel @Inject constructor(
    private val premium: PremiumManager,
    private val db: LedgerDatabase,
    private val importer: BillImporter,
    private val reconciler: ReconcileEngine,
    private val crypto: BackupCrypto,
    private val repository: LedgerRepository
) : ViewModel() {

    val isPremium = premium.observePremium()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val budgets = db.budgetDao().observeEnabled()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val goals = db.savingsGoalDao().observeActive()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val reports = db.reconcileDao().observeReports()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _message = MutableSharedFlow<String>()
    val message = _message.asSharedFlow()

    /** 某次对账报告的差异明细 */
    fun items(reportId: Long) = db.reconcileDao().observeItems(reportId)

    fun purchaseUiKind() = premium.purchaseUiKind()

    fun purchase(activity: Activity) {
        viewModelScope.launch {
            val result = premium.launchPurchase(activity)
            _message.emit(if (result.getOrDefault(false)) "购买已发起，请完成支付" else "暂时无法发起购买")
        }
    }

    fun activate(code: String) {
        viewModelScope.launch {
            val ok = premium.activateWithCode(code).getOrDefault(false)
            _message.emit(if (ok) "高级版已激活" else "授权码无效或服务不可用")
        }
    }

    fun restore() {
        viewModelScope.launch {
            _message.emit(if (premium.restore()) "已恢复购买" else "未找到已购买记录")
        }
    }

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
