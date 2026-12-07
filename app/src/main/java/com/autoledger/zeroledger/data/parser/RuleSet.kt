package com.autoledger.zeroledger.data.parser

import com.autoledger.zeroledger.data.db.TxChannel
import com.autoledger.zeroledger.data.db.TxDirection
import com.autoledger.zeroledger.data.db.TxTimeSource
import java.math.BigDecimal
import java.math.RoundingMode
import java.security.MessageDigest
import java.util.Calendar

private data class AmountResult(val cents: Long, val strong: Boolean)

/**
 * 纯 JVM 解析引擎：不依赖 Android Framework，可被本地单元测试直接驱动。
 */
class RuleSet(private val config: RulesConfig) {

    // 正则预编译：避免每次解析都重复编译，直接影响单次解析耗时（目标 <15ms）
    private val strongRegexes: List<Regex> = config.strongAmountPatterns.map { Regex(it) }
    private val merchantRegexes: Map<String, List<Regex>> =
        config.channels.associate { ch -> ch.id to ch.merchantAnchors.map { Regex(it) } }
    private val weakAmountRegex = Regex("([0-9]{1,3}(?:,[0-9]{3})*|[0-9]+)\\.\\d{2}")
    private val timeRegexes = listOf(
        Regex("(\\d{4})-(\\d{1,2})-(\\d{1,2})\\s+(\\d{1,2}):(\\d{2})"),
        Regex("(\\d{1,2})月(\\d{1,2})日\\s*(\\d{1,2})[:：](\\d{2})")
    )
    private val cardRegexes: Map<String, Regex> =
        config.channels.associate { ch ->
            ch.id to Regex(ch.bankRules.firstOrNull()?.cardPattern ?: "尾号([0-9]{4})")
        }

    /** 事件文本快筛：只有命中关键词才值得遍历节点树 */
    fun quickScreen(text: String): Boolean =
        config.quickScreenKeywords.any { text.contains(it) }

    fun parse(raw: RawCapture): ParsedTransaction? {
        val text = raw.text.trim()
        if (text.isEmpty()) return null

        // 1) 定位渠道规则：优先包名，其次锚点文本
        val channelRule = config.channels.firstOrNull { raw.packageName in it.packageNames }
            ?: config.channels.firstOrNull { rule -> rule.anchors.any { text.contains(it) } }
            ?: return null

        val anchorHit = channelRule.anchors.any { text.contains(it) }
        if (!anchorHit && !quickScreen(text)) return null

        // 2) 金额：强匹配（带货币标记）优先；弱匹配只在锚点后窗口内取带两位小数的数字
        val amount = extractAmount(text) ?: return null

        // 3) 方向：退款优先，避免「退款成功」被支出规则吃掉
        val direction = determineDirection(channelRule, text)

        // 4) 商户
        var merchantAnchorHit = false
        var merchantRaw: String? = null
        for (regex in merchantRegexes[channelRule.id] ?: emptyList()) {
            val m = regex.find(text)
            val value = m?.groupValues?.getOrNull(1)?.trim()
            if (!value.isNullOrEmpty()) {
                merchantRaw = value
                merchantAnchorHit = true
                break
            }
        }
        val merchant = merchantRaw ?: fallbackMerchant(channelRule.id, text)
        val merchantNormalized = normalizeMerchant(merchant)

        // 5) 卡尾号
        val cardLast4 = cardRegexes[channelRule.id]?.find(text)?.groupValues?.getOrNull(1)
            ?: raw.cardLast4Hint

        // 6) 时间
        val (occurredAt, timeSource) = extractTime(text, raw.capturedAt)

        // 7) 类别
        val category = if (direction == TxDirection.REFUND && text.contains("退款")) {
            "退款"
        } else {
            config.categories.firstOrNull { c ->
                c.keywords.any { text.contains(it, ignoreCase = true) }
            }?.name ?: "其他"
        }

        // 8) 置信度
        var confidence = 0.5f
        if (anchorHit) confidence += 0.2f
        if (amount.strong) confidence += 0.15f
        if (raw.packageName.isNotBlank() && raw.packageName in channelRule.packageNames) confidence += 0.1f
        if (merchantAnchorHit) confidence += 0.05f
        if (timeSource != TxTimeSource.INFERRED) confidence += 0.05f
        confidence = confidence.coerceIn(0f, 1f)

        return ParsedTransaction(
            amountCents = amount.cents,
            direction = direction,
            merchant = merchant,
            merchantNormalized = merchantNormalized,
            channel = channelRule.id,
            cardLast4 = cardLast4,
            occurredAt = occurredAt,
            timeSource = timeSource,
            category = category,
            categorySource = "RULE",
            confidence = confidence,
            rawText = text,
            sourceChannel = raw.source
        )
    }

