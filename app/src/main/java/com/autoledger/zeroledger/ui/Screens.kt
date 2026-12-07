package com.autoledger.zeroledger.ui

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.autoledger.zeroledger.data.db.DbHealth
import com.autoledger.zeroledger.data.db.TransactionEntity
import com.autoledger.zeroledger.data.db.TxChannel
import java.math.BigDecimal
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private fun centsLabel(cents: Long): String = BigDecimal(cents).movePointLeft(2).toPlainString()
private fun timeLabel(ts: Long): String =
    SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(Date(ts))

/** 快速记账与编辑共用的类别集合，与 rules.json 里的常用类别对齐 */
private val QUICK_CATEGORIES = listOf("餐饮", "交通", "购物", "娱乐", "居家", "医疗", "转账", "其他")

/** 用户输入的「元」文本转「分」，非法或非正数返回 0 */
private fun yuanToCents(text: String): Long = runCatching {
    BigDecimal(text.trim()).movePointRight(2).longValueExact()
}.getOrDefault(0L)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppNavigation(
    initialShareText: String? = null,
    initialQuickAdd: Boolean = false,
    requestId: Long = 0L
) {
    val vm: MainViewModel = hiltViewModel()
    var tab by remember { mutableStateOf(0) }
    val context = LocalContext.current
    var shareText by remember { mutableStateOf<String?>(null) }
    // 每次磁贴/小组件触发快速记账就 +1，TodayScreen 以它为 key 打开对话框
    var quickAddKey by remember { mutableIntStateOf(0) }
    val appSettings by vm.appSettings.collectAsState()

    // requestId 每次变化代表一次新的启动请求（含 App 已在前台时的 onNewIntent），
    // 用 key 监听而不是初始化值，保证重复分享同一段文本也能再次弹窗。
    LaunchedEffect(requestId) {
        if (requestId == 0L) return@LaunchedEffect
        if (!initialShareText.isNullOrBlank()) shareText = initialShareText
        if (initialQuickAdd) {
            tab = 0
            quickAddKey += 1
        }
    }

    // 合规要求：未同意隐私政策前不进入主界面、不采集任何数据。
    // 注意这里也是数据库的第一道闸门——数据库查询流放在闸门之后订阅，
    // 未同意前不会去打开加密库、也不会产生任何本地读写。
    if (!appSettings.privacyAccepted) {
        PrivacyConsentScreen(onAccept = { vm.setPrivacyAccepted(true) })
        return
    }

    val pendingCount by vm.pendingCount.collectAsState(0)
    val dbIssue by vm.dbIssue.collectAsState()
    val probeReport by vm.probeReport.collectAsState()

    Scaffold(
        topBar = { TopAppBar(title = { Text("零账 · 自动记账") }) },
        bottomBar = {
            val items = listOf(
                Triple("今日", Icons.Default.Home, 0),
                Triple("流水", Icons.Default.List, 1),
                Triple("对账", Icons.Default.DateRange, 2),
                Triple("设置", Icons.Default.Settings, 3)
            )
            NavigationBar {
                items.forEach { (label, icon, index) ->
                    NavigationBarItem(
                        selected = tab == index,
                        onClick = { tab = index },
                        icon = {
                            if (index == 1 && pendingCount > 0) {
                                BadgedBox(badge = { Badge { Text(pendingCount.toString()) } }) {
                                    Icon(icon, contentDescription = label)
                                }
                            } else Icon(icon, contentDescription = label)
                        },
                        label = { Text(label) }
                    )
                }
            }
        }
    ) { padding ->
        Column(modifier = Modifier.padding(padding).fillMaxSize()) {
            DbIssueBanner(issue = dbIssue, report = probeReport, onRetry = { vm.probeDatabase() })
            when (tab) {
                0 -> TodayScreen(vm, quickAddKey)
                1 -> LedgerScreen(vm)
                2 -> ReconcileScreen(vm, context)
                3 -> SettingsScreen(vm, context)
            }
        }
    }
    shareText?.let { text ->
        AlertDialog(
            onDismissRequest = { shareText = null },
            title = { Text("识别分享内容") },
            text = { Text(text.take(300)) },
            confirmButton = {
                TextButton(onClick = { vm.parseShared(text); shareText = null }) { Text("解析入库") }
            },
            dismissButton = { TextButton(onClick = { shareText = null }) { Text("取消") } }
        )
    }
}

