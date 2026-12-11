package com.autoledger.zeroledger.ui

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.material.icons.filled.PieChart
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.autoledger.zeroledger.data.io.BillParser
import com.autoledger.zeroledger.data.parser.CategoryGuesser
import com.autoledger.zeroledger.data.parser.ScreenshotOcr
import com.autoledger.zeroledger.data.io.SecureBackup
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

internal fun centsLabel(cents: Long): String = BigDecimal(cents).movePointLeft(2).toPlainString()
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
    initialImageUri: String? = null,
    requestId: Long = 0L
) {
    val vm: MainViewModel = hiltViewModel()
    var tab by remember { mutableStateOf(0) }
    val context = LocalContext.current
    // 所有写操作的反馈都走 Snackbar。之前 ViewModel 只 emit、界面没人收，
    // 于是「点了没反应」——这也是用户觉得截图补记不生效的一个原因。
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(Unit) { vm.message.collect { snackbar.showSnackbar(it) } }
    // 识别的结果先变成可编辑草稿，用户确认后才写账；不再把原文丢给规则引擎静默处理
    var shareDraft by remember { mutableStateOf<ScreenshotOcr.Draft?>(null) }
    var shareRaw by remember { mutableStateOf("") }
    // 每次磁贴/小组件触发快速记账就 +1，TodayScreen 以它为 key 打开对话框
    var quickAddKey by remember { mutableIntStateOf(0) }
    val appSettings by vm.appSettings.collectAsState()

    // requestId 每次变化代表一次新的启动请求（含 App 已在前台时的 onNewIntent），
    // 用 key 监听而不是初始化值，保证重复分享同一段文本也能再次弹窗。
    LaunchedEffect(requestId) {
        if (requestId == 0L) return@LaunchedEffect
        if (!initialShareText.isNullOrBlank()) {
            tab = 0
            shareRaw = initialShareText
            shareDraft = ScreenshotOcr.draft(initialShareText)
        }
        if (initialQuickAdd) {
            tab = 0
            quickAddKey += 1
        }
        // 其他应用分享截图进来：先离线 OCR，再预填表单；OCR 全空也要给出可点的手动入口。
        // 之前 manifest 声明了 image/* 但代码只读 EXTRA_TEXT，所以截图分享进来毫无反应。
        if (!initialImageUri.isNullOrBlank()) {
            tab = 0
            val uri = runCatching { android.net.Uri.parse(initialImageUri) }.getOrNull()
            if (uri != null) {
                val text = vm.recognizeScreenshot(context, uri)
                if (!text.isNullOrBlank()) {
                    shareRaw = text
                    shareDraft = ScreenshotOcr.draft(text)
                } else {
                    snackbar.showSnackbar("截图里没读到文字，换一张截图或手动记一笔")
                }
            }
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
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            val items = listOf(
                Triple("今日", Icons.Default.Home, 0),
                Triple("流水", Icons.Default.List, 1),
                Triple("分析", Icons.Default.PieChart, 2),
                Triple("对账", Icons.Default.DateRange, 3),
                Triple("设置", Icons.Default.Settings, 4)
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
            DbIssueBanner(
                issue = dbIssue,
                report = probeReport,
                onRetry = { vm.probeDatabase() },
                onDismiss = { vm.dismissDbIssue() }
            )
            when (tab) {
                0 -> TodayScreen(vm, quickAddKey)
                1 -> LedgerScreen(vm)
                2 -> AnalyticsScreen(vm)
                3 -> ReconcileScreen(vm, context)
                4 -> SettingsScreen(vm, context)
            }
        }
    }
    shareDraft?.let { draft ->
        ScreenshotDraftDialog(
            draft = draft,
            rawText = shareRaw,
            onDismiss = { shareDraft = null },
            onSave = { cents, merchant, dir, ch, cat ->
                vm.confirmScreenshotDraft(cents, merchant, dir, ch, cat)
                shareDraft = null
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TodayScreen(vm: MainViewModel, quickAddKey: Int = 0) {
    val today by vm.today.collectAsState()
    val pending by vm.pending.collectAsState()
    val context = LocalContext.current
    var showAdd by remember { mutableStateOf(false) }
    var notifGranted by remember { mutableStateOf(isNotificationListenerGranted(context)) }
    var a11yGranted by remember { mutableStateOf(isAccessibilityGranted(context)) }

    // 从截图识别：相册或系统截图里选一张支付成功页，离线 OCR 后预填记账表单。
    // 关键改动：识别结果不再直接丢给规则引擎入库，而是先变成可编辑草稿 —— 规则引擎
    // 一旦解析失败只会写进没有界面的候选队列，用户看到的就是「识别出来但补记不了」。
    val scope = rememberCoroutineScope()
    var ocrDraft by remember { mutableStateOf<ScreenshotOcr.Draft?>(null) }
    var ocrRaw by remember { mutableStateOf("") }
    var ocrError by remember { mutableStateOf<String?>(null) }
    var ocrBusy by remember { mutableStateOf(false) }
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) {
            ocrBusy = true
            scope.launch {
                val text = vm.recognizeScreenshot(context, uri)
                ocrBusy = false
                if (text.isNullOrBlank()) {
                    ocrError = "这张图里没读到文字。请确认是支付成功页截图，或直接手动记一笔。"
                } else {
                    ocrRaw = text
                    ocrDraft = ScreenshotOcr.draft(text)
                }
            }
        }
    }

    // 磁贴 / 小组件点进来：直接弹快速记账，不用再手动找按钮
    LaunchedEffect(quickAddKey) {
        if (quickAddKey > 0) showAdd = true
    }

    // 从系统授权页返回时立即刷新状态，不用用户重新进设置页
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                notifGranted = isNotificationListenerGranted(context)
                a11yGranted = isAccessibilityGranted(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp)
                .verticalScroll(rememberScrollState())
        ) {
            // 今日概览：渐变卡片，金额是第一视觉
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = Color.Transparent)
            ) {
                Box(
                    Modifier.fillMaxWidth().background(
                        Brush.linearGradient(
                            listOf(Color(0xFF2B3F85), Color(0xFF5B7AD8))
                        )
                    ).padding(20.dp)
                ) {
                    Column {
                        Text(
                            SimpleDateFormat("M 月 d 日 EEEE", Locale.CHINA).format(Date()),
                            color = Color.White.copy(alpha = 0.82f),
                            style = MaterialTheme.typography.labelLarge
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "¥${centsLabel(today.expenseCents)}",
                            color = Color.White,
                            style = MaterialTheme.typography.headlineLarge.copy(
                                fontSize = 42.sp, fontWeight = FontWeight.Bold
                            )
                        )
                        Text("今日支出", color = Color.White.copy(alpha = 0.82f),
                            style = MaterialTheme.typography.labelMedium)
                        Spacer(Modifier.height(14.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                            Column {
                                Text("收入", color = Color.White.copy(alpha = 0.75f),
                                    style = MaterialTheme.typography.labelSmall)
                                Text("¥${centsLabel(today.incomeCents)}", color = Color.White,
                                    style = MaterialTheme.typography.titleMedium)
                            }
                            Column {
                                Text("结余", color = Color.White.copy(alpha = 0.75f),
                                    style = MaterialTheme.typography.labelSmall)
                                Text("¥${centsLabel(today.incomeCents - today.expenseCents)}",
                                    color = Color.White, style = MaterialTheme.typography.titleMedium)
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
            AutoCaptureStrip(
                notificationGranted = notifGranted,
                accessibilityGranted = a11yGranted,
                onNotification = { openNotificationAccess(context) },
                onAccessibility = { openAccessibilityAccess(context) }
            )

            Spacer(Modifier.height(12.dp))
            if (pending.isNotEmpty()) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.tertiaryContainer
                    )
                ) {
                    Column(Modifier.padding(14.dp)) {
                        Text(
                            "有 ${pending.size} 笔等待确认",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer
                        )
                        Text("确认后计入统计；不确认则不改动账目。",
                            style = MaterialTheme.typography.labelSmall)
                        pending.take(2).forEach { t ->
                            Spacer(Modifier.height(8.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "${t.merchant}  ¥${centsLabel(t.amountCents)}",
                                    modifier = Modifier.weight(1f),
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                TextButton(onClick = { vm.confirm(t.id) }) { Text("确认") }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
            }

            Text("最近记录", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(6.dp))
            if (today.items.isEmpty()) {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        "还没有记录。开启自动记账后，付款成功会自动入账；也可以点右下角手动补记。",
                        modifier = Modifier.padding(16.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                today.items.take(4).forEach { TxnRow(it, onConfirm = null) }
            }
            Spacer(Modifier.height(12.dp))
            OutlinedButton(
                onClick = { imagePicker.launch("image/*") },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(if (ocrBusy) "识别中…" else "从截图识别记账")
            }
            Spacer(Modifier.height(80.dp))
        }

        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomEnd) {
            FloatingActionButton(
                onClick = { showAdd = true },
                modifier = Modifier.padding(16.dp),
                containerColor = MaterialTheme.colorScheme.primary
            ) {
                Icon(Icons.Default.Add, contentDescription = "记一笔")
            }
        }
    }

    if (showAdd) QuickAddDialog(
        onDismiss = { showAdd = false },
        onSave = { cents, merchant, dir, ch, cat ->
            vm.manualAdd(cents, merchant, dir, ch, cat)
            showAdd = false
        },
        onParse = { text -> vm.parseShared(text) }
    )

    ocrDraft?.let { draft ->
        ScreenshotDraftDialog(
            draft = draft,
            rawText = ocrRaw,
            onDismiss = { ocrDraft = null },
            onSave = { cents, merchant, dir, ch, cat ->
                vm.confirmScreenshotDraft(cents, merchant, dir, ch, cat)
                ocrDraft = null
            }
        )
    }

    ocrError?.let { msg ->
        AlertDialog(
            onDismissRequest = { ocrError = null },
            title = { Text("这张图没读出文字") },
            text = { Text(msg) },
            confirmButton = {
                TextButton(onClick = { ocrError = null; showAdd = true }) { Text("手动记一笔") }
            },
            dismissButton = { TextButton(onClick = { ocrError = null }) { Text("知道了") } }
        )
    }
}

/** 首页顶部的自动记账状态条：一眼看出是否生效，一键就能继续开启 */
@Composable
private fun AutoCaptureStrip(
    notificationGranted: Boolean,
    accessibilityGranted: Boolean,
    onNotification: () -> Unit,
    onAccessibility: () -> Unit
) {
    val allOn = notificationGranted && accessibilityGranted
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (allOn) MaterialTheme.colorScheme.secondaryContainer
            else MaterialTheme.colorScheme.tertiaryContainer
        )
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    if (allOn) "自动记账已开启" else "开启自动记账，付款即入账",
                    style = MaterialTheme.typography.titleSmall
                )
                Text(
                    if (allOn) "通知读取 + 屏幕识别都在工作" else "只需授权通知读取，屏幕识别作为备用",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (!allOn) {
                Button(onClick = if (!notificationGranted) onNotification else onAccessibility) {
                    Text(if (!notificationGranted) "去开启" else "再一步")
                }
            } else {
                Text("✓", style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.primary)
            }
        }
    }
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
    val reports by premiumVM.reports.collectAsState()
    val scope = rememberCoroutineScope()

    // 渠道默认自动识别：选错渠道会让整份账单归错，而文件前言里本来就写着是哪家的
    var autoChannel by remember { mutableStateOf(true) }
    var channel by remember { mutableStateOf(TxChannel.ALIPAY) }
    var pickedBytes by remember { mutableStateOf<ByteArray?>(null) }
    var pickedName by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var resultText by remember { mutableStateOf<String?>(null) }
    var pasteText by remember { mutableStateOf("") }

    val effectiveChannel = if (autoChannel) BillParser.AUTO_CHANNEL else channel

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) {
            val bytes = runCatching {
                context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            }.getOrNull()
            if (bytes == null || bytes.isEmpty()) {
                resultText = "读不到文件内容。若是云盘里的文件，请先下载到本机再选。"
            } else {
                pickedBytes = bytes
                pickedName = uri.lastPathSegment?.substringAfterLast('/')
                resultText = null
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState())) {
        Text("导入历史账单", style = MaterialTheme.typography.titleMedium)
        Text(
            "支持支付宝、微信导出的 CSV 与 Excel(.xlsx)。GBK / UTF-8 编码、表头不在首行都能识别。",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(10.dp))

        Row {
            ChannelChip("自动识别", autoChannel) { autoChannel = true }
            ChannelChip("支付宝", !autoChannel && channel == TxChannel.ALIPAY) {
                autoChannel = false; channel = TxChannel.ALIPAY
            }
            ChannelChip("微信", !autoChannel && channel == TxChannel.WECHAT) {
                autoChannel = false; channel = TxChannel.WECHAT
            }
        }

        Spacer(Modifier.height(10.dp))
        Button(onClick = { picker.launch("*/*") }, modifier = Modifier.fillMaxWidth()) {
            Text("选择账单文件")
        }
        pickedName?.let { name ->
            Text(
                "已选择：$name · ${(pickedBytes?.size ?: 0) / 1024} KB",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary
            )
        }

        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    pickedBytes?.let { bytes ->
                        busy = true
                        resultText = null
                        scope.launch {
                            val r = runCatching { premiumVM.importFile(bytes, effectiveChannel) }
                            busy = false
                            resultText = r.map { it.describe() }
                                .getOrElse { "导入失败：${it.message}" }
                        }
                    }
                },
                enabled = pickedBytes != null && !busy,
                modifier = Modifier.weight(1f)
            ) { Text(if (busy) "处理中…" else "导入到账目") }

            OutlinedButton(
                onClick = {
                    pickedBytes?.let { bytes ->
                        busy = true
                        resultText = null
                        scope.launch {
                            val r = runCatching { premiumVM.reconcileFile(bytes, effectiveChannel) }
                            busy = false
                            resultText = r.map { "已生成差异报告，见下方列表" }
                                .getOrElse { "校验失败：${it.message}" }
                        }
                    }
                },
                enabled = pickedBytes != null && !busy,
                modifier = Modifier.weight(1f)
            ) { Text("仅交叉校验") }
        }

        resultText?.let { msg ->
            Spacer(Modifier.height(8.dp))
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
            ) {
                Text(
                    msg,
                    modifier = Modifier.padding(12.dp),
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }

        Spacer(Modifier.height(16.dp))
        Text("或粘贴账单文本", style = MaterialTheme.typography.titleSmall)
        OutlinedTextField(
            value = pasteText,
            onValueChange = { pasteText = it },
            label = { Text("从账单里复制的 CSV 内容") },
            modifier = Modifier.fillMaxWidth(),
            minLines = 3
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    busy = true
                    resultText = null
                    scope.launch {
                        val r = runCatching { premiumVM.importPasted(pasteText, effectiveChannel) }
                        busy = false
                        resultText = r.map { it.describe() }.getOrElse { "解析失败：${it.message}" }
                    }
                },
                enabled = pasteText.isNotBlank() && !busy,
                modifier = Modifier.weight(1f)
            ) { Text("解析并导入") }
            OutlinedButton(
                onClick = { premiumVM.reconcileCsv(pasteText, effectiveChannel) },
                enabled = pasteText.isNotBlank() && !busy,
                modifier = Modifier.weight(1f)
            ) { Text("生成差异报告") }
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
    val premiumVM: PremiumViewModel = hiltViewModel()
    val scope = rememberCoroutineScope()
    var showPrivacy by remember { mutableStateOf(false) }
    var showDestroy by remember { mutableStateOf(false) }
    var showExport by remember { mutableStateOf(false) }
    /** 导出/清理的一次性结果提示 */
    var exportInfo by remember { mutableStateOf<String?>(null) }
    /** 备份恢复：选中的 .zlb 字节 + 结果提示 */
    var restoreBytes by remember { mutableStateOf<ByteArray?>(null) }
    var restoreInfo by remember { mutableStateOf<String?>(null) }
    var restoreBusy by remember { mutableStateOf(false) }
    val restorePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) {
            val bytes = runCatching {
                context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            }.getOrNull()
            if (bytes == null || bytes.isEmpty()) {
                restoreInfo = "读不到这个文件，换一个路径再试（或先保存到「下载」目录）"
            } else {
                restoreBytes = bytes
            }
        }
    }
    /** 授权引导弹窗：notification / accessibility */
    var guide by remember { mutableStateOf<String?>(null) }

    // 实时读取系统授权状态，而不是只看本地开关
    val notificationGranted = remember { mutableStateOf(isNotificationListenerGranted(context)) }
    val accessibilityGranted = remember { mutableStateOf(isAccessibilityGranted(context)) }
    // 从系统设置页返回时刷新状态
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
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
        Text("自动记账", style = MaterialTheme.typography.titleMedium)
        Text(
            "全部功能免费 · 无内购 · 无联网",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(8.dp))

        // 主操作只有一个按钮：先开通知读取，回来后再开屏幕识别
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.primaryContainer
            )
        ) {
            Column(Modifier.padding(14.dp)) {
                Text(
                    if (notificationGranted.value && accessibilityGranted.value) "自动记账已全部开启"
                    else if (!notificationGranted.value) "第 1 步：开启通知读取"
                    else "第 2 步：开启屏幕识别（备用）",
                    style = MaterialTheme.typography.titleSmall
                )
                Text(
                    if (!notificationGranted.value) "付款成功后自动记账，功耗最低，不读聊天内容。"
                    else if (!accessibilityGranted.value) "仅在支付结果页读取文字，不点击、不注入。可跳过。"
                    else "两条通道都在工作，无需再做任何设置。",
                    style = MaterialTheme.typography.labelSmall
                )
                Spacer(Modifier.height(8.dp))
                if (!notificationGranted.value || !accessibilityGranted.value) {
                    Button(onClick = {
                        if (!notificationGranted.value) {
                            vm.setNotificationEnabled(true)
                            guide = "notification"
                            openNotificationAccess(context)
                        } else {
                            enableAccessibilityComponent(context)
                            vm.setAccessibilityEnabled(true)
                            guide = "accessibility"
                            openAccessibilityAccess(context)
                        }
                    }) {
                        Text(if (!notificationGranted.value) "去开启通知读取" else "去开启屏幕识别")
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))
        CaptureChannelCard(
            name = "通知读取",
            granted = notificationGranted.value,
            desc = "读取支付宝/微信/银行的付款通知，自动入账。",
            onClick = {
                vm.setNotificationEnabled(true)
                guide = "notification"
                openNotificationAccess(context)
            }
        )
        CaptureChannelCard(
            name = "屏幕识别（备用）",
            granted = accessibilityGranted.value,
            desc = "仅在支付结果页读取文字；通知没覆盖到时用得上。",
            onClick = {
                enableAccessibilityComponent(context)
                vm.setAccessibilityEnabled(true)
                guide = "accessibility"
                openAccessibilityAccess(context)
            }
        )
        SwitchRow("OCR 兜底（仅无金额文字时启用）", settings.ocrEnabled) { vm.setOcrEnabled(it) }
        SwitchRow("超支提醒", settings.budgetAlertEnabled) { vm.setBudgetAlertEnabled(it) }

        Spacer(Modifier.height(16.dp))
        Text("全部功能（已免费开放）", style = MaterialTheme.typography.titleMedium)
        Text("无订阅、无授权码、无内购，所有功能直接使用。",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        PremiumFeatures(premiumVM)

        Spacer(Modifier.height(4.dp))
        TextButton(onClick = { showExport = true }) { Text("导出加密备份（.zlb）") }
        TextButton(onClick = { restorePicker.launch("*/*") }) {
            Text(if (restoreBusy) "恢复中…" else "从备份恢复（.zlb）")
        }
        Text("换机或重装前先「导出」，装好后用「从备份恢复」选回那份 .zlb 文件。密码就是导出时设的那个。",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        restoreInfo?.let {
            Text(it, style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary)
        }
        TextButton(onClick = {
            val n = premiumVM.clearExports(context)
            exportInfo = if (n > 0) "已清理 $n 个备份文件" else "没有需要清理的备份文件"
        }) { Text("清理导出文件") }
        exportInfo?.let {
            Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
        }

        Spacer(Modifier.height(16.dp))
        Text("功耗自检（近 7 天）", style = MaterialTheme.typography.titleMedium)
        power.forEach { p ->
            Text("${p.date} · 唤醒 ${p.wakeups} · OCR ${p.ocrCalls} · 平均解析 ${p.avgParseMs}ms",
                style = MaterialTheme.typography.bodySmall)
        }

        Spacer(Modifier.height(16.dp))
        TextButton(onClick = { showPrivacy = true }) { Text("隐私政策与数据删除") }
        TextButton(onClick = { showDestroy = true }) { Text("一键销毁全部数据") }
    }

    if (showPrivacy) {
        PrivacyPolicyDialog(onDismiss = { showPrivacy = false })
    }
    if (showExport) {
        ExportBackupDialog(
            onDismiss = { showExport = false },
            onExport = { pw ->
                scope.launch {
                    runCatching { premiumVM.exportBackup(context, pw) }
                        .onSuccess { result ->
                            exportInfo = buildString {
                                append("已导出加密备份（")
                                append(result.bytes / 1024)
                                append(" KB）")
                                if (result.pruned > 0) append("，清理了 ${result.pruned} 个旧文件")
                            }
                            val intent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                                type = "application/octet-stream"
                                putExtra(android.content.Intent.EXTRA_STREAM, result.uri)
                                addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            context.startActivity(android.content.Intent.createChooser(intent, "保存或分享加密备份"))
                        }
                        .onFailure { exportInfo = "导出失败：${it.message}" }
                }
                showExport = false
            }
        )
    }
    restoreBytes?.let { bytes ->
        RestoreBackupDialog(
            onDismiss = { restoreBytes = null },
            onRestore = { pw ->
                restoreBusy = true
                scope.launch {
                    val result = runCatching { premiumVM.restoreBackup(bytes, pw) }
                    restoreBusy = false
                    restoreInfo = result.map { it.describe() }
                        .getOrElse { "恢复失败：${it.message ?: "无法读取这个备份文件"}" }
                }
                restoreBytes = null
            }
        )
    }
    if (showDestroy) {
        AlertDialog(onDismissRequest = { showDestroy = false }, title = { Text("确认销毁？") },
            text = { Text("此操作不可恢复，将删除本机全部账目。") },
            confirmButton = { TextButton(onClick = { vm.destroyAll(); showDestroy = false }) { Text("确认删除") } },
            dismissButton = { TextButton(onClick = { showDestroy = false }) { Text("取消") } })
    }
    guide?.let { kind ->
        AlertDialog(
            onDismissRequest = { guide = null },
            title = { Text(if (kind == "notification") "开启通知读取" else "开启屏幕识别") },
            text = {
                Column {
                    if (kind == "notification") {
                        Text("1. 在系统页找到「零账」，打开通知读取开关。")
                        Text("2. 返回本页，状态会自动变成「已开启」。")
                        Text("找不到时：系统设置里搜索「通知使用权」；华为机型在 设置 > 应用 > 特殊访问权限 > 通知使用权。",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        Text("1. 在系统无障碍页打开「零账 / 自动记账识别」。")
                        Text("2. 弹窗确认「确定 / 允许」。")
                        Text("3. 返回本页自动刷新；这一步可跳过，不影响通知记账。",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    guide = null
                    if (kind == "notification") openNotificationAccess(context) else openAccessibilityAccess(context)
                }) { Text("再打开设置") }
            },
            dismissButton = { TextButton(onClick = { guide = null }) { Text("知道了") } }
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

/** 渠道选择胶囊：选中用实心按钮，未选中用描边，避免引入实验性的 FilterChip API */
@Composable
private fun ChannelChip(label: String, selected: Boolean, onClick: () -> Unit) {
    if (selected) {
        Button(onClick = onClick, modifier = Modifier.padding(end = 8.dp)) { Text(label) }
    } else {
        OutlinedButton(onClick = onClick, modifier = Modifier.padding(end = 8.dp)) { Text(label) }
    }
}

/** 商户名 → 类别的即时建议；规则与账单导入、截图识别共用 CategoryGuesser，避免三处不一致 */
private fun guessCategory(merchant: String): String = CategoryGuesser.guess(merchant)

/**
 * 截图 / 分享识别结果的确认表单。
 *
 * 针对「识别出来了但补记不了」这个问题的四个设计点：
 *  1. 一定弹出表单，哪怕金额识别为空——空金额只禁用保存并给出说明，
 *     而不是把文本塞进没有界面的候选队列、让用户完全看不到反应；
 *  2. 金额/商户/类别/收支方向/渠道全部可改，预填值只是猜测；
 *  3. 保存走 manualAdd（用户核对过的数据），不再回头过规则引擎；
 *  4. 「查看识别原文」可折叠，识别离谱时能对照 OCR 到底读成了什么。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScreenshotDraftDialog(
    draft: ScreenshotOcr.Draft,
    rawText: String,
    onDismiss: () -> Unit,
    onSave: (Long, String, String, String, String) -> Unit
) {
    var amount by remember(draft) { mutableStateOf(draft.amountYuan()) }
    var merchant by remember(draft) {
        mutableStateOf(if (draft.merchant == ScreenshotOcr.UNKNOWN_MERCHANT) "" else draft.merchant)
    }
    var category by remember(draft) { mutableStateOf(draft.category) }
    var categoryTouched by remember(draft) { mutableStateOf(draft.category != "其他") }
    var direction by remember(draft) { mutableStateOf(draft.direction) }
    var channel by remember(draft) { mutableStateOf(draft.channel) }
    var showRaw by remember { mutableStateOf(false) }
    val cents = yuanToCents(amount)
    val valid = cents > 0L

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (draft.hasAmount) "确认这笔账" else "没认出金额，请补一下") },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState())
            ) {
                Text(
                    if (draft.hasAmount) "以下是识别结果，可直接修改，确认无误再保存。"
                    else "文字读出来了，但没找到可靠的金额。手动填上金额就能入账。",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (draft.hasAmount) MaterialTheme.colorScheme.onSurfaceVariant
                    else MaterialTheme.colorScheme.error
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = amount,
                    onValueChange = { amount = it },
                    label = { Text("金额（元）") },
                    singleLine = true,
                    isError = amount.isNotBlank() && !valid,
                    textStyle = MaterialTheme.typography.headlineSmall,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = merchant,
                    onValueChange = { text ->
                        merchant = text
                        if (!categoryTouched) category = guessCategory(text)
                    },
                    label = { Text("商户") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                Text("类别", style = MaterialTheme.typography.labelSmall)
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    QUICK_CATEGORIES.forEach { c ->
                        OutlinedButton(
                            onClick = { category = c; categoryTouched = true },
                            modifier = Modifier.padding(end = 6.dp)
                        ) {
                            Text(
                                if (category == c) "✓ $c" else c,
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ChannelChip("支出", direction != "INCOME") { direction = "EXPENSE" }
                    ChannelChip("收入", direction == "INCOME") { direction = "INCOME" }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ChannelChip("微信", channel == TxChannel.WECHAT) { channel = TxChannel.WECHAT }
                    ChannelChip("支付宝", channel == TxChannel.ALIPAY) { channel = TxChannel.ALIPAY }
                    ChannelChip("云闪付", channel == TxChannel.UNIONPAY) { channel = TxChannel.UNIONPAY }
                }
                TextButton(onClick = { showRaw = !showRaw }) {
                    Text(if (showRaw) "收起识别原文" else "查看识别原文")
                }
                if (showRaw) {
                    Text(
                        rawText.take(800),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = valid,
                onClick = {
                    onSave(
                        cents,
                        merchant.trim().ifBlank { ScreenshotOcr.UNKNOWN_MERCHANT },
                        direction, channel, category
                    )
                    onDismiss()
                }
            ) { Text("保存入账") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuickAddDialog(
    onDismiss: () -> Unit,
    onSave: (Long, String, String, String, String) -> Unit,
    onParse: (String) -> Unit
) {
    var amount by remember { mutableStateOf("") }
    var merchant by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("其他") }
    var categoryTouched by remember { mutableStateOf(false) }
    var direction by remember { mutableStateOf("EXPENSE") }
    var channel by remember { mutableStateOf(TxChannel.ALIPAY) }
    var pasted by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("记一笔") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    value = amount,
                    onValueChange = { amount = it },
                    label = { Text("金额（元）") },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.headlineSmall,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = merchant,
                    onValueChange = { text ->
                        merchant = text
                        if (!categoryTouched) category = guessCategory(text)
                    },
                    label = { Text("商户（输入后自动建议类别）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(6.dp))
                Text("常用商户", style = MaterialTheme.typography.labelSmall)
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    listOf("瑞幸咖啡", "美团外卖", "滴滴出行", "京东", "便利店").forEach { m ->
                        OutlinedButton(
                            onClick = { merchant = m; category = guessCategory(m); categoryTouched = false },
                            modifier = Modifier.padding(end = 6.dp)
                        ) { Text(m, style = MaterialTheme.typography.labelMedium) }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text("类别（自动建议，点选可改）", style = MaterialTheme.typography.labelSmall)
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    QUICK_CATEGORIES.forEach { c ->
                        OutlinedButton(
                            onClick = { category = c; categoryTouched = true },
                            modifier = Modifier.padding(end = 6.dp)
                        ) { Text(if (category == c) "✓ $c" else c, style = MaterialTheme.typography.labelMedium) }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row {
                    TextButton(onClick = {
                        direction = if (direction == "EXPENSE") "INCOME" else "EXPENSE"
                    }) { Text(if (direction == "EXPENSE") "支出 ▾" else "收入 ▾") }
                    TextButton(onClick = { channel = TxChannel.WECHAT }) {
                        Text(if (channel == TxChannel.WECHAT) "✓ 微信" else "微信")
                    }
                    TextButton(onClick = { channel = TxChannel.ALIPAY }) {
                        Text(if (channel == TxChannel.ALIPAY) "✓ 支付宝" else "支付宝")
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text("或者直接粘贴付款通知，自动识别入库", style = MaterialTheme.typography.labelLarge)
                OutlinedTextField(
                    value = pasted,
                    onValueChange = { pasted = it },
                    label = { Text("付款通知 / 账单文字") },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 2
                )
                TextButton(onClick = {
                    if (pasted.isNotBlank()) { onParse(pasted); onDismiss() }
                }) { Text("自动识别并入库") }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val cents = yuanToCents(amount)
                if (cents > 0) {
                    onSave(cents, merchant.ifBlank { "手动录入" }, direction, channel, category)
                    onDismiss()
                }
            }) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

/** 增值功能（全部免费）：支出限额 + 目标攒钱计划 */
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

/** 通道卡片：真实授权状态 + 一步直达系统设置 */
@Composable
private fun CaptureChannelCard(
    name: String,
    granted: Boolean,
    desc: String,
    onClick: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (granted) MaterialTheme.colorScheme.secondaryContainer
            else MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.titleSmall)
                Text(desc, style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    if (granted) "● 已开启" else "○ 未开启 · 点右侧一步直达",
                    color = if (granted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.labelSmall
                )
            }
            Button(onClick = onClick) { Text(if (granted) "查看" else "去开启") }
        }
    }
}

/**
 * 打开系统「通知使用权」页。
 *
 * 不同 ROM 对 ACTION_NOTIFICATION_LISTENER_SETTINGS 的实现不一致（华为/小米尤其明显），
 * 所以按精确页 → 应用通知页 → 系统设置逐级降级，保证点了一定有反应。
 */
private fun openNotificationAccess(context: Context) {
    val candidates = listOf(
        Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS),
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
        Intent(Settings.ACTION_SETTINGS)
    )
    for (intent in candidates) {
        if (intent.resolveActivity(context.packageManager) != null) {
            runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            return
        }
    }
}

/** 打开无障碍详情页；失败时退回无障碍列表，再退回系统设置 */
private fun openAccessibilityAccess(context: Context) {
    enableAccessibilityComponent(context)
    val expected = ComponentName(
        context,
        com.autoledger.zeroledger.capture.LedgerAccessibilityService::class.java
    )
    val candidates = listOf(
        Intent("android.settings.ACCESSIBILITY_DETAILS_SETTINGS")
            .putExtra(Intent.EXTRA_COMPONENT_NAME, expected),
        Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS),
        Intent(Settings.ACTION_SETTINGS)
    )
    for (intent in candidates) {
        if (intent.resolveActivity(context.packageManager) != null) {
            runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            return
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

/**
 * 导出加密备份。
 * 刻意要求两遍输入：备份是一次性动作，密码错了没有找回渠道，
 * 这里多花十秒胜过用户几个月后拿着一份打不开的文件。
 */
@Composable
fun ExportBackupDialog(onDismiss: () -> Unit, onExport: (String) -> Unit) {
    var pw1 by remember { mutableStateOf("") }
    var pw2 by remember { mutableStateOf("") }
    val canExport = SecureBackup.isValidPassword(pw1) && pw1 == pw2
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("导出加密备份") },
        text = {
            Column {
                Text(
                    "备份文件用你设置的密码加密（AES-256-GCM）。密码不保存在任何地方，" +
                        "忘记后无法恢复，请自行记牢。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = pw1,
                    onValueChange = { pw1 = it },
                    label = { Text("设置密码（至少 ${SecureBackup.MIN_PASSWORD_LENGTH} 位）") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = pw2,
                    onValueChange = { pw2 = it },
                    label = { Text("再输入一次") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth()
                )
                if (pw2.isNotEmpty() && pw1 != pw2) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "两次输入不一致",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onExport(pw1) }, enabled = canExport) { Text("导出") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

/**
 * 恢复加密备份：只需一个密码框。
 *
 * 不做"预览条数再确认"这一层：解密本身就要密码，而 GCM 校验失败会明确报
 * 「密码不对」，比让用户先输密码、再看一个说不清来源的预览更少困惑。
 */
@Composable
fun RestoreBackupDialog(
    onDismiss: () -> Unit,
    onRestore: (String) -> Unit
) {
    var pw by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("从备份恢复") },
        text = {
            Column {
                Text(
                    "输入导出这份 .zlb 时设置的密码。恢复只做新增，已有的账目按" +
                        "「金额+时间+商户+渠道」去重，不会被覆盖或删除。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = pw,
                    onValueChange = { pw = it },
                    label = { Text("备份密码") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onRestore(pw) },
                enabled = pw.isNotBlank()
            ) { Text("开始恢复") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

/** 首次启动隐私政策与权限用途告知，必须主动勾选同意 */
@Composable
fun PrivacyConsentScreen(onAccept: () -> Unit) {
    var checked by remember { mutableStateOf(false) }
    var showPolicy by remember { mutableStateOf(false) }

    if (showPolicy) {
        PrivacyPolicyDialog(onDismiss = { showPolicy = false })
    }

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
                "应用不申请联网权限，没有账号、内购或订阅，全部功能免费开放。",
            style = MaterialTheme.typography.bodySmall
        )
        Spacer(Modifier.height(12.dp))
        Text("4. 你的权利", style = MaterialTheme.typography.titleSmall)
        Text(
            "可随时在设置页关闭任一通道，或「一键销毁全部数据」彻底删除本机账目。" +
                "导出备份时文件由你自己的密码加密，密码只在你手上。",
            style = MaterialTheme.typography.bodySmall
        )
        Spacer(Modifier.height(8.dp))
        TextButton(onClick = { showPolicy = true }) { Text("查看完整隐私政策（含全部权限逐条说明）") }
        Spacer(Modifier.height(12.dp))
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
private fun DbIssueBanner(
    issue: DbHealth.Issue?,
    report: String?,
    onRetry: () -> Unit,
    onDismiss: () -> Unit
) {
    if (issue == null && report == null) return
    var showDetail by remember { mutableStateOf(false) }
    // 自检成功时报告也会留在这里，标题必须跟着变，不能永远写"未能正常打开"
    val hasError = issue != null
    val container = if (hasError) MaterialTheme.colorScheme.errorContainer
    else MaterialTheme.colorScheme.secondaryContainer
    val onContainer = if (hasError) MaterialTheme.colorScheme.onErrorContainer
    else MaterialTheme.colorScheme.onSecondaryContainer
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        colors = CardDefaults.cardColors(containerColor = container)
    ) {
        Column(Modifier.padding(12.dp)) {
            Text(
                if (hasError) "数据库异常" else "数据库自检正常",
                style = MaterialTheme.typography.titleSmall,
                color = onContainer
            )
            Spacer(Modifier.height(4.dp))
            Text(
                issue?.let { "${it.stage}：${it.message}" } ?: (report ?: ""),
                style = MaterialTheme.typography.labelSmall,
                color = onContainer
            )
            Spacer(Modifier.height(6.dp))
            Row {
                TextButton(onClick = onRetry) { Text("重新检测") }
                if (hasError) TextButton(onClick = { showDetail = true }) { Text("查看详情") }
                TextButton(onClick = onDismiss) { Text("收起") }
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
