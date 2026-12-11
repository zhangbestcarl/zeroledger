package com.autoledger.zeroledger.data.io

import com.autoledger.zeroledger.data.db.TxChannel
import com.autoledger.zeroledger.data.db.TxDirection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 备份恢复的回归测试。
 *
 * 为什么值得单测：导出一直在、恢复曾经不存在。恢复这段一旦回归，
 * 用户换机时就会「备份在手却装不回去」，而且只有在真机上卸载重装后才发现。
 * 这里锁住三件事：导出格式能被自己读懂、方向/类别不被丢失、错误密码被拒。
 */
class BackupRestoreTest {

    private val header = "\uFEFF时间,方向,金额(元),商户,渠道,类别,状态,置信度,来源\n"

    private fun sampleCsv(): String = header +
        "\"2026-12-01 12:30:45\",\"EXPENSE\",\"32.50\",\"星巴克咖啡\",\"ALIPAY\",\"餐饮\",\"CONFIRMED\",\"0.9\",\"NOTIFICATION\"\n" +
        "\"2026-12-02 09:00:00\",\"INCOME\",\"8000.00\",\"某某科技有限公司\",\"BANK\",\"工资\",\"CONFIRMED\",\"1.0\",\"MANUAL\"\n" +
        "\"2026-12-03 10:00:00\",\"REFUND\",\"19.90\",\"京东商城\",\"ALIPAY\",\"退款\",\"PENDING\",\"0.55\",\"SCREEN\"\n"

    private fun fmt(ts: Long): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).format(Date(ts))

    @Test
    fun `能读懂自己导出的九列格式`() {
        val rows = BackupCsv.parse(sampleCsv())
        assertEquals(3, rows.size)
        assertEquals("2026-12-01 12:30:45", fmt(rows[0].occurredAt))
        assertEquals(3250L, rows[0].amountCents)
        assertEquals("星巴克咖啡", rows[0].merchant)
        assertEquals("餐饮", rows[0].category)
    }

    @Test
    fun `收入与退款的方向不会被写成支出`() {
        val rows = BackupCsv.parse(sampleCsv())
        assertEquals(TxDirection.INCOME, rows[1].direction)
        assertEquals(TxDirection.REFUND, rows[2].direction)
        assertEquals(TxChannel.BANK, rows[1].channel)
    }

    @Test
    fun `待确认状态被保留`() {
        val rows = BackupCsv.parse(sampleCsv())
        assertEquals("PENDING", rows[2].status)
        assertTrue(rows[2].confidence < 0.6f)
    }

    @Test
    fun `加解密往返一致`() {
        val plain = sampleCsv()
        val blob = SecureBackup.seal(plain.toByteArray(Charsets.UTF_8), "zl-backup-pw")
        val back = String(SecureBackup.open(blob, "zl-backup-pw"), Charsets.UTF_8)
        assertEquals(plain, back)
        assertEquals(3, BackupCsv.parse(back).size)
    }

    @Test
    fun `密码错误必须被拒绝 而不是解出半截乱码`() {
        val blob = SecureBackup.seal(sampleCsv().toByteArray(Charsets.UTF_8), "zl-backup-pw")
        var threw = false
        try {
            SecureBackup.open(blob, "wrong-password")
        } catch (e: Exception) {
            threw = true
        }
        assertTrue("GCM 校验必须拒绝错误密码", threw)
    }

    @Test
    fun `不是备份文件时给出可读提示`() {
        val bogus = ByteArray(64) { 0x41 }
        var message: String? = null
        try {
            SecureBackup.open(bogus, "zl-backup-pw")
        } catch (e: IllegalArgumentException) {
            message = e.message
        }
        assertTrue("应提示不是零账备份", message?.contains("备份") == true)
    }
}