@Composable
fun TodayScreen(vm: MainViewModel, quickAddKey: Int = 0) {
    val today by vm.today.collectAsState()
    val pending by vm.pending.collectAsState()
    var showAdd by remember { mutableStateOf(false) }

    // 磁贴 / 小组件点进来：直接弹快速记账，不用再手动找按钮
    LaunchedEffect(quickAddKey) {
        if (quickAddKey > 0) showAdd = true
    }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState())) {
        Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer
        )) {
            Column(modifier = Modifier.padding(20.dp)) {
                Text("今日支出", style = MaterialTheme.typography.labelLarge)
                Text("¥${centsLabel(today.expenseCents)}", style = MaterialTheme.typography.headlineLarge)
                Spacer(Modifier.height(8.dp))
                Text("今日收入  ¥${centsLabel(today.incomeCents)}", style = MaterialTheme.typography.bodyMedium)
            }
        }
        Spacer(Modifier.height(16.dp))
        if (pending.isNotEmpty()) {
            Text("待确认 ${pending.size} 笔", color = MaterialTheme.colorScheme.error)
            Spacer(Modifier.height(8.dp))
        }
        Text("最近记录", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        today.items.take(3).forEach { TxnRow(it, onConfirm = null) }
        Spacer(Modifier.height(12.dp))
        Button(onClick = { showAdd = true }, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Default.Add, contentDescription = null)
            Text("  一键补记")
        }
    }
    if (showAdd) QuickAddDialog(onDismiss = { showAdd = false }, onSave = { cents, merchant, dir, ch, cat ->
        vm.manualAdd(cents, merchant, dir, ch, cat)
        showAdd = false
    })
}

@Composable
fun TxnRow(t: TransactionEntity, onConfirm: (() -> Unit)?) {
    Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(t.merchant, style = MaterialTheme.typography.bodyLarge)
                Text("${timeLabel(t.occurredAt)} · ${t.channel} · ${t.category}", style = MaterialTheme.typography.labelSmall)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    "${if (t.direction == "INCOME") "+" else "-"}¥${centsLabel(t.amountCents)}",
                    color = if (t.direction == "INCOME") MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                )
                if (t.status == "PENDING") Text("待确认", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
    if (t.status == "PENDING" && onConfirm != null) {
        TextButton(onClick = onConfirm) { Text("确认这笔") }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LedgerScreen(vm: MainViewModel) {
    val all by vm.repository.observeRecent(300).collectAsState(emptyList<TransactionEntity>())
    val pending by vm.pending.collectAsState()
    var query by remember { mutableStateOf("") }
    var channelFilter by remember { mutableStateOf("ALL") }
    var editTarget by remember { mutableStateOf<TransactionEntity?>(null) }

    val shown = all.filter { t ->
        (query.isBlank() || t.merchant.contains(query) || t.category.contains(query)) &&
            (channelFilter == "ALL" || t.channel == channelFilter)
    }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        OutlinedTextField(value = query, onValueChange = { query = it }, label = { Text("搜索商户/类别") },
            modifier = Modifier.fillMaxWidth(), singleLine = true)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("ALL", TxChannel.ALIPAY, TxChannel.WECHAT, TxChannel.BANK).forEach { ch ->
                TextButton(onClick = { channelFilter = ch }) { Text(if (ch == "ALL") "全部" else ch) }
            }
        }
        LazyColumn(modifier = Modifier.weight(1f)) {
            items(shown, key = { it.id }) { t ->
                Box(modifier = Modifier.combinedClickable(
                    onClick = {},
                    onLongClick = { editTarget = t }
                )) { TxnRow(t, onConfirm = if (t.status == "PENDING") ({ vm.confirm(t.id) }) else null) }
            }
        }
    }
    editTarget?.let { target ->
        var editAmount by remember(target.id) { mutableStateOf(centsLabel(target.amountCents)) }
        AlertDialog(
            onDismissRequest = { editTarget = null },
            title = { Text("编辑 ${target.merchant}") },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    // 识别出错时金额错得最多，所以编辑入口优先给改金额
                    OutlinedTextField(
                        value = editAmount,
                        onValueChange = { editAmount = it },
                        label = { Text("金额（元）") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        "${timeLabel(target.occurredAt)} · ${target.channel} · ${target.confidence}",
                        style = MaterialTheme.typography.labelSmall
                    )
                    Spacer(Modifier.height(8.dp))
                    Text("改类别：", style = MaterialTheme.typography.labelLarge)
                    QUICK_CATEGORIES.chunked(4).forEach { rowItems ->
                        Row {
                            rowItems.forEach { c ->
                                TextButton(onClick = { vm.updateCategory(target, c); editTarget = null }) {
                                    Text(if (target.category == c) "✓ $c" else c)
                                }
                            }
                        }
                    }
                    TextButton(onClick = { vm.delete(target); editTarget = null }) {
                        Text("删除这笔", color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val cents = yuanToCents(editAmount)
                    if (cents > 0 && cents != target.amountCents) {
                        vm.updateTxn(target.copy(amountCents = cents, confidence = 1.0f))
                    }
                    editTarget = null
                }) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { editTarget = null }) { Text("取消") } }
        )
    }
}

