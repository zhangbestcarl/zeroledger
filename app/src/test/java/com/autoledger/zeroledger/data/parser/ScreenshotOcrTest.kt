package com.autoledger.zeroledger.data.parser

import com.autoledger.zeroledger.data.db.TxChannel
import com.autoledger.zeroledger.data.db.TxDirection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 截图草稿抽取的回归测试。
 *
 * 背景：用户报「付款截图能识别出内容，但补记不进账」。根因是截图文本被丢给
 * 规则引擎，而规则引擎要求「锚点 + 强金额」，OCR 常把金额放在关键词之前，
 * 解析失败后只写进没有界面的候选队列。现在的契约是：
 *   - 任何一段支付页文本都必须给出 Draft（金额可能为空，但对象不空）；
 *   - 金额优先取带 ¥/元的、且排除余额/优惠上下文；
 *   - 「收款方」是我付钱给商户，不能判成收入。
 */
class ScreenshotOcrTest {

    @Test
    fun `支付宝成功页 金额在关键词之前也要取到`() {
        val text = """
            ¥25.00
            支付成功
            星巴克咖啡
            付款方式 余额宝
        """.trimIndent()
        val draft = ScreenshotOcr.draft(text)
        assertEquals(2500L, draft.amountCents)
        assertEquals(TxDirection.EXPENSE, draft.direction)
        assertEquals(TxChannel.ALIPAY, draft.channel)
        assertEquals("星巴克咖啡", draft.merchant)
        assertEquals("餐饮", draft.category)
    }

    @Test
    fun `微信付款通知没有货币符号时退回弱匹配`() {
        val text = """
            微信支付
            付款金额 12.50
            收款方 美团外卖
            支付成功
        """.trimIndent()
        val draft = ScreenshotOcr.draft(text)
        assertEquals(1250L, draft.amountCents)
        assertEquals(TxChannel.WECHAT, draft.channel)
        // 「收款方」表示我给对方付款，方向必须是支出
        assertEquals(TxDirection.EXPENSE, draft.direction)
        assertEquals("美团外卖", draft.merchant)
    }

    @Test
    fun `余额不会被当成交易金额`() {
        val text = """
            支付成功 ¥30.00
            当前余额 ¥1,200.00
        """.trimIndent()
        val draft = ScreenshotOcr.draft(text)
        assertEquals(3000L, draft.amountCents)
    }

    @Test
    fun `优惠金额不会顶掉实付金额`() {
        val text = """
            实付 ¥88.00
            已优惠 ¥12.00
        """.trimIndent()
        val draft = ScreenshotOcr.draft(text)
        assertEquals(8800L, draft.amountCents)
    }

    @Test
    fun `退款识别为收入且归入退款类别`() {
        val text = """
            退款到账
            ¥19.90 已原路退回
            商户 京东商城
        """.trimIndent()
        val draft = ScreenshotOcr.draft(text)
        assertEquals(1990L, draft.amountCents)
        assertEquals(TxDirection.INCOME, draft.direction)
        assertEquals("退款", draft.category)
    }

    @Test
    fun `没有金额时仍返回草稿 界面据此要求手填`() {
        val text = """
            支付成功
            某某小店
        """.trimIndent()
        val draft = ScreenshotOcr.draft(text)
        assertNull(draft.amountCents)
        assertFalse(draft.hasAmount)
        assertEquals("", draft.amountYuan())
    }

    @Test
    fun `金额文本带千分位也能转分`() {
        val text = "支付金额 ¥1,234.56 支付成功"
        val draft = ScreenshotOcr.draft(text)
        assertEquals(123456L, draft.amountCents)
        assertTrue(draft.hasAmount)
        assertEquals("1234.56", draft.amountYuan())
    }
}
