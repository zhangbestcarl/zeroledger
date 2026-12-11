package com.autoledger.zeroledger.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.autoledger.zeroledger.data.db.DbHealth
import com.autoledger.zeroledger.data.db.TxDirection
import com.autoledger.zeroledger.data.db.TransactionEntity
import com.autoledger.zeroledger.data.parser.ScreenshotOcr
import com.autoledger.zeroledger.data.prefs.SettingsDataStore
import com.autoledger.zeroledger.data.repository.IngestResult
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
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.Calendar
import javax.inject.Inject

data class TodayState(val expenseCents: Long, val incomeCents: Long, val items: List<TransactionEntity>)

/** 分析页的一个切片：类别占比、商户排行共用 */
data class Slice(val name: String, val cents: Long)

/** 每日支出点，day 是「几号」 */
data class DayPoint(val day: Int, val cents: Long)

data class AnalyticsState(
    val year: Int = 0,
    val month: Int = 0,
    val expenseCents: Long = 0,
    val incomeCents: Long = 0,
    val txCount: Int = 0,
    val categories: List<Slice> = emptyList(),
    val daily: List<DayPoint> = emptyList(),
    val topMerchants: List<Slice> = emptyList()
) {
    val balanceCents: Long get() = incomeCents - expenseCents
    val daysInMonth: Int get() = daily.size
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class MainViewModel @Inject constructor(
    val repository: LedgerRepository,
    val settings: SettingsDataStore,
    val premium: PremiumManager,
    private val ocr: com.autoledger.zeroledger.capture.OcrEngine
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

    // ---------------- 收支分析 ----------------

    /** 0 = 本月，-1 = 上月……只允许往回看 3 年，避免误触到空区间 */
    private val monthOffset = kotlinx.coroutines.flow.MutableStateFlow(0)

    val analytics: StateFlow<AnalyticsState> = monthOffset
        .flatMapLatest { offset ->
            val start = Calendar.getInstance().apply {
                set(Calendar.DAY_OF_MONTH, 1)
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
                add(Calendar.MONTH, offset)
            }
            val from = start.timeInMillis
            val year = start.get(Calendar.YEAR)
            val month = start.get(Calendar.MONTH) + 1
            val to = Calendar.getInstance().apply {
                timeInMillis = from
                add(Calendar.MONTH, 1)
            }.timeInMillis
            repository.observeRange(from, to).map { items -> analyze(items, from, year, month) }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AnalyticsState())

    fun shiftMonth(delta: Int) {
        monthOffset.value = (monthOffset.value + delta).coerceIn(-36, 0)
    }

    /**
     * 聚合放在 ViewModel 里做，而不是新增一堆 GROUP BY：
     * 一个月通常几百行，内存聚合的耗时远低于一次 schema 变更带来的迁移风险。
     * 待确认（PENDING）不计入分析——那是还没确认的识别结果，算进去会虚增支出。
     */
    private fun analyze(items: List<TransactionEntity>, from: Long, year: Int, month: Int): AnalyticsState {
        val settled = items.filter { it.status != "PENDING" }
        val expense = settled.filter { it.direction == TxDirection.EXPENSE }
        val income = settled.filter { it.direction == TxDirection.INCOME || it.direction == TxDirection.REFUND }

        val byCategory = expense.groupBy { it.category.ifBlank { "其他" } }
            .map { (name, list) -> Slice(name, list.sumOf { it.amountCents }) }
            .sortedByDescending { it.cents }

        val daysInMonth = Calendar.getInstance().apply { timeInMillis = from }
            .getActualMaximum(Calendar.DAY_OF_MONTH)
        val perDay = LongArray(daysInMonth)
        expense.forEach { t ->
            val day = Calendar.getInstance().apply { timeInMillis = t.occurredAt }
                .get(Calendar.DAY_OF_MONTH)
            if (day in 1..daysInMonth) perDay[day - 1] += t.amountCents
        }

        val topMerchants = expense.groupBy { it.merchant.ifBlank { "未识别商户" } }
            .map { (name, list) -> Slice(name, list.sumOf { it.amountCents }) }
            .sortedByDescending { it.cents }
            .take(5)

        return AnalyticsState(
            year = year,
            month = month,
            expenseCents = expense.sumOf { it.amountCents },
            incomeCents = income.sumOf { it.amountCents },
            txCount = settled.size,
            // 类别只留前 7 个，其余并成「其他」，饼图/条形图才看得清
            categories = if (byCategory.size > 7) {
                byCategory.take(6) + Slice("其他", byCategory.drop(6).sumOf { it.cents })
            } else byCategory,
            daily = perDay.mapIndexed { index, cents -> DayPoint(index + 1, cents) },
            topMerchants = topMerchants
        )
    }

    /**
     * 截图 → 离线 OCR 文本。分享进来的图片和"从相册选一张"共用这一条。
     * 解码失败返回 null，交给界面提示，不抛异常打断收集协程。
     */
    suspend fun recognizeScreenshot(context: android.content.Context, uri: android.net.Uri): String? =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val bitmap = runCatching {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    android.graphics.BitmapFactory.decodeStream(input)
                }
            }.getOrNull() ?: return@withContext null
            try {
                ocr.recognize(bitmap)
            } catch (e: Exception) {
                null
            } finally {
                bitmap.recycle()
            }
        }

    // ---------------- 截图 → 可编辑草稿 ----------------

    /**
     * 图片 → 记账草稿。识别不出文字返回 null，由界面提示换图或手动记。
     *
     * 这里刻意**不走规则引擎**：规则引擎要求「渠道锚点 + 强金额」，而支付成功页的
     * OCR 顺序常是「¥25.00 / 支付成功」（金额在锚点之前），一旦解析失败，
     * ingest 会把文本塞进 candidates 队列——那个队列没有界面，用户看到的就是
     * 「识别出来了但补记不了」。改成给出一份可编辑草稿，识别不到金额也让用户补。
     */
    suspend fun draftFromScreenshot(
        context: android.content.Context,
        uri: android.net.Uri
    ): ScreenshotOcr.Draft? {
        val text = recognizeScreenshot(context, uri) ?: return null
        if (text.isBlank()) return null
        return ScreenshotOcr.draft(text)
    }

    /** 粘贴/分享的纯文本也能直接转草稿，给「识别不准时改用手动」留一条路 */
    fun draftFromText(text: String): ScreenshotOcr.Draft = ScreenshotOcr.draft(text)

    /**
     * 草稿确认：金额已被用户核对，直接写账，不再回头过规则引擎。
     * 复用 manualAdd 的写入路径，从而共享去重/审计，且 status 直接是 CONFIRMED。
     */
    fun confirmScreenshotDraft(
        amountCents: Long,
        merchant: String,
        direction: String,
        channel: String,
        category: String
    ) = write("screenshotAdd") {
        repository.manualAdd(amountCents, direction, merchant, channel, category)
        _message.emit("已从截图补记 1 笔")
    }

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

    /**
     * 分享/粘贴文本入库。
     *
     * 识别失败时必须**明确告诉用户**：规则引擎失败只是往 candidates 队列插一行，
     * 而那个队列在界面上不可见，用户会以为「点了没反应」。所以这里按结果回不同提示，
     * 并把「改用截图补记 / 手动记一笔」指出来。
     */
    fun parseShared(text: String) = write("parseShared") {
        val result = repository.ingest(
            com.autoledger.zeroledger.data.parser.RawCapture(
                source = com.autoledger.zeroledger.data.db.CaptureSource.MANUAL,
                channel = com.autoledger.zeroledger.data.db.TxChannel.ALIPAY,
                packageName = "",
                text = text,
                capturedAt = System.currentTimeMillis()
            )
        )
        val hint = when (result) {
            is IngestResult.Inserted ->
                if (result.status == "PENDING") "已识别，去「流水」确认这笔" else "已记账"
            is IngestResult.Merged -> "这笔账上已有，已合并"
            IngestResult.Candidate -> "没认出金额，请点「从截图识别记账」或手动记一笔"
        }
        _message.emit(hint)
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
