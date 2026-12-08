package com.autoledger.zeroledger.data.io

import com.autoledger.zeroledger.data.db.TxChannel
import com.autoledger.zeroledger.data.db.TxDirection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 账单导入的回归测试。
 *
 * 这几个用例对应线上真实出现过的"CSV 导不进去"，每一条都是曾经必现的失败：
 *  - 支付宝导出是 GBK，按 UTF-8 读会乱码；
 *  - 表头在第 5 行（前 4 行是说明），原来把首行当表头；
 *  - 列名是全角括号「金额（元）」，只匹配半角会导致金额列找不到；
 *  - 「不计收支」「交易关闭」的行不能入账。
 * 编码/表头/列名任一环节回归，测试就会红，不用等用户反馈。
 */
class BillCsvImportTest {

    private fun alipayGbkBytes(): ByteArray {
        val text = buildString {
            append("支付宝交易记录明细查询\n")
            append("账号:[test@example.com]\n")
            append("起始日期:[2026-11-01 00:00:00]    终止日期:[2026-11-30 23:59:59]\n")
            append("---------------------------------交易记录明细列表------------------------------------\n")
            append("交易号,商家订单号,交易创建时间,付款时间,最近修改时间,交易来源地,类型,交易对方,商品名称,金额（元）,收/支,交易状态\n")
            append("2026110122001,T1,2026-11-01 12:30:45,2026-11-01 12:30:50,2026-11-01 12:30:50,其他,即时到账,星巴克咖啡,拿铁,32.00,支出,交易成功\n")
            append("2026110222002,T2,2026-11-02 09:10:00,2026-11-02 09:10:00,2026-11-02 09:10:00,其他,即时到账,某某科技有限公司,工资,8000.00,收入,交易成功\n")
            append("2026110322003,T3,2026-11-03 10:00:00,2026-11-03 10:00:00,2026-11-03 10:00:00,其他,转账,余额宝,转入,500.00,不计收支,交易成功\n")
            append("2026110422004,T4,2026-11-04 10:00:00,2026-11-04 10:00:00,2026-11-04 10:00:00,其他,即时到账,退款商户,订单,20.00,支出,交易关闭\n")
        }
        return text.toByteArray(charset("GB18030"))
    }

    private fun wechatUtf8Bytes(): ByteArray {
        val text = buildString {
            append("微信支付账单明细\n")
            repeat(8) { append("微信昵称：[用户$it]\n") }
            append("起始时间：[2026-01-01 00:00:00] 终止时间：[2026-01-31 23:59:59]\n")
            append("导出类型：[全部]\n")
            repeat(4) { append("导出时间：[2026-02-01 10:00:0$it]\n") }
            append("共 3 笔记录\n")
            append("----------------------微信支付账单明细列表--------------------\n")
            append("交易时间,交易类型,交易对方,商品,收/支,金额(元),支付方式,当前状态,交易单号,商户单号,备注\n")
            append("2026-01-05 08:12:00,商户消费,瑞幸咖啡,生椰拿铁,支出,¥19.90,零钱,支付成功,4200001111,M111,/\n")
            append("2026-01-06 20:00:00,微信红包,张三,/,收入,200.00,零钱,已存入零钱,100005,/,/\n")
            append("2026-01-07 12:00:00,转账,李四,/,/,50.00,零钱,已收钱,100006,/,/\n")
        }
        return text.toByteArray(Charsets.UTF_8)
    }

    @Test
    fun `GBK 编码 + 表头不在首行的支付宝账单可以解析`() {
        val result = BillParser.parseBytes(alipayGbkBytes(), BillParser.AUTO_CHANNEL)

        assertEquals("CSV", result.format)
        assertEquals(4, result.headerRow)
        assertTrue("表头行应当被识别出来", result.ok)

        // 5 条数据行中，转账（不计收支）与已关闭各跳 1 条
        assertEquals(2, result.rows.size)
        assertEquals(2, result.skippedRows)

        val expense = result.rows[0]
        assertEquals(3200L, expense.amountCents)
        assertEquals(TxDirection.EXPENSE, expense.direction)
        assertEquals("星巴克咖啡", expense.merchant)
        assertEquals("2026110122001", expense.externalId)

        val income = result.rows[1]
        assertEquals(800000L, income.amountCents)
        assertEquals(TxDirection.INCOME, income.direction)
    }

    @Test
    fun `渠道自动识别能从文件前言判断出支付宝`() {
        val result = BillParser.parseBytes(alipayGbkBytes(), BillParser.AUTO_CHANNEL)
        assertTrue(result.rows.isNotEmpty())
        assertTrue(result.rows.all { it.channel == TxChannel.ALIPAY })
    }

    @Test
    fun `微信账单跳过十几行说明并能按支付方式判定渠道`() {
        val result = BillParser.parseBytes(wechatUtf8Bytes(), BillParser.AUTO_CHANNEL)

        assertEquals("UTF-8", result.encoding)
        assertEquals(17, result.headerRow)
        assertEquals(2, result.rows.size)
        assertEquals(1, result.skippedRows) // 收/支为 "/" 的转账记录

        val first = result.rows[0]
        assertEquals(1990L, first.amountCents)
        assertEquals(TxDirection.EXPENSE, first.direction)
        assertEquals(TxChannel.WECHAT, first.channel) // 「零钱」判定为微信

        assertEquals(TxDirection.INCOME, result.rows[1].direction)
        assertEquals(20000L, result.rows[1].amountCents)
    }

    @Test
    fun `千分位与货币符号不会影响金额解析`() {
        val text = buildString {
            append("交易时间,交易对方,金额(元),收/支\n")
            append("2026-03-01 10:00:00,装修公司,\"¥12,345.60\",支出\n")
        }
        val result = BillParser.parseText(text, TxChannel.ALIPAY)
        assertEquals(1, result.rows.size)
        assertEquals(1_234_560L, result.rows[0].amountCents)
    }

    @Test
    fun `没有表头的文件返回空结果而不是乱入库`() {
        val text = "这不是账单文件\n随便两行\n"
        val result = BillParser.parseText(text, TxChannel.ALIPAY)
        assertEquals(-1, result.headerRow)
        assertTrue(result.rows.isEmpty())
    }
}
