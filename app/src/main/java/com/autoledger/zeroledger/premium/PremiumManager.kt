package com.autoledger.zeroledger.premium

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 全功能免费。
 *
 * 历史版本里这里承担高级版门禁与支付网关，现在产品决策改为「取消功能分级、
 * 所有内容免费开放」，因此不再读取授权表、不再依赖任何支付 SDK。
 * 类名保留仅为兼容既有注入点，observePremium() 恒为 true。
 */
@Singleton
class PremiumManager @Inject constructor() {
    fun observePremium(): Flow<Boolean> = flowOf(true)

    suspend fun isPremium(): Boolean = true
}
