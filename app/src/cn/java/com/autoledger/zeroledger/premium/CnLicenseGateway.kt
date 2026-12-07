package com.autoledger.zeroledger.premium

import android.app.Activity
import com.autoledger.zeroledger.BuildConfig
import com.autoledger.zeroledger.data.db.EntitlementDao
import com.autoledger.zeroledger.data.db.EntitlementEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import javax.inject.Inject
import javax.inject.Singleton

/**
 * cn flavor：联网授权码激活。收款在 App 外完成，用户输入授权码后
 * 向 LICENSE_ENDPOINT 做一次校验（唯一联网业务路径），结果缓存本地。
 * 上线前需替换 BuildConfig.LICENSE_ENDPOINT 为你自己的服务。
 */
@Singleton
class CnLicenseGateway @Inject constructor(
    private val dao: EntitlementDao
) : BillingGateway {

    override suspend fun isPremium(): Boolean = dao.get("premium")?.active == true

    override suspend fun restore(): Boolean = isPremium()

    override suspend fun launchPurchase(activity: Activity): Result<Boolean> =
        Result.success(false) // UI 层展示授权码输入框

    override fun purchaseUiKind(): PurchaseUiKind = PurchaseUiKind.LICENSE_CODE

    override suspend fun activateWithCode(code: String): Result<Boolean> =
        withContext(Dispatchers.IO) {
            runCatching {
                if (code.isBlank()) return@runCatching false
                val connection = URL(BuildConfig.LICENSE_ENDPOINT).openConnection() as HttpURLConnection
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.connectTimeout = 8000
                connection.readTimeout = 8000
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                connection.outputStream.use { stream ->
                    stream.write(JSONObject().put("code", code.trim()).toString().toByteArray(Charsets.UTF_8))
                }
                val ok = connection.responseCode == 200
                connection.disconnect()
                if (ok) {
                    dao.save(
                        EntitlementEntity("premium", true, "LICENSE_CODE", System.currentTimeMillis(), null)
                    )
                }
                ok
            }
        }
}
