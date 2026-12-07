package com.autoledger.zeroledger.data.parser

import android.content.Context
import com.autoledger.zeroledger.data.db.RuleOverrideEntity
import dagger.hilt.android.qualifiers.ApplicationContext
import org.json.JSONArray
import javax.inject.Inject
import javax.inject.Singleton

/** Android 侧包装：负责加载 assets/rules.json，并把用户覆盖合并进规则表 */
@Singleton
class RuleEngine @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val baseConfig: RulesConfig by lazy {
        val json = context.assets.open("rules.json").bufferedReader().use { it.readText() }
        RulesConfig.fromJson(json)
    }

    fun currentConfig(overrides: List<RuleOverrideEntity> = emptyList()): RulesConfig {
        if (overrides.isEmpty()) return baseConfig
        var config = baseConfig
        for (o in overrides) {
            val keywords = runCatching {
                val arr = JSONArray(o.keywordsJson)
                (0 until arr.length()).map { arr.getString(it) }
            }.getOrDefault(emptyList())
            if (keywords.isEmpty()) continue

            config = when (o.ruleType) {
                "AMOUNT" -> config.copy(strongAmountPatterns = config.strongAmountPatterns + keywords)
                "KEYWORD" -> config.copy(quickScreenKeywords = config.quickScreenKeywords + keywords)
                "CATEGORY" -> {
                    val updated = config.categories.toMutableList()
                    val idx = updated.indexOfFirst { it.name == o.packageName }
                    if (idx >= 0) {
                        val old = updated[idx]
                        updated[idx] = old.copy(keywords = old.keywords + keywords)
                    } else {
                        updated.add(CategoryRule(o.packageName, keywords))
                    }
                    config.copy(categories = updated)
                }
                "MERCHANT" -> {
                    val updated = config.channels.toMutableList()
                    val idx = updated.indexOfFirst { it.id == o.packageName }
                    if (idx >= 0) {
                        val old = updated[idx]
                        updated[idx] = old.copy(merchantAnchors = old.merchantAnchors + keywords)
                    }
                    config.copy(channels = updated)
                }
                else -> config
            }
        }
        return config
    }

    // 无用户覆盖时复用同一个 RuleSet，避免高频入库反复编译正则
    private val baseRuleSet: RuleSet by lazy { RuleSet(baseConfig) }

    fun quickScreen(text: String): Boolean = baseRuleSet.quickScreen(text)

    fun parse(raw: RawCapture, overrides: List<RuleOverrideEntity> = emptyList()): ParsedTransaction? =
        if (overrides.isEmpty()) baseRuleSet.parse(raw)
        else RuleSet(currentConfig(overrides)).parse(raw)
}
