package com.autoledger.zeroledger.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * 收支分析。
 *
 * 图表用 Canvas 手绘而不是引入图表库：只需要柱状趋势和比例条，
 * 引入 Vico/MPAndroidChart 会增加包体积和一个需要维护的第三方依赖。
 */
@Composable
fun AnalyticsScreen(vm: MainViewModel) {
    val state by vm.analytics.collectAsState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
            .verticalScroll(rememberScrollState())
    ) {
        // 月份切换
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { vm.shiftMonth(-1) }) { Text("◀") }
            Text(
                "${state.year} 年 ${state.month} 月",
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )
            TextButton(onClick = { vm.shiftMonth(1) }) { Text("▶") }
        }

        Spacer(Modifier.height(4.dp))

        // 三项汇总
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MetricCard("支出", state.expenseCents, MaterialTheme.colorScheme.error, Modifier.weight(1f))
            MetricCard("收入", state.incomeCents, MaterialTheme.colorScheme.primary, Modifier.weight(1f))
            MetricCard(
                "结余", state.balanceCents,
                if (state.balanceCents >= 0) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.error,
                Modifier.weight(1f)
            )
        }

        if (state.txCount == 0) {
            Spacer(Modifier.height(16.dp))
            Card(modifier = Modifier.fillMaxWidth()) {
                Text(
                    "本月还没有数据。\n可以在「对账」页导入支付宝/微信的历史账单，或者开启自动记账。",
                    modifier = Modifier.padding(16.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.height(24.dp))
            return@Column
        }

        // 每日支出柱状
        Spacer(Modifier.height(20.dp))
        SectionTitle("每日支出", "${state.txCount} 笔记录")
        Spacer(Modifier.height(8.dp))
        DailyBars(state.daily, MaterialTheme.colorScheme.primary)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("1 日", style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("${state.daysInMonth} 日", style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        // 类别占比
        Spacer(Modifier.height(20.dp))
        SectionTitle("支出构成", "共 ${state.categories.size} 类")
        Spacer(Modifier.height(8.dp))
        val totalExpense = state.expenseCents.coerceAtLeast(1L)
        val palette = listOf(
            MaterialTheme.colorScheme.primary,
            MaterialTheme.colorScheme.tertiary,
            MaterialTheme.colorScheme.secondary,
            MaterialTheme.colorScheme.error,
            MaterialTheme.colorScheme.primary.copy(alpha = 0.62f),
            MaterialTheme.colorScheme.tertiary.copy(alpha = 0.62f),
            MaterialTheme.colorScheme.secondary.copy(alpha = 0.62f)
        )
        state.categories.forEachIndexed { index, slice ->
            ShareBar(
                label = slice.name,
                amountCents = slice.cents,
                fraction = slice.cents.toFloat() / totalExpense,
                color = palette[index % palette.size]
            )
        }

        // 商户排行
        if (state.topMerchants.isNotEmpty()) {
            Spacer(Modifier.height(20.dp))
            SectionTitle("花费最多的商户", "前 5 名")
            Spacer(Modifier.height(8.dp))
            state.topMerchants.forEach { m ->
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(m.name, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Text("¥${centsLabel(m.cents)}", style = MaterialTheme.typography.bodyMedium)
                }
            }
        }

        Spacer(Modifier.height(24.dp))
        Text(
            "统计口径：排除「待确认」记录；退款计入收入；「不计收支」的转账与还款不计入。",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun MetricCard(label: String, cents: Long, color: Color, modifier: Modifier = Modifier) {
    Card(modifier = modifier, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.padding(12.dp)) {
            Text(label, style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(4.dp))
            Text(
                "¥${centsLabel(cents)}",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                color = color
            )
        }
    }
}

@Composable
private fun SectionTitle(title: String, trailing: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
        Text(trailing, style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun DailyBars(points: List<DayPoint>, color: Color) {
    val track = MaterialTheme.colorScheme.surfaceVariant
    Canvas(Modifier.fillMaxWidth().height(120.dp)) {
        if (points.isEmpty()) return@Canvas
        val max = points.maxOf { it.cents }.coerceAtLeast(1L)
        val gap = 2.dp.toPx()
        val width = (size.width - gap * (points.size - 1)) / points.size
        // 基线：让 0 值也有可见的浅色轨道，避免"没数据"和"柱很低"混淆
        points.forEachIndexed { index, point ->
            val x = index * (width + gap)
            drawRoundRect(
                color = track,
                topLeft = Offset(x, 0f),
                size = Size(width, size.height),
                cornerRadius = CornerRadius(2.dp.toPx())
            )
            if (point.cents > 0) {
                val h = size.height * (point.cents.toFloat() / max)
                drawRoundRect(
                    color = color,
                    topLeft = Offset(x, size.height - h),
                    size = Size(width, h),
                    cornerRadius = CornerRadius(2.dp.toPx())
                )
            }
        }
    }
}

@Composable
private fun ShareBar(label: String, amountCents: Long, fraction: Float, color: Color) {
    val safe = fraction.coerceIn(0.02f, 1f)
    Row(
        Modifier.fillMaxWidth().padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            label,
            modifier = Modifier.width(56.dp),
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1
        )
        Box(Modifier.weight(1f).padding(horizontal = 8.dp)) {
            Row {
                Box(
                    Modifier
                        .weight(safe)
                        .height(12.dp)
                        .background(color, RoundedCornerShape(6.dp))
                )
                if (safe < 1f) Spacer(Modifier.weight(1f - safe))
            }
        }
        Text(
            "¥${centsLabel(amountCents)}",
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.width(78.dp),
            textAlign = androidx.compose.ui.text.style.TextAlign.End
        )
    }
}
