package com.autoledger.zeroledger.premium

import android.app.Activity
import android.content.Context
import com.android.billingclient.api.AcknowledgePurchaseParams
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.PurchasesUpdatedListener
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import com.android.billingclient.api.queryProductDetails
import com.android.billingclient.api.queryPurchasesAsync
import com.autoledger.zeroledger.data.db.EntitlementDao
import com.autoledger.zeroledger.data.db.EntitlementEntity
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/** play flavor：Google Play Billing 一次性商品「终身高级版」 */
@Singleton
class PlayBillingGateway @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dao: EntitlementDao
) : BillingGateway {

    private var client: BillingClient? = null

    private suspend fun ensureClient(): BillingClient {
        client?.takeIf { it.isReady }?.let { return it }

        val listener = PurchasesUpdatedListener { result, purchases ->
            if (result.responseCode != BillingClient.BillingResponseCode.OK || purchases == null) return@PurchasesUpdatedListener
            purchases.forEach { purchase ->
                if (PRODUCT_ID in purchase.products &&
                    purchase.purchaseState == Purchase.PurchaseState.PURCHASED
                ) {
                    CoroutineScope(Dispatchers.IO).launch {
                        dao.save(
                            EntitlementEntity(
                                key = "premium",
                                active = true,
                                source = "PLAY_BILLING",
                                activatedAt = System.currentTimeMillis(),
                                expiresAt = null // 终身
                            )
                        )
                        if (!purchase.isAcknowledged) {
                            val params = AcknowledgePurchaseParams.newBuilder()
                                .setPurchaseToken(purchase.purchaseToken)
                                .build()
                            client?.acknowledgePurchase(params) { }
                        }
                    }
                }
            }
        }

        val newClient = BillingClient.newBuilder(context)
            .setListener(listener)
            .enablePendingPurchases()
            .build()

        val connected = CompletableDeferred<Boolean>()
        newClient.startConnection(object : BillingClientStateListener {
            override fun onBillingSetupFinished(result: BillingResult) {
                connected.complete(result.responseCode == BillingClient.BillingResponseCode.OK)
            }
            override fun onBillingServiceDisconnected() {
                connected.complete(false)
            }
        })
        if (!connected.await()) throw IllegalStateException("Billing 服务连接失败")
        client = newClient
        return newClient
    }

    override suspend fun isPremium(): Boolean {
        if (dao.get("premium")?.active == true) return true
        return restore()
    }

    override suspend fun restore(): Boolean = withContext(Dispatchers.IO) {
        val c = runCatching { ensureClient() }.getOrElse { return@withContext false }
        val params = QueryPurchasesParams.newBuilder()
            .setProductType(BillingClient.ProductType.INAPP)
            .build()
        val result = c.queryPurchasesAsync(params)
        if (result.billingResult.responseCode != BillingClient.BillingResponseCode.OK) {
            return@withContext false
        }
        val hit = result.purchasesList.any {
            PRODUCT_ID in it.products && it.purchaseState == Purchase.PurchaseState.PURCHASED
        }
        if (hit) {
            dao.save(
                EntitlementEntity("premium", true, "PLAY_BILLING", System.currentTimeMillis(), null)
            )
        }
        hit
    }

    override suspend fun launchPurchase(activity: Activity): Result<Boolean> = runCatching {
        val c = ensureClient()
        val queryParams = QueryProductDetailsParams.newBuilder()
            .setProductList(
                listOf(
                    QueryProductDetailsParams.Product.newBuilder()
                        .setProductId(PRODUCT_ID)
                        .setProductType(BillingClient.ProductType.INAPP)
                        .build()
                )
            )
            .build()
        val queryResult = c.queryProductDetails(queryParams)
        // productDetailsList 是可空的：请求失败时为 null，直接 firstOrNull() 会 NPE
        if (queryResult.billingResult.responseCode != BillingClient.BillingResponseCode.OK) {
            throw IllegalStateException(
                "查询商品失败(${queryResult.billingResult.responseCode})：${queryResult.billingResult.debugMessage}"
            )
        }
        val details = queryResult.productDetailsList?.firstOrNull()
            ?: throw IllegalStateException("Play 控制台未配置商品 $PRODUCT_ID")
        val flowParams = BillingFlowParams.newBuilder()
            .setProductDetailsParamsList(
                listOf(
                    BillingFlowParams.ProductDetailsParams.newBuilder()
                        .setProductDetails(details)
                        .build()
                )
            )
            .build()
        c.launchBillingFlow(activity, flowParams)
        true
    }

    override fun purchaseUiKind(): PurchaseUiKind = PurchaseUiKind.PLAY_BILLING

    companion object {
        const val PRODUCT_ID = "premium_lifetime"
    }
}