@Composable
fun ReconcileScreen(vm: MainViewModel, context: Context) {
    val premiumVM: PremiumViewModel = hiltViewModel()
    val isPremium by premiumVM.isPremium.collectAsState(false)
    val reports by premiumVM.reports.collectAsState()
    var csvText by remember { mutableStateOf("") }
    var channel by remember { mutableStateOf(TxChannel.ALIPAY) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        uri?.let { csvText = readText(context, it) }
    }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState())) {
        Text("账单 CSV 交叉校验", style = MaterialTheme.typography.titleMedium)
        if (!isPremium) {
            Text("此功能属于高级版", color = MaterialTheme.colorScheme.error)
            Spacer(Modifier.height(8.dp))
            Text("基础版可正常使用记账与自动识别。")
            return@Column
        }
        Button(onClick = { picker.launch("text/csv") }) { Text("选择支付宝/微信账单 CSV") }
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(value = csvText, onValueChange = { csvText = it },
            label = { Text("或直接粘贴 CSV 内容") }, modifier = Modifier.fillMaxWidth(), minLines = 3)
        Spacer(Modifier.height(8.dp))
        Button(onClick = { premiumVM.reconcileCsv(csvText, channel) }, modifier = Modifier.fillMaxWidth()) {
            Text("生成差异报告")
        }
        Spacer(Modifier.height(16.dp))
        var detailReport by remember { mutableStateOf<Long?>(null) }
        reports.forEach { r ->
            Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                .clickable { detailReport = r.id }) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text("${r.sourceFile} · ${r.total} 笔 · ${timeLabel(r.createdAt)}")
                    Text("点击查看差异明细", style = MaterialTheme.typography.labelSmall)
                }
            }
        }
        detailReport?.let { id ->
            val items by premiumVM.items(id).collectAsState(emptyList())
            AlertDialog(
                onDismissRequest = { detailReport = null },
                title = { Text("差异明细") },
                text = {
                    Column(modifier = Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                        if (items.isEmpty()) Text("没有发现差异")
                        items.forEach { item ->
                            Text(
                                "[${diffTypeLabel(item.type)}] ${item.detail}" +
                                    (item.externalId?.let { " · $it" } ?: ""),
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { detailReport = null }) { Text("关闭") } }
            )
        }
    }
}

