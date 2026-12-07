package com.autoledger.zeroledger.data.parser

import com.autoledger.zeroledger.data.db.TxChannel
import com.autoledger.zeroledger.data.db.TxDirection
import com.autoledger.zeroledger.data.db.CaptureSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 纯 JVM 单元测试：不依赖 Android Framework */
class RuleSetTest {

    private val engine: RuleSet by lazy { RuleSet(testConfig()) }

    private fun capture(text: String, pkg: String, channel: String = TxChannel.ALIPAY): RawCapture =
        RawCapture(CaptureSource.NOTIFICATION, channel, pkg, text, 1_700_000_000_000L)

    @Test
    fun `支付宝付款成功带人民币符号`() {
        val p = engine.parse(capture("【支付宝】付款成功，向星巴克(中国)付款¥12.34", "com.eg.android.AlipayGphone"))
        assertNotNull(p)
        assertEquals(1234L, p!!.amountCents)
        assertEquals(TxDirection.EXPENSE, p.direction)
        assertEquals("星巴克", p.merchantNormalized)
        assertEquals(TxChannel.ALIPAY, p.channel)
        assertTrue(p.confidence >= 0.6f)
    }

    @Test
    fun `支付宝收款千分位金额精确到分`() {
        val p = engine.parse(capture("支付宝收款成功，收到张三转账1,234.56元", "com.eg.android.AlipayGphone"))
        assertNotNull(p)
        assertEquals(123456L, p!!.amountCents)
        assertEquals(TxDirection.INCOME, p.direction)
    }

    @Test
    fun `无千分位同种金额一致`() {
        assertEquals(123456L, RuleSet.toCents("1234.56"))
        assertEquals(123456L, RuleSet.toCents("1,234.56"))
    }

    @Test
    fun `微信已支付`() {
        val p = engine.parse(capture("微信支付 已支付¥12.34", "com.tencent.mm", TxChannel.WECHAT))
        assertNotNull(p)
        assertEquals(1234L, p!!.amountCents)
        assertEquals(TxChannel.WECHAT, p.channel)
    }

    @Test
    fun `微信转账给某人`() {
        val p = engine.parse(capture("微信支付 转账12.34元给李四", "com.tencent.mm", TxChannel.WECHAT))
        assertNotNull(p)
        assertEquals(1234L, p!!.amountCents)
        // 商户锚点未命中时回退为渠道名，不应误把「李四」当商户以外的数据
        assertTrue(p!!.merchant.isNotBlank())
    }

    @Test
    fun `工商银行短信取尾号且金额正确`() {
        val p = engine.parse(
            capture(
                "【工商银行】您尾号1234的卡12月7日10:05消费人民币12.34元，余额1000元",
                "com.android.mms", TxChannel.BANK
            )
        )
        assertNotNull(p)
        assertEquals(1234L, p!!.amountCents)
        assertEquals("1234", p.cardLast4)
        assertEquals(TxDirection.EXPENSE, p.direction)
    }

    @Test
    fun `招商银行短信千分位金额`() {
        val p = engine.parse(
            capture(
                "【招商银行】您尾号5678的账户消费支出人民币1,234.56元",
                "com.android.mms", TxChannel.BANK
            )
        )
        assertNotNull(p)
        assertEquals(123456L, p!!.amountCents)
        assertEquals("5678", p.cardLast4)
    }

    @Test
    fun `卡尾号不得被误判为金额`() {
        // 只有「尾号1234」没有货币标记也没有两位小数，必须返回 null 进候选队列
        val p = engine.parse(capture("【工商银行】您尾号1234的卡余额变动", "com.android.mms", TxChannel.BANK))
        assertNull(p)
    }

    @Test
    fun `退款方向优先于支出`() {
        val p = engine.parse(capture("【支付宝】退款成功，退回¥9.90", "com.eg.android.AlipayGphone"))
        assertNotNull(p)
        assertEquals(TxDirection.REFUND, p!!.direction)
    }

