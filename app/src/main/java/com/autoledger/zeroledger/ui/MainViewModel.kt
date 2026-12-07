package com.autoledger.zeroledger.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.autoledger.zeroledger.data.db.TxDirection
import com.autoledger.zeroledger.data.db.TransactionEntity
import com.autoledger.zeroledger.data.prefs.SettingsDataStore
import com.autoledger.zeroledger.data.repository.LedgerRepository
import com.autoledger.zeroledger.premium.PremiumManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class TodayState(val expenseCents: Long, val incomeCents: Long, val items: List<TransactionEntity>)

@HiltViewModel
class MainViewModel @Inject constructor(
    val repository: LedgerRepository,
    val settings: SettingsDataStore,
    val premium: PremiumManager
) : ViewModel() {

    private val (from, to) = LedgerRepository.dayRange(System.currentTimeMillis())

    val today = combine(
        repository.observeExpenseSum(from, to),
        repository.observeIncomeSum(from, to),
        repository.observeRange(from, to)
    ) { expense, income, items -> TodayState(expense, income, items) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), TodayState(0, 0, emptyList()))

    val pending = repository.observePending()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val pendingCount = repository.observePendingCount()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    val appSettings = settings.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), com.autoledger.zeroledger.data.prefs.AppSettings())

    val isPremium = premium.observePremium()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val powerStats = repository.observePower()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _message = MutableSharedFlow<String>()
    val message = _message.asSharedFlow()

    fun manualAdd(amountCents: Long, merchant: String, direction: String, channel: String, category: String) {
        viewModelScope.launch {
            repository.manualAdd(amountCents, direction, merchant, channel, category)
            _message.emit("已记账")
        }
    }

    fun confirm(id: Long) {
        viewModelScope.launch { repository.confirmPending(id) }
    }

    fun updateCategory(t: TransactionEntity, category: String) {
        viewModelScope.launch { repository.updateTxn(t.copy(category = category, categorySource = "USER")) }
    }

    fun delete(t: TransactionEntity) {
        viewModelScope.launch { repository.deleteTxn(t) }
    }

    suspend fun search(q: String) = repository.search(q)

    fun parseShared(text: String) {
        viewModelScope.launch {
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

    fun destroyAll() {
        viewModelScope.launch { repository.destroyAll() }
    }

    companion object {
        const val EXPENSE = TxDirection.EXPENSE
        const val INCOME = TxDirection.INCOME
    }
}
