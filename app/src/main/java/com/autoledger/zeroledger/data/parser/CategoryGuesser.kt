package com.autoledger.zeroledger.data.parser

import com.autoledger.zeroledger.data.db.TxDirection

/**
 * 商户名 → 类别。导入的账单没有上下文，只能靠关键字。
 *
 * 放在 data 层而不是 UI 层：手动记账的即时建议、账单导入、截图识别都用同一份规则，
 * 否则同一个商户在三处会给出不同的类别，用户会当成 bug。
 */
object CategoryGuesser {

    private val RULES: List<Pair<String, Regex>> = listOf(
        "餐饮" to Regex("咖啡|奶茶|茶饮|餐|外卖|饭|面馆|火锅|烧烤|美团|饿了么|瑞幸|星巴克|肯德基|麦当劳|食堂|烘焙|零食"),
        "交通" to Regex("滴滴|打车|出租车|地铁|公交|加油|中石化|中石油|停车|高铁|铁路|12306|机票|航空|出行|单车|ETC|过路"),
        "购物" to Regex("京东|淘宝|天猫|拼多多|超市|便利|商场|优衣库|屈臣氏|百货|旗舰店|网购|唯品会|苏宁"),
        "娱乐" to Regex("电影|影城|游戏|视频|会员|演唱会|KTV|影院|腾讯视频|爱奇艺|哔哩|网易云|Steam|剧本"),
        "医疗" to Regex("医院|药房|药店|体检|挂号|口腔|诊所|医疗|卫生院"),
        "居家" to Regex("房租|物业|水电|燃气|宽带|搬家|家政|装修|家具|宜家"),
        "教育" to Regex("学费|培训|课程|书店|教育|学校|考试|驾校|知识"),
        "通讯" to Regex("话费|流量|移动|联通|电信|充值|手机费")
    )

    /** direction 传 REFUND 时直接归「退款」，避免退款被算进消费类别 */
    fun guess(merchant: String, direction: String = TxDirection.EXPENSE): String {
        if (direction == TxDirection.REFUND) return "退款"
        val text = merchant.trim()
        if (text.isEmpty()) return "其他"
        return RULES.firstOrNull { (_, regex) -> regex.containsMatchIn(text) }?.first ?: "其他"
    }
}