    @Test
    fun `商户归一化去括号和空白`() {
        assertEquals("星巴克有限公司", RuleSet.normalizeMerchant("星巴克 (中国) 有限公司"))
        assertEquals("某有限公司", RuleSet.normalizeMerchant("  某 有限责任公司  "))
    }

    @Test
    fun `关键词快筛命中与未命中`() {
        assertTrue(engine.quickScreen("微信支付 已支付¥12.34"))
        assertTrue(!engine.quickScreen("运营商流量提醒"))
    }

    @Test
    fun `指纹同分钟一致跨分钟不同`() {
        val base = engine.parse(capture("【支付宝】付款成功，向星巴克付款¥12.34", "com.eg.android.AlipayGphone"))!!
        val sameMinute = base.copy(occurredAt = base.occurredAt + 10_000L)
        val nextMinute = base.copy(occurredAt = base.occurredAt + 60_000L)
        assertEquals(RuleSet.fingerprint(base), RuleSet.fingerprint(sameMinute))
        assertTrue(RuleSet.fingerprint(base) != RuleSet.fingerprint(nextMinute))
    }

    private fun testConfig(): RulesConfig {
        val alipay = ChannelRule(
            id = TxChannel.ALIPAY,
            packageNames = listOf("com.eg.android.AlipayGphone"),
            anchors = listOf("付款成功", "支付成功", "收款成功", "转账成功", "退款成功"),
            directionRules = mapOf(
                TxDirection.REFUND to listOf("退款成功", "退回"),
                TxDirection.INCOME to listOf("收款成功", "收到"),
                TxDirection.EXPENSE to listOf("付款成功", "支付成功", "已支付")
            ),
            merchantAnchors = listOf("向(.+?)付款", "收到(.+?)转账")
        )
        val wechat = ChannelRule(
            id = TxChannel.WECHAT,
            packageNames = listOf("com.tencent.mm"),
            anchors = listOf("微信支付", "已支付", "转账", "收款成功"),
            directionRules = mapOf(
                TxDirection.REFUND to listOf("退款成功"),
                TxDirection.INCOME to listOf("收款成功"),
                TxDirection.EXPENSE to listOf("已支付", "转账")
            ),
            merchantAnchors = listOf("转账.+?给(.+)")
        )
        val bank = ChannelRule(
            id = TxChannel.BANK,
            packageNames = listOf("com.android.mms"),
            anchors = listOf("工商银行", "招商银行", "消费", "支出", "转出"),
            directionRules = mapOf(
                TxDirection.REFUND to listOf("退款"),
                TxDirection.INCOME to listOf("收入", "转入"),
                TxDirection.EXPENSE to listOf("消费", "支出", "转出")
            ),
            merchantAnchors = listOf("商户[:：]?\\s*(.+)"),
            bankRules = listOf(
                com.autoledger.zeroledger.data.parser.BankRule("工商银行", listOf("消费"), "尾号([0-9]{4})", "人民币"),
                com.autoledger.zeroledger.data.parser.BankRule("招商银行", listOf("消费"), "尾号([0-9]{4})", "人民币")
            )
        )
        return RulesConfig(
            weakAmountWindow = 12,
            strongAmountPatterns = listOf(
                "(?:¥|￥|CNY|RMB)\\s*([0-9]{1,3}(?:,[0-9]{3})*(?:\\.\\d{1,2})?|[0-9]+(?:\\.\\d{1,2})?)",
                "([0-9]{1,3}(?:,[0-9]{3})*(?:\\.\\d{1,2})?|[0-9]+(?:\\.\\d{1,2})?)\\s*元"
            ),
            quickScreenKeywords = listOf("支付成功", "转账成功", "付款成功", "已支付", "交易成功", "收款成功", "退款成功"),
            channels = listOf(alipay, wechat, bank),
            categories = listOf(
                CategoryRule("餐饮", listOf("星巴克")),
                CategoryRule("其他", emptyList())
            )
        )
    }
}
