package com.autoledger.zeroledger.data.crypto

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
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
    private val prefsName = "zeroledger_keystore_wrap"
    private val wrappedKey = "db_passphrase"

    fun getOrCreatePassphrase(): ByteArray {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (!keyStore.containsAlias(alias)) {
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

        val key = keyStore.getKey(alias, null) as SecretKey
        val prefs = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val stored = prefs.getString(wrappedKey, null)

        if (stored == null) {
            val passphrase = ByteArray(32).also { SecureRandom().nextBytes(it) }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val blob = cipher.iv + cipher.doFinal(passphrase)
            prefs.edit()
                .putString(wrappedKey, Base64.encodeToString(blob, Base64.NO_WRAP))
                .apply()
            return passphrase
        }

        val blob = Base64.decode(stored, Base64.NO_WRAP)
        val iv = blob.copyOfRange(0, 12)
        val ciphertext = blob.copyOfRange(12, blob.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
        return cipher.doFinal(ciphertext)
    }
}
