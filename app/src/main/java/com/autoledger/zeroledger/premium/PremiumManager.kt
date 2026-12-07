package com.autoledger.zeroledger.premium

import android.app.Activity
import com.autoledger.zeroledger.data.db.EntitlementDao
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

/** 功能门禁：高级版功能全部通过这里判断 */
@Singleton
class PremiumManager @Inject constructor(
    private val gateway: BillingGateway,
    private val dao: EntitlementDao
) {
    fun observePremium(): Flow<Boolean> = dao.observe("premium").map { e ->
        e?.active == true && (e.expiresAt == null || e.expiresAt!! > System.currentTimeMillis())
    }

    suspend fun isPremium(): Boolean = gateway.isPremium()
    suspend fun restore(): Boolean = gateway.restore()
    suspend fun launchPurchase(activity: Activity): Result<Boolean> = gateway.launchPurchase(activity)
    suspend fun activateWithCode(code: String): Result<Boolean> = gateway.activateWithCode(code)
    fun purchaseUiKind(): PurchaseUiKind = gateway.purchaseUiKind()
}
