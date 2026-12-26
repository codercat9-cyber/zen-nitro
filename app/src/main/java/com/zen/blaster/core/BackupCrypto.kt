package com.zen.blaster.core

import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

// ============================================================================
//  Шифрование бэкапов паролем (стандартный JDK: AES-256-GCM + PBKDF2-HMAC-SHA256).
//  Формат: "ZNB1"(4) | salt(16) | iv(12) | ciphertext+tag.
// ============================================================================
object BackupCrypto {
    private val MAGIC = byteArrayOf('Z'.code.toByte(), 'N'.code.toByte(), 'B'.code.toByte(), '1'.code.toByte())
    private const val SALT_LEN = 16
    private const val IV_LEN = 12
    private const val TAG_BITS = 128
    private const val KEY_BITS = 256
    private const val ITERATIONS = 210_000

    fun isEncrypted(data: ByteArray): Boolean =
        data.size >= MAGIC.size + SALT_LEN + IV_LEN + 16 &&
            data[0] == MAGIC[0] && data[1] == MAGIC[1] && data[2] == MAGIC[2] && data[3] == MAGIC[3]

    private fun deriveKey(password: CharArray, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(password, salt, ITERATIONS, KEY_BITS)
        return try {
            val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            SecretKeySpec(factory.generateSecret(spec).encoded, "AES")
        } finally {
            spec.clearPassword()
        }
    }

    fun encrypt(plaintext: ByteArray, password: String): ByteArray {
        require(password.isNotBlank()) { "Пароль для шифрования не должен быть пустым" }
        val rng = SecureRandom()
        val salt = ByteArray(SALT_LEN).also(rng::nextBytes)
        val iv = ByteArray(IV_LEN).also(rng::nextBytes)
        val key = deriveKey(password.toCharArray(), salt)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        cipher.updateAAD(MAGIC)
        val ct = cipher.doFinal(plaintext)
        return ByteBuffer.allocate(MAGIC.size + SALT_LEN + IV_LEN + ct.size)
            .put(MAGIC).put(salt).put(iv).put(ct).array()
    }

    fun decrypt(blob: ByteArray, password: String): ByteArray {
        require(isEncrypted(blob)) { "Файл не является зашифрованным бэкапом Zen Nitro" }
        require(password.isNotBlank()) { "Введите пароль для расшифровки бэкапа" }
        val buf = ByteBuffer.wrap(blob)
        val header = ByteArray(MAGIC.size).also(buf::get)
        val salt = ByteArray(SALT_LEN).also(buf::get)
        val iv = ByteArray(IV_LEN).also(buf::get)
        val ct = ByteArray(buf.remaining()).also(buf::get)
        val key = deriveKey(password.toCharArray(), salt)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        cipher.updateAAD(header)
        return cipher.doFinal(ct)
    }
}
