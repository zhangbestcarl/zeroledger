package com.autoledger.zeroledger.data.io

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * 导出备份的口令加密容器。
 *
 * 为什么不用 zip 密码：JDK/Android 自带的 ZipCrypto 是已知可被明文攻击的弱算法，
 * AES-256 的 zip 又不是标准库能写的。这里直接用 PBKDF2 + AES-GCM，
 * 格式自描述，桌面端能用任何语言复算（见 scripts/decrypt_backup.py）。
 *
 * 文件布局（十进制字节数）：
 *   magic[4] = "ZLB1" | salt[16] | iv[12] | iterations[4, 大端] | GCM 密文+tag
 * 头部不含任何明文账目信息，忘记密码时无法恢复——这是设计取舍，不是缺陷。
 */
object SecureBackup {

    private val MAGIC = byteArrayOf(0x5A, 0x4C, 0x42, 0x31) // "ZLB1"
    const val FILE_EXT = "zlb"
    const val MIN_PASSWORD_LENGTH = 6

    private const val SALT_SIZE = 16
    private const val IV_SIZE = 12
    private const val TAG_BITS = 128
    private const val KEY_BITS = 256
    /** OWASP 2023 对 PBKDF2-HMAC-SHA256 的建议下限量级；手机上约 200~400ms，可接受 */
    private const val DEFAULT_ITERATIONS = 210_000

    private const val HEADER_SIZE = 4 + SALT_SIZE + IV_SIZE + 4

    fun isValidPassword(password: String): Boolean = password.length >= MIN_PASSWORD_LENGTH

    /** 加密封装；调用方负责在用完后把返回的明文数组清零 */
    fun seal(plain: ByteArray, password: String): ByteArray {
        require(isValidPassword(password)) { "备份密码至少 $MIN_PASSWORD_LENGTH 位" }
        val salt = ByteArray(SALT_SIZE).also { SecureRandom().nextBytes(it) }
        val key = derive(password, salt, DEFAULT_ITERATIONS)
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"))
            val iv = cipher.iv
            require(iv.size == IV_SIZE) { "非预期的 GCM IV 长度 ${iv.size}" }
            val body = cipher.doFinal(plain)
            ByteArrayOutputStream(HEADER_SIZE + body.size).use { out ->
                out.write(MAGIC)
                out.write(salt)
                out.write(iv)
                out.write(ByteBuffer.allocate(4).putInt(DEFAULT_ITERATIONS).array())
                out.write(body)
                // use{} 的返回值就是密封结果；漏掉这一行会上报 "expected ByteArray, actual Unit"
                out.toByteArray()
            }
        } finally {
            key.fill(0)
        }
    }

    /** 解密；密码错误会抛 AEADBadTagException（GCM 自带完整性校验，不存在"解出半截乱码"） */
    fun open(blob: ByteArray, password: String): ByteArray {
        require(blob.size > HEADER_SIZE) { "备份文件不完整" }
        require(blob.copyOfRange(0, 4).contentEquals(MAGIC)) { "不是零账的备份文件" }

        var offset = 4
        val salt = blob.copyOfRange(offset, offset + SALT_SIZE); offset += SALT_SIZE
        val iv = blob.copyOfRange(offset, offset + IV_SIZE); offset += IV_SIZE
        val iterations = ByteBuffer.wrap(blob, offset, 4).int; offset += 4
        val body = blob.copyOfRange(offset, blob.size)

        val key = derive(password, salt, iterations)
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, iv))
            cipher.doFinal(body)
        } finally {
            key.fill(0)
            salt.fill(0)
        }
    }

    private fun derive(password: String, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(password.toCharArray(), salt, iterations, KEY_BITS)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }
}
