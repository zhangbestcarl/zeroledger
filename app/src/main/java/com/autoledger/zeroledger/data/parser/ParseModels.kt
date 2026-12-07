package com.autoledger.zeroledger.data.parser

/**
 * 采集层交给解析层的纯数据对象。刻意不持有 Bitmap / Context，
 * 方便在纯 JVM 单元测试里直接构造。
 */
data class RawCapture(
    val source: String,
    val channel: String,
    val packageName: String,
    val text: String,
    val capturedAt: Long,
    val cardLast4Hint: String? = null
)

data class ParsedTransaction(
    val amountCents: Long,
    val direction: String,
    val merchant: String,
    val merchantNormalized: String,
    val channel: String,
    val cardLast4: String?,
    val occurredAt: Long,
    val timeSource: String,
    val category: String,
    val categorySource: String,
    val confidence: Float,
    val rawText: String,
    val sourceChannel: String
)
