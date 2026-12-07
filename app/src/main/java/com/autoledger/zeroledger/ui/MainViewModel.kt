package com.autoledger.zeroledger.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.autoledger.zeroledger.data.db.DbHealth
import com.autoledger.zeroledger.data.db.TxDirection
import com.autoledger.zeroledger.data.db.TransactionEntity
import com.autoledger.zeroledger.data.prefs.SettingsDataStore
import com.autoledger.zeroledger.data.repository.LedgerRepository
import com.autoledger.zeroledger.premium.PremiumManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.Calendar
import javax.inject.Inject

data class TodayState(val expenseCents: Long, val incomeCents: Long, val items: List<TransactionEntity>)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class MainViewModel @Inject constructor(
    val repository: LedgerRepository,
    val settings: SettingsDataStore,
    val premium: PremiumManager
) : ViewModel() {

    /**
     * 今日区间流。
     *
     * 原先用 `private val (from, to) = ...` 一次性取值，有两个问题：
     *  1. Kotlin 不允许对类属性做解构声明（只能在局部作用域），会导致编译失败；
     *  2. 应用长时间驻留时"今日"统计会停留在启动那一刻的那一天，跨零点不刷新。
     * 改为发出区间后 sleep 到下个零点再重算，顺便解决跨天刷新。
     */
    private val dayRangeFlow: Flow<Pair<Long, Long>> = flow {
        while (true) {
            val now = System.currentTimeMillis()
            emit(LedgerRepository.dayRange(now))
            delay(millisUntilNextLocalDay(now))
        }
    }

    val today: StateFlow<TodayState> = dayRangeFlow
        .flatMapLatest { range ->
            combine(
                repository.observeExpenseSum(range.first, range.second),
                repository.observeIncomeSum(range.first, range.second),
                repository.observeRange(range.first, range.second)
            ) { expense, income, items -> TodayState(expense, income, items) }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), TodayState(0, 0, emptyList()))

    val pending = repository.observePending()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val pendingCount = repository.observePendingCount()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    val appSettings = settings.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), com.autoledger.zeroledger.data.prefs.AppSettings())

    val isPremium = premium.observePremium()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    /** 数据库异常现场，界面据此显示提示而不是直接闪退 */
    val dbIssue = DbHealth.issue
    val probeReport = DbHealth.probeReport

    fun probeDatabase() {
        viewModelScope.launch { DbHealth.probe(repository.rawDatabase()) }
    }

    fun dismissDbIssue() {
        DbHealth.clearReport()
        DbHealth.clear()
    }

    val powerStats = repository.observePower()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _message = MutableSharedFlow<String>()
    val message = _message.asSharedFlow()

    /**
     * 写操作统一入口。
     *
     * 读路径已经被仓储的 guarded() 兜住，但写路径（插入/更新/删除）同样是
     * 「首次打开数据库」的触发点：数据库打不开时这里的异常会顺着 viewModelScope
     * 直接让进程退出。写失败应该是"提示一下 + 记录原因"，不是闪退。
     */
    private fun write(tag: String, block: suspend () -> Unit) {
        viewModelScope.launch {
            runCatching { block() }.onFailure { DbHealth.record("write:$tag", it) }
        }
    }

    fun manualAdd(amountCents: Long, merchant: String, direction: String, channel: String, category: String) =
        write("manualAdd") {
            repository.manualAdd(amountCents, direction, merchant, channel, category)
            _message.emit("已记账")
        }

    fun confirm(id: Long) = write("confirm") { repository.confirmPending(id) }

    fun updateCategory(t: TransactionEntity, category: String) = write("updateCategory") {
        repository.updateTxn(t.copy(category = category, categorySource = "USER"))
    }

    /** 编辑对话框保存：金额等字段由 UI 侧改好后整体提交，走仓储的 UPDATE 审计 */
    fun updateTxn(t: TransactionEntity) = write("updateTxn") { repository.updateTxn(t) }

    fun delete(t: TransactionEntity) = write("delete") { repository.deleteTxn(t) }

    suspend fun search(q: String) = repository.search(q)

    fun parseShared(text: String) = write("parseShared") {
        repository.ingest(
            com.autoledger.zeroledger.data.parser.RawCapture(
                source = com.autoledger.zeroledger.data.db.CaptureSource.MANUAL,
                channel = com.autoledger.zeroledger.data.db.TxChannel.ALIPAY,
                packageName = "",
                text = text,
                capturedAt = System.currentTimeMillis()
            )
        )
        _message.emit("已尝试解析分享内容")
    }

    fun setPrivacyAccepted(v: Boolean) {
        viewModelScope.launch { settings.setPrivacyAccepted(v) }
    }

    fun setNotificationEnabled(v: Boolean) {
        viewModelScope.launch { settings.setNotificationEnabled(v) }
    }

    fun setAccessibilityEnabled(v: Boolean) {
        viewModelScope.launch { settings.setAccessibilityEnabled(v) }
    }

    fun setOcrEnabled(v: Boolean) {
        viewModelScope.launch { settings.setOcrEnabled(v) }
    }

    fun setBudgetAlertEnabled(v: Boolean) {
        viewModelScope.launch { settings.setBudgetAlertEnabled(v) }
    }

    fun destroyAll() = write("destroyAll") { repository.destroyAll() }

    companion object {
        const val EXPENSE = TxDirection.EXPENSE
        const val INCOME = TxDirection.INCOME

        /** 距离下一个本地零点还有多少毫秒，最少 1 秒，避免 delay(0) 空转。 */
        private fun millisUntilNextLocalDay(now: Long): Long {
            val cal = Calendar.getInstance()
            cal.timeInMillis = now
            cal.add(Calendar.DAY_OF_MONTH, 1)
            cal.set(Calendar.HOUR_OF_DAY, 0)
            cal.set(Calendar.MINUTE, 0)
            cal.set(Calendar.SECOND, 0)
            cal.set(Calendar.MILLISECOND, 0)
            return (cal.timeInMillis - now).coerceAtLeast(1_000L)
        }
    }
}
