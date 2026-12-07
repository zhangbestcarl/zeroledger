package com.autoledger.zeroledger.data.crypto

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 数据库口令派生：
 * Android Keystore 内生成不可导出的 AES-256 密钥，用它包裹一个随机 32 字节口令；
 * 密文（IV+密文）存本地 SharedPreferences。口令只在运行时解密到内存，交给 SQLCipher。
 *
 * 默认不绑定生物识别：否则锁屏状态下 WorkManager 无法解密数据库。
 */
@Singleton
class KeyManager @Inject constructor(@ApplicationContext private val context: Context) {

    private val alias = "zeroledger_db_wrap_v1"

    fun getOrCreatePassphrase(): ByteArray {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (!keyStore.containsAlias(alias)) {
            createKey(keyStore)
        }

        val key = runCatching { keyStore.getKey(alias, null) as SecretKey }.getOrElse { ex ->
            // 密钥存在但取不出来（例如系统判定密钥已失效）：删掉重建，不能让它一直抛
            Log.w(TAG, "读取 Keystore 密钥失败，重建", ex)
            runCatching { keyStore.deleteEntry(alias) }
            createKey(keyStore)
            keyStore.getKey(alias, null) as SecretKey
        }
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val stored = prefs.getString(WRAPPED_KEY, null)

        if (stored == null) return store(prefs, key)

        val decrypted = runCatching { decrypt(stored, key) }
        if (decrypted.isSuccess) return decrypted.getOrThrow()

        // 走到这里说明「密文还在、密钥换了」——最典型的场景是系统备份还原或用户清除了凭据：
        // SharedPreferences 跟着备份回迁了，但 Keystore 里的 AES 密钥不出设备、已经没了。
        // 原口语义上永久丢失，旧密文解不开。此时必须重新生成口令并标记出来，
        // 由数据库层把解不开的旧库文件删掉重建；否则每次启动都会在解密处抛异常。
        Log.w(TAG, "口令密文无法解密（Keystore 密钥已更换），重新生成口令", decrypted.exceptionOrNull())
        createKeyIfMissing(keyStore)
        val fresh = store(prefs, keyStore.getKey(alias, null) as SecretKey)
        prefs.edit().putBoolean(REGENERATED_FLAG, true).apply()
        return fresh
    }

    private fun createKey(keyStore: KeyStore) {
        val spec = KeyGenParameterSpec.Builder(
            alias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setUserAuthenticationRequired(false)
            .build()
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(spec)
        generator.generateKey()
    }

    private fun createKeyIfMissing(keyStore: KeyStore) {
        if (!keyStore.containsAlias(alias)) createKey(keyStore)
    }

    /** 生成随机口令并用 Keystore 密钥包裹后落盘 */
    private fun store(prefs: android.content.SharedPreferences, key: SecretKey): ByteArray {
        val passphrase = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val blob = cipher.iv + cipher.doFinal(passphrase)
        prefs.edit()
            .putString(WRAPPED_KEY, Base64.encodeToString(blob, Base64.NO_WRAP))
            .apply()
        return passphrase
    }

    private fun decrypt(stored: String, key: SecretKey): ByteArray {
        val blob = Base64.decode(stored, Base64.NO_WRAP)
        val iv = blob.copyOfRange(0, 12)
        val ciphertext = blob.copyOfRange(12, blob.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
        return cipher.doFinal(ciphertext)
    }

    companion object {
        const val TAG = "KeyManager"

        /** 与包内其他模块共享的存储位置：数据库层要读 REGENERATED_FLAG 决定是否重建 */
        const val PREFS_NAME = "zeroledger_keystore_wrap"
        const val WRAPPED_KEY = "db_passphrase"

        /** 口令被重置过 → 旧库文件已经解不开了，必须先删再建 */
        const val REGENERATED_FLAG = "passphrase_regenerated"
    }
}
