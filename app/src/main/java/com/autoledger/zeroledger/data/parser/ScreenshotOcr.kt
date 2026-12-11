package com.autoledger.zeroledger.data.parser

import com.autoledger.zeroledger.data.db.TxChannel
import com.autoledger.zeroledger.data.db.TxDirection
import java.math.BigDecimal
import java.math.RoundingMode

/**
 * 付款截图 OCR 文本 → 可编辑的记账草稿。
 *
 * 为什么不复用 RuleSet：规则引擎是给"整段推送文本"设计的，它要求
 * 「渠道锚点 + 强金额（带 ¥/元）」，且弱金额匹配只在锚点**之后** 12 字内取数。
 * 而支付成功页的 OCR 顺序经常是「¥25.00 / 支付成功」，金额在锚点之前；
 * OCR 还常把 ¥ 读成 Y、把符号吞掉。结果 parse 返回 null → ingest 把文本塞进
 * candidates 队列，而那个队列没有界面 → 用户看到"识别出来了但没法补记"。
 *
 * 所以截图这条路改走"预填 + 人工确认"：一定给得出金额（或被明确标为空），
 * 由用户点一下确认，而不是让机器猜。
 */
object ScreenshotOcr {

    data class Draft(
        val amountCents: Long?,
        val merchant: String,
        val direction: String,
        val channel: String,
        val category: String
    ) {
        fun amountYuan(): String =
            amountCents?.let { BigDecimal(it).movePointLeft(2).toPlainString() } ?: ""

        val hasAmount: Boolean get() = (amountCents ?: 0L) > 0L
    }

    private val strongMoney = Regex("(?:[¥￥]|CNY|RMB)\\s*([0-9][0-9,]*(?:\\.[0-9]{1,2})?)")
    private val yuanMoney = Regex("([0-9][0-9,]*(?:\\.[0-9]{1,2})?)\\s*元")
    private val looseMoney = Regex("([0-9][0-9]*\\.[0-9]{1,2})")

    /** 出现在金额前面的词越靠前，越可能是本笔交易金额 */
    private val AMOUNT_HINTS = listOf(
        "实付", "付款金额", "支付金额", "收款金额", "转账金额", "交易金额",
        "合计", "金额", "支付", "付款", "转账", "收款", "消费", "扫码"
    )

    /** 这些词附近的数字不是交易金额（余额、优惠、红包…） */
    private val NEGATIVE_HINTS = listOf("余额", "优惠", "立减", "红包", "积分", "折扣", "手续费", "可用")

    /**
     * 商户名锚点。
     *
     * 注意必须是「锚点 + 分隔符」，不能写成 `[:：]?\\s*` 全可选：
     * 「付款方式 余额宝」里含有「付款方」，宽松写法会把它切成商户名「式 余额宝」。
     * 同理不要收「付款方」——那是付款人，不是收款商户。
     */
    private val MERCHANT_PATTERNS = listOf(
        Regex("(?:商户名称|商家名称|收款方|收款人|付款给|转账给|转给|对方|商户|商家)[:：\\s]+([^\\n\\r]{2,28})"),
        Regex("向(.{2,24}?)付款")
    )

    private val MERCHANT_SUFFIX = listOf(
        "店", "公司", "超市", "咖啡", "餐厅", "餐饮", "便利", "商城", "科技",
        "药房", "药店", "医院", "加油站", "影城", "酒店", "品牌"
    )

    /**
     * 收入 / 支出的判据。
     *
     * 先用「支出锚点」拦截：「收款方 星巴克」是我付钱给商户，
     * 若只按「收款」两个字判收入，所有转账截图都会记成收入。
     */
    private val EXPENSE_ANCHORS = listOf(
        "付款给", "转账给", "转给", "收款方", "收款人", "付款方",
        "支付成功", "付款成功", "已支付", "消费", "支出", "扣款"
    )
    private val INCOME_HINTS = listOf(
        "退款", "退回", "退回原账户", "收款成功", "已收款", "收到", "到账", "收入", "入账"
    )

    fun draft(text: String, fallbackChannel: String = TxChannel.ALIPAY): Draft {
        val clean = text.replace('\u00A0', ' ')
        val direction = pickDirection(clean)
        val merchant = pickMerchant(clean)
        val category = when {
            clean.contains("退款") || clean.contains("退回") -> "退款"
            merchant == UNKNOWN_MERCHANT && clean.contains("转账") -> "转账"
            else -> CategoryGuesser.guess(merchant, direction)
        }
        return Draft(
            amountCents = pickAmount(clean),
            merchant = merchant,
            direction = direction,
            channel = pickChannel(clean, fallbackChannel),
            category = category
        )
    }

