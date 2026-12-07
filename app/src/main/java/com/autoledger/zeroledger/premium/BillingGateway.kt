package com.autoledger.zeroledger.premium

import android.app.Activity

enum class PurchaseUiKind { PLAY_BILLING, LICENSE_CODE }

/** 高级版支付网关抽象；play 与 cn 两个 flavor 各自提供实现 */
interface BillingGateway {
    suspend fun isPremium(): Boolean
    suspend fun restore(): Boolean
    suspend fun launchPurchase(activity: Activity): Result<Boolean>
    suspend fun activateWithCode(code: String): Result<Boolean> = Result.success(false)
    fun purchaseUiKind(): PurchaseUiKind
}