    private fun extractAmount(text: String): AmountResult? {
        // 强匹配：必须带 ¥ / ￥ / 元 / CNY / RMB
        for (regex in strongRegexes) {
            val m = regex.find(text) ?: continue
            val rawValue = m.groupValues.getOrNull(1) ?: continue
            val cents = toCents(rawValue) ?: continue
            return AmountResult(cents, true)
        }

        // 弱匹配：锚点后窗口内、必须有两位小数，避免把「尾号1234」误判为金额
        val anchorIndex = config.quickScreenKeywords
            .mapNotNull { text.indexOf(it).takeIf { i -> i >= 0 } }
            .minOrNull() ?: return null
        val end = (anchorIndex + config.weakAmountWindow).coerceAtMost(text.length)
        if (end <= anchorIndex) return null
        val window = text.substring(anchorIndex, end)
        val weak = weakAmountRegex.find(window)?.value ?: return null
        val cents = toCents(weak) ?: return null
        return AmountResult(cents, false)
    }

    private fun determineDirection(rule: ChannelRule, text: String): String {
        val order = listOf(TxDirection.REFUND, TxDirection.INCOME, TxDirection.EXPENSE)
        for (direction in order) {
            val keywords = rule.directionRules[direction] ?: continue
            if (keywords.any { text.contains(it) }) return direction
        }
        // 兜底：跨渠道找一次
        for (other in config.channels) {
            for (direction in order) {
                val keywords = other.directionRules[direction] ?: continue
                if (keywords.any { text.contains(it) }) return direction
            }
        }
        return TxDirection.EXPENSE
    }

    private fun fallbackMerchant(channelId: String, text: String): String = when (channelId) {
        TxChannel.ALIPAY -> "支付宝"
        TxChannel.WECHAT -> "微信支付"
        TxChannel.UNIONPAY -> "云闪付"
        TxChannel.BANK -> {
            config.channels.firstOrNull { it.id == TxChannel.BANK }
                ?.bankRules?.firstOrNull { b -> text.contains(b.bank) }?.bank ?: "银行"
        }
        else -> "未知商户"
    }

    private fun extractTime(text: String, capturedAt: Long): Pair<Long, String> {
        for (regex in timeRegexes) {
            val m = regex.find(text) ?: continue
            val g = m.groupValues
            if (g.size < 5) continue
            val year: Int
            val month: Int
            val day: Int
            val hour: Int
            val minute: Int
            if (g[1].length == 4 && g.size >= 6) {
                year = g[1].toIntOrNull() ?: continue
                month = g[2].toIntOrNull() ?: continue
                day = g[3].toIntOrNull() ?: continue
                hour = g[4].toIntOrNull() ?: continue
                minute = g[5].toIntOrNull() ?: continue
            } else {
                year = Calendar.getInstance().get(Calendar.YEAR)
                month = g[1].toIntOrNull() ?: continue
                day = g[2].toIntOrNull() ?: continue
                hour = g[3].toIntOrNull() ?: continue
                minute = g[4].toIntOrNull() ?: continue
            }
            if (month !in 1..12 || day !in 1..31 || hour !in 0..23 || minute !in 0..59) continue
            val cal = Calendar.getInstance()
            cal.set(year, month - 1, day, hour, minute, 0)
            cal.set(Calendar.MILLISECOND, 0)
            return cal.timeInMillis to TxTimeSource.SCREEN
        }
        return capturedAt to TxTimeSource.INFERRED
    }

    companion object {
        private val PAREN_REGEX = Regex("[（(][^）)]*[）)]")
        private val SPACE_REGEX = Regex("\\s+")

        /** 金额转「分」，全程 BigDecimal，禁止 Float/Double */
        fun toCents(raw: String): Long? = try {
            val bd = BigDecimal(raw.replace(",", "").trim())
            if (bd.signum() < 0) null
            else bd.movePointRight(2).setScale(0, RoundingMode.HALF_UP).longValueExact()
        } catch (e: Exception) {
            null
        }

        /** 商户归一化：去括号内容、去空白、统一企业后缀 */
        fun normalizeMerchant(raw: String): String {
            var s = raw.trim()
            s = PAREN_REGEX.replace(s, "")
            s = SPACE_REGEX.replace(s, "")
            s = s.replace("有限责任公司", "有限公司")
                .replace("股份公司", "公司")
                .replace("个体工商户", "")
            return s
        }

        fun sha256Hex(input: String): String {
            val bytes = MessageDigest.getInstance("SHA-256")
                .digest(input.toByteArray(Charsets.UTF_8))
            return bytes.joinToString("") { "%02x".format(it.toInt() and 0xff) }
        }

        /** 幂等指纹：金额分 + 渠道 + 归一化商户 + UTC 分钟窗 + 卡尾号 */
        fun fingerprint(t: ParsedTransaction): String {
            val canonical = listOf(
                t.amountCents.toString(),
                t.channel,
                t.merchantNormalized,
                (t.occurredAt / 60_000L).toString(),
                t.cardLast4 ?: ""
            ).joinToString("|")
            return sha256Hex(canonical)
        }
    }
}