    private fun pickDirection(text: String): String = when {
        text.contains("退款") || text.contains("退回") -> TxDirection.INCOME
        EXPENSE_ANCHORS.any { text.contains(it) } -> TxDirection.EXPENSE
        INCOME_HINTS.any { text.contains(it) } -> TxDirection.INCOME
        else -> TxDirection.EXPENSE
    }

    const val UNKNOWN_MERCHANT = "截图识别"

    /**
     * 金额取值优先级：强匹配（带货币符号/元）→ 关键词邻近 → 数值更大者。
     * 这样「支付成功 ¥30.00 余额 ¥1,200.00」不会取成余额。
     */
    private data class MoneyCandidate(
        val cents: Long,
        val start: Int,
        val strong: Boolean
    )

    private fun pickAmount(text: String): Long? {
        val strong = ArrayList<MoneyCandidate>()
        // 用 toList() 显式转列表：Sequence + Sequence 在部分 Kotlin 版本上不可靠
        (strongMoney.findAll(text).toList() + yuanMoney.findAll(text).toList()).forEach { m ->
            toCents(m.groupValues[1])?.let { strong += MoneyCandidate(it, m.range.first, true) }
        }

        // 弱匹配只在强匹配全无时启用：OCR 吞掉 「¥」时就靠它兜底
        val weak = if (strong.isEmpty()) {
            looseMoney.findAll(text).mapNotNull { m ->
                toCents(m.groupValues[1])?.let { MoneyCandidate(it, m.range.first, false) }
            }.toList()
        } else emptyList()

        val pool = (strong + weak).filterNot { isNegativeContext(text, it.start) }
            .ifEmpty { strong + weak }
        if (pool.isEmpty()) return null

        return pool.maxWithOrNull(
            compareBy<MoneyCandidate> { score(text, it.start) }
                .thenBy { it.cents }
                .thenBy { if (it.strong) 1 else 0 }
        )?.cents
    }

    /** 往前看 12 个字里有没有金额关键词，越靠前权重越高 */
    private fun score(text: String, start: Int): Int {
        val before = text.substring(maxOf(0, start - 12), start)
        var best = 0
        AMOUNT_HINTS.forEachIndexed { index, hint ->
            if (before.contains(hint)) best = maxOf(best, AMOUNT_HINTS.size - index)
        }
        return best
    }

    private fun isNegativeContext(text: String, start: Int): Boolean {
        val before = text.substring(maxOf(0, start - 8), start)
        return NEGATIVE_HINTS.any { before.contains(it) }
    }

    private fun pickMerchant(text: String): String {
        for (pattern in MERCHANT_PATTERNS) {
            val raw = pattern.find(text)?.groupValues?.getOrNull(1) ?: continue
            var cleaned = raw.lineSequence().first()
            // 同一行常跟着别的字段：「收款方 星巴克咖啡 付款方式 余额宝」
            for (label in TRAILING_LABELS) {
                cleaned = cleaned.substringBefore(label)
            }
            cleaned = cleaned.trim().trim('：', ':', ' ', '，', ',', '。')
            if (cleaned.length in 2..28 && !isNoise(cleaned)) return cleaned
        }
        // 商户名没带锚点时，退化为"含店铺类后缀的那一行"
        return text.lineSequence().map { it.trim() }
            .firstOrNull { line ->
                line.length in 2..24 && !isNoise(line) && MERCHANT_SUFFIX.any { line.contains(it) }
            } ?: UNKNOWN_MERCHANT
    }

    /** 商户名后面可能跟的字段名，用于截断 */
    private val TRAILING_LABELS = listOf(
        "付款方式", "支付方式", "交易单号", "订单号", "商品说明", "备注",
        "时间", "余额", "账单", "分类", "状态"
    )

    /** 把「¥25.00」「支付成功」这类非商户文本排除掉 */
    private fun isNoise(line: String): Boolean {
        if (line.any { it.isDigit() }) return true
        val keywords = listOf(
            "支付成功", "付款成功", "已支付", "交易成功", "收款成功", "退款", "完成",
            "微信支付", "支付宝", "当前状态", "详情", "账单", "凭证", "通知"
        )
        return keywords.any { line.contains(it) }
    }

    private fun pickChannel(text: String, fallback: String): String = when {
        text.contains("微信") || text.contains("零钱") -> TxChannel.WECHAT
        text.contains("支付宝") || text.contains("花呗") || text.contains("余额宝") -> TxChannel.ALIPAY
        text.contains("云闪付") || text.contains("银联") -> TxChannel.UNIONPAY
        else -> fallback
    }

    private fun toCents(raw: String): Long? = try {
        BigDecimal(raw.replace(",", "").trim())
            .movePointRight(2)
            .setScale(0, RoundingMode.HALF_UP)
            .longValueExact()
            .takeIf { it > 0 }
    } catch (e: Exception) {
        null
    }
}
