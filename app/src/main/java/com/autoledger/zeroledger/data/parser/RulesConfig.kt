package com.autoledger.zeroledger.data.parser

import org.json.JSONArray
import org.json.JSONObject

data class BankRule(
    val bank: String,
    val anchors: List<String>,
    val cardPattern: String,
    val amountPrefix: String
)

data class ChannelRule(
    val id: String,
    val packageNames: List<String>,
    val anchors: List<String>,
    val directionRules: Map<String, List<String>>,
    val merchantAnchors: List<String>,
    val bankRules: List<BankRule> = emptyList()
)

data class CategoryRule(val name: String, val keywords: List<String>)

/**
 * 规则表的纯数据表示。fromJson 只在 Android 运行时调用；
 * 单元测试可直接构造本对象，不依赖 org.json / Android Framework。
 */
data class RulesConfig(
    val weakAmountWindow: Int = 12,
    val strongAmountPatterns: List<String> = emptyList(),
    val quickScreenKeywords: List<String> = emptyList(),
    val channels: List<ChannelRule> = emptyList(),
    val categories: List<CategoryRule> = emptyList()
) {
    companion object {
        fun fromJson(json: String): RulesConfig {
            val root = JSONObject(json)

            fun strings(arr: JSONArray?): List<String> =
                if (arr == null) emptyList() else (0 until arr.length()).map { arr.getString(it) }

            val channels = root.optJSONArray("channels")?.let { arr ->
                (0 until arr.length()).map { i ->
                    val c = arr.getJSONObject(i)
                    val dirObj = c.optJSONObject("directionRules")
                    val dirs = mutableMapOf<String, List<String>>()
                    dirObj?.let { o ->
                        val itr = o.keys()
                        while (itr.hasNext()) {
                            val key = itr.next()
                            dirs[key] = strings(o.optJSONArray(key))
                        }
                    }
                    val banks = c.optJSONArray("bankRules")?.let { ba ->
                        (0 until ba.length()).map { j ->
                            val b = ba.getJSONObject(j)
                            BankRule(
                                bank = b.optString("bank"),
                                anchors = strings(b.optJSONArray("anchors")),
                                cardPattern = b.optString("cardPattern"),
                                amountPrefix = b.optString("amountPrefix")
                            )
                        }
                    } ?: emptyList()

                    ChannelRule(
                        id = c.optString("id"),
                        packageNames = strings(c.optJSONArray("packageNames")),
                        anchors = strings(c.optJSONArray("anchors")),
                        directionRules = dirs,
                        merchantAnchors = strings(c.optJSONArray("merchantAnchors")),
                        bankRules = banks
                    )
                }
            } ?: emptyList()

            val categories = root.optJSONArray("categories")?.let { arr ->
                (0 until arr.length()).map { i ->
                    val c = arr.getJSONObject(i)
                    CategoryRule(c.optString("name"), strings(c.optJSONArray("keywords")))
                }
            } ?: emptyList()

            return RulesConfig(
                weakAmountWindow = root.optInt("weakAmountWindow", 12),
                strongAmountPatterns = strings(root.optJSONArray("strongAmountPatterns")),
                quickScreenKeywords = strings(root.optJSONArray("quickScreenKeywords")),
                channels = channels,
                categories = categories
            )
        }
    }
}