@Composable
fun SettingsScreen(vm: MainViewModel, context: Context) {
    val settings by vm.appSettings.collectAsState()
    val power by vm.powerStats.collectAsState()
    val isPremium by vm.isPremium.collectAsState(false)
    val premiumVM: PremiumViewModel = hiltViewModel()
    val activity = context as? android.app.Activity
    val scope = rememberCoroutineScope()
    var showPrivacy by remember { mutableStateOf(false) }
    var showDestroy by remember { mutableStateOf(false) }
    var showLicenseDialog by remember { mutableStateOf(false) }

    // 实时读取系统授权状态，而不是只看本地开关
    val notificationGranted = remember { mutableStateOf(isNotificationListenerGranted(context)) }
    val accessibilityGranted = remember { mutableStateOf(isAccessibilityGranted(context)) }
    // 从系统设置页返回时刷新状态
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                notificationGranted.value = isNotificationListenerGranted(context)
                accessibilityGranted.value = isAccessibilityGranted(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState())) {
        Text("采集通道", style = MaterialTheme.typography.titleMedium)
        GrantRow(
            label = "通知监听（主路径，功耗最低）",
            granted = notificationGranted.value,
            hint = "读取支付宝/微信/银行的付款通知，不读聊天内容",
            onOpen = {
                vm.setNotificationEnabled(true)
                openSystemSettings(context, Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
            }
        )
        GrantRow(
            label = "无障碍自动识别（实验性）",
            granted = accessibilityGranted.value,
            hint = "仅在支付结果页读取文字，不点击、不注入",
            onOpen = {
                // play flavor 组件默认禁用，必须先动态启用才能出现在系统无障碍列表
                enableAccessibilityComponent(context)
                vm.setAccessibilityEnabled(true)
                openSystemSettings(context, Settings.ACTION_ACCESSIBILITY_SETTINGS)
            }
        )
        SwitchRow("OCR 兜底（仅节点无金额时启用）", settings.ocrEnabled) { vm.setOcrEnabled(it) }
        SwitchRow("超支提醒", settings.budgetAlertEnabled) { vm.setBudgetAlertEnabled(it) }

        Spacer(Modifier.height(16.dp))
        Text("高级版", style = MaterialTheme.typography.titleMedium)
        if (isPremium) {
            Text("已激活 · 终身版")
            Spacer(Modifier.height(8.dp))
            PremiumFeatures(premiumVM)
            TextButton(onClick = {
                scope.launch {
                    val uri = premiumVM.exportCsvFile(context)
                    val intent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                        type = "text/csv"
                        putExtra(android.content.Intent.EXTRA_STREAM, uri)
                        addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    context.startActivity(android.content.Intent.createChooser(intent, "导出账目 CSV"))
                }
            }) { Text("导出 CSV 备份") }
        } else {
            Button(onClick = {
                if (premiumVM.purchaseUiKind() == com.autoledger.zeroledger.premium.PurchaseUiKind.PLAY_BILLING) {
                    activity?.let { premiumVM.purchase(it) }
                } else {
                    showLicenseDialog = true
                }
            }) { Text("解锁高级版 ¥19.90") }
        }

        Spacer(Modifier.height(16.dp))
        Text("功耗自检（近 7 天）", style = MaterialTheme.typography.titleMedium)
        power.forEach { p ->
            Text("${p.date} · 唤醒 ${p.wakeups} · OCR ${p.ocrCalls} · 平均解析 ${p.avgParseMs}ms",
                style = MaterialTheme.typography.bodySmall)
        }

        Spacer(Modifier.height(16.dp))
        TextButton(onClick = { showPrivacy = true }) { Text("隐私说明与数据删除") }
        TextButton(onClick = { showDestroy = true }) { Text("一键销毁全部数据") }
    }

    if (showPrivacy) {
        AlertDialog(onDismissRequest = { showPrivacy = false }, title = { Text("隐私说明") },
            text = { Text("记账数据仅存本机加密数据库，不上传、不共享。支付/授权校验是唯一联网路径。可在设置页一键销毁全部数据。") },
            confirmButton = { TextButton(onClick = { showPrivacy = false }) { Text("知道了") } })
    }
    if (showDestroy) {
        AlertDialog(onDismissRequest = { showDestroy = false }, title = { Text("确认销毁？") },
            text = { Text("此操作不可恢复，将删除本机全部账目。") },
            confirmButton = { TextButton(onClick = { vm.destroyAll(); showDestroy = false }) { Text("确认删除") } },
            dismissButton = { TextButton(onClick = { showDestroy = false }) { Text("取消") } })
    }
    if (showLicenseDialog) {
        var code by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showLicenseDialog = false },
            title = { Text("输入授权码") },
            text = {
                OutlinedTextField(value = code, onValueChange = { code = it },
                    label = { Text("授权码") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            },
            confirmButton = {
                TextButton(onClick = { premiumVM.activate(code); showLicenseDialog = false }) { Text("激活") }
            },
            dismissButton = { TextButton(onClick = { showLicenseDialog = false }) { Text("取消") } }
        )
    }
}

