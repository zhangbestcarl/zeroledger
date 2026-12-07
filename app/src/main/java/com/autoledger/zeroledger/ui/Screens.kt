package com.autoledger.zeroledger.ui

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppNavigation(initialShareText: String? = null) {
    val vm: MainViewModel = hiltViewModel()
    var tab by remember { mutableStateOf(0) }
    val pendingCount by vm.pendingCount.collectAsState(0)
    val context = LocalContext.current
    var shareText by remember { mutableStateOf(initialShareText) }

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
            when (tab) {
                0 -> TodayScreen(vm)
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
fun TodayScreen(vm: MainViewModel) {
    val today by vm.today.collectAsState()
    val pending by vm.pending.collectAsState()
    var showAdd by remember { mutableStateOf(false) }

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
        AlertDialog(
            onDismissRequest = { editTarget = null },
            title = { Text("编辑 ${target.merchant}") },
            text = {
                Column {
                    Text("改类别：")
                    listOf("餐饮", "交通", "购物", "转账", "其他").forEach { c ->
                        TextButton(onClick = { vm.updateCategory(target, c); editTarget = null }) { Text(c) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { vm.delete(target); editTarget = null }) { Text("删除") } },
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
        reports.forEach { r ->
            Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text("${r.sourceFile} · ${r.total} 笔 · ${timeLabel(r.createdAt)}")
                }
            }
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

    Column(modifier = Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState())) {
        Text("采集通道", style = MaterialTheme.typography.titleMedium)
        SwitchRow("通知监听（主路径，功耗最低）", settings.notificationEnabled) { vm.setNotificationEnabled(it) }
        SwitchRow("无障碍自动识别（实验性）", settings.accessibilityEnabled) { vm.setAccessibilityEnabled(it) }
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
                Text("方向：${if (direction == "INCOME") "收入" else "支出"}  类别：$category  渠道：$channel")
                Row {
                    TextButton(onClick = { direction = if (direction == "EXPENSE") "INCOME" else "EXPENSE" }) { Text("切换收支") }
                    TextButton(onClick = { channel = TxChannel.WECHAT }) { Text("微信") }
                    TextButton(onClick = { channel = TxChannel.ALIPAY }) { Text("支付宝") }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val cents = runCatching {
                    BigDecimal(amount.trim()).movePointRight(2).longValueExact()
                }.getOrDefault(0L)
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

private fun readText(context: Context, uri: Uri): String =
    context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: ""