@Composable
fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuickAddDialog(onDismiss: () -> Unit, onSave: (Long, String, String, String, String) -> Unit) {
    var amount by remember { mutableStateOf("") }
    var merchant by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("餐饮") }
    var direction by remember { mutableStateOf("EXPENSE") }
    var channel by remember { mutableStateOf(TxChannel.ALIPAY) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("记一笔") },
        text = {
            Column {
                OutlinedTextField(value = amount, onValueChange = { amount = it },
                    label = { Text("金额（元）") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = merchant, onValueChange = { merchant = it },
                    label = { Text("商户") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                Text("类别", style = MaterialTheme.typography.labelLarge)
                QUICK_CATEGORIES.chunked(4).forEach { rowItems ->
                    Row {
                        rowItems.forEach { c ->
                            TextButton(onClick = { category = c }) {
                                Text(if (category == c) "✓ $c" else c)
                            }
                        }
                    }
                }
                Text("方向：${if (direction == "INCOME") "收入" else "支出"}  渠道：$channel")
                Row {
                    TextButton(onClick = { direction = if (direction == "EXPENSE") "INCOME" else "EXPENSE" }) { Text("切换收支") }
                    TextButton(onClick = { channel = TxChannel.WECHAT }) { Text("微信") }
                    TextButton(onClick = { channel = TxChannel.ALIPAY }) { Text("支付宝") }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val cents = yuanToCents(amount)
                if (cents > 0) onSave(cents, merchant.ifBlank { "手动录入" }, direction, channel, category)
                onDismiss()
            }) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

/** 高级版增值功能：支出限额 + 目标攒钱计划 */
@Composable
fun PremiumFeatures(vm: PremiumViewModel) {
    val budgets by vm.budgets.collectAsState()
    val goals by vm.goals.collectAsState()
    var monthLimit by remember { mutableStateOf("") }
    var yearLimit by remember { mutableStateOf("") }
    var goalName by remember { mutableStateOf("") }
    var goalTarget by remember { mutableStateOf("") }
    val cal = Calendar.getInstance()
    val year = cal.get(Calendar.YEAR)
    val month = cal.get(Calendar.MONTH) + 1

    fun toCents(text: String): Long = runCatching {
        BigDecimal(text.trim()).movePointRight(2).longValueExact()
    }.getOrDefault(0L)

    Text("支出限额", style = MaterialTheme.typography.titleSmall)
    OutlinedTextField(value = monthLimit, onValueChange = { monthLimit = it },
        label = { Text("月度限额（元）") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    TextButton(onClick = { vm.setBudget("MONTHLY", year, month, toCents(monthLimit)) }) { Text("保存月度限额") }
    OutlinedTextField(value = yearLimit, onValueChange = { yearLimit = it },
        label = { Text("年度限额（元）") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    TextButton(onClick = { vm.setBudget("YEARLY", year, 0, toCents(yearLimit)) }) { Text("保存年度限额") }
    budgets.forEach { b ->
        Text("${if (b.period == "MONTHLY") "月度" else "年度"} ¥${centsLabel(b.limitCents)}" +
            if (b.enabled) "" else "（已停用）", style = MaterialTheme.typography.bodySmall)
    }

    Spacer(Modifier.height(12.dp))
    Text("目标攒钱计划", style = MaterialTheme.typography.titleSmall)
    OutlinedTextField(value = goalName, onValueChange = { goalName = it },
        label = { Text("目标名称") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(value = goalTarget, onValueChange = { goalTarget = it },
        label = { Text("目标金额（元）") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    TextButton(onClick = {
        vm.addGoal(goalName.ifBlank { "攒钱目标" }, toCents(goalTarget), null)
        goalName = ""; goalTarget = ""
    }) { Text("创建目标") }
    goals.forEach { g ->
        Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            Column(modifier = Modifier.padding(12.dp)) {
                Text("${g.name}：¥${centsLabel(g.savedCents)} / ¥${centsLabel(g.targetCents)}")
                TextButton(onClick = { vm.addSaving(g, 10_000L) }) { Text("存入 ¥100.00") }
            }
        }
    }
}

/** 授权引导行：显示真实系统授权状态，点击直接跳到系统设置页 */
@Composable
fun GrantRow(label: String, granted: Boolean, hint: String, onOpen: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.bodyLarge)
                Text(hint, style = MaterialTheme.typography.labelSmall)
                Text(
                    if (granted) "已授权" else "未授权 · 点右侧按钮去开启",
                    color = if (granted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.labelSmall
                )
            }
            Button(onClick = onOpen) { Text(if (granted) "已开启" else "去开启") }
        }
    }
}

/** 检查通知监听是否在系统里真实授权 */
fun isNotificationListenerGranted(context: Context): Boolean =
    androidx.core.app.NotificationManagerCompat.getEnabledListenerPackages(context)
        .contains(context.packageName)

/** 检查无障碍服务是否在系统里真实启用 */
fun isAccessibilityGranted(context: Context): Boolean {
    val expected = ComponentName(
        context,
        com.autoledger.zeroledger.capture.LedgerAccessibilityService::class.java
    )
    val enabled = Settings.Secure.getString(
        context.contentResolver,
        Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
    ) ?: return false
    return enabled.split(':').any { flat ->
        val name = ComponentName.unflattenFromString(flat)
        name != null && name.packageName == expected.packageName && name.className == expected.className
    }
}

/** play flavor 的组件默认 enabled=false，必须动态启用后才会出现在系统无障碍列表 */
fun enableAccessibilityComponent(context: Context) {
    val component = ComponentName(
        context,
        com.autoledger.zeroledger.capture.LedgerAccessibilityService::class.java
    )
    runCatching {
        context.packageManager.setComponentEnabledSetting(
            component,
            android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
            android.content.pm.PackageManager.DONT_KILL_APP
        )
    }
}

/** 首次启动隐私政策与权限用途告知，必须主动勾选同意 */
@Composable
fun PrivacyConsentScreen(onAccept: () -> Unit) {
    var checked by remember { mutableStateOf(false) }
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp).verticalScroll(rememberScrollState())
    ) {
        Text("零账 · 使用前告知", style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(12.dp))
        Text(
            "本应用是本地记账工具，核心功能不需要联网。下面说明我们需要什么、为什么、以及数据去了哪里。",
            style = MaterialTheme.typography.bodyMedium
        )
        Spacer(Modifier.height(16.dp))
        Text("1. 我们会读取什么", style = MaterialTheme.typography.titleSmall)
        Text(
            "· 通知使用权：仅读取支付宝、微信、云闪付、银行 App 与短信 App 的付款通知文字。\n" +
                "· 无障碍（可选，默认关闭）：仅在上述 App 的支付结果页面读取屏幕文字。\n" +
                "· 不读取聊天记录、通讯录、位置、相册、通话记录。",
            style = MaterialTheme.typography.bodySmall
        )
        Spacer(Modifier.height(12.dp))
        Text("2. 我们不会做什么", style = MaterialTheme.typography.titleSmall)
        Text(
            "· 不点击、不滑动、不代替你操作任何 App。\n" +
                "· 不上传、不共享、不出售你的账目数据。\n" +
                "· 不接入广告、统计、崩溃上报等第三方 SDK。",
            style = MaterialTheme.typography.bodySmall
        )
        Spacer(Modifier.height(12.dp))
        Text("3. 数据存在哪里", style = MaterialTheme.typography.titleSmall)
        Text(
            "全部保存在本机加密数据库（SQLCipher，密钥由系统 Keystore 保管）。" +
                "唯一联网场景是你主动购买或激活高级版时的支付/授权校验。",
            style = MaterialTheme.typography.bodySmall
        )
        Spacer(Modifier.height(12.dp))
        Text("4. 你的权利", style = MaterialTheme.typography.titleSmall)
        Text(
            "可随时在设置页关闭任一通道，或「一键销毁全部数据」彻底删除本机账目。",
            style = MaterialTheme.typography.bodySmall
        )
        Spacer(Modifier.height(20.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.material3.Checkbox(checked = checked, onCheckedChange = { checked = it })
            Text("我已阅读并同意上述说明与隐私政策", style = MaterialTheme.typography.bodyMedium)
        }
        Spacer(Modifier.height(12.dp))
        Button(
            onClick = onAccept,
            enabled = checked,
            modifier = Modifier.fillMaxWidth()
        ) { Text("同意并开始使用") }
        if (!checked) {
            Text(
                "未勾选时无法继续；你也可以直接卸载应用。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error
            )
        }
    }
}

/** 跳系统设置页；非 Activity context 需要 NEW_TASK，否则会抛异常 */
private fun openSystemSettings(context: Context, action: String) {
    runCatching {
        context.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

private fun diffTypeLabel(type: String): String = when (type) {
    "MISSING" -> "缺失"
    "DUPLICATE" -> "重复"
    "AMOUNT_MISMATCH" -> "金额不符"
    else -> type
}

private fun readText(context: Context, uri: Uri): String =
    context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: ""

/**
 * 崩溃现场页：有上次崩溃记录时先只显示它。
 *
 * 刻意做成独立页面而不是弹窗——它不创建 ViewModel、不碰数据库、不订阅任何 Flow，
 * 因此即使主界面在打开数据库时必崩，这一页也能稳定显示出来让人截图。
 */
@Composable
fun CrashReportScreen(text: String, onDismiss: () -> Unit) {
    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Text("上次启动异常", style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(6.dp))
        Text(
            "把这一页截图发给开发者即可定位问题。修好之后点下面的按钮继续使用。",
            style = MaterialTheme.typography.bodySmall
        )
        Spacer(Modifier.height(10.dp))
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
        ) {
            Text(text, style = MaterialTheme.typography.labelSmall)
        }
        Spacer(Modifier.height(10.dp))
        Button(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) { Text("清除并继续使用") }
    }
}

/**
 * 数据库异常提示条。
 *
 * 有异常或探针结果时出现在主界面顶部，把"为什么用不了"直接写给人看：
 * 不需要连电脑抓 logcat，截屏即可。没有异常时完全不占位置。
 */
@Composable
private fun DbIssueBanner(issue: DbHealth.Issue?, report: String?, onRetry: () -> Unit) {
    if (issue == null && report == null) return
    var showDetail by remember { mutableStateOf(false) }
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
    ) {
        Column(Modifier.padding(12.dp)) {
            Text(
                "数据库未能正常打开",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onErrorContainer
            )
            Spacer(Modifier.height(4.dp))
            Text(
                issue?.let { "${it.stage}：${it.message}" } ?: (report ?: ""),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onErrorContainer
            )
            Spacer(Modifier.height(6.dp))
            Row {
                TextButton(onClick = onRetry) { Text("重新连接") }
                TextButton(onClick = { showDetail = true }) { Text("查看详情") }
            }
        }
    }
    if (showDetail) {
        val detail = buildString {
            issue?.let { append(it.detail) }
            report?.let { if (isNotEmpty()) append("\n\n"); append(it) }
        }.ifBlank { "暂无详情" }
        AlertDialog(
            onDismissRequest = { showDetail = false },
            title = { Text("数据库诊断") },
            text = {
                Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                    Text(detail, style = MaterialTheme.typography.labelSmall)
                }
            },
            confirmButton = { TextButton(onClick = { showDetail = false }) { Text("关闭") } }
        )
    }
}
