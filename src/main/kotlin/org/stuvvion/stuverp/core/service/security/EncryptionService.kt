package org.stuvvion.stuverp.core.service.security

import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Service
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

/**
 * Service to encrypt/decrypt sensitive data like P12 certificates and SRI passwords.
 * Uses AES-256 with a key defined in application.properties.
 */
@Service
class EncryptionService(
    @Value("\${app.security.encryption-key}") private val rawKey: String
) {
    private val algorithm = "AES"

    /** Encrypts bytes using AES */
    fun encrypt(data: ByteArray): ByteArray {
        val keySpec = SecretKeySpec(rawKey.take(32).toByteArray(), algorithm)
        val cipher = Cipher.getInstance(algorithm)
        cipher.init(Cipher.ENCRYPT_MODE, keySpec)
        return cipher.doFinal(data)
    }

    /** Decrypts bytes using AES */
    fun decrypt(encryptedData: ByteArray): ByteArray {
        val keySpec = SecretKeySpec(rawKey.take(32).toByteArray(), algorithm)
        val cipher = Cipher.getInstance(algorithm)
        cipher.init(Cipher.DECRYPT_MODE, keySpec)
        return cipher.doFinal(encryptedData)
    }

    /** Encrypts string to Base64 */
    fun encryptText(text: String): String {
        val encrypted = encrypt(text.toByteArray())
        return Base64.getEncoder().encodeToString(encrypted)
    }

    /** Decrypts Base64 string */
    fun decryptText(base64Text: String): String {
        val decoded = Base64.getDecoder().decode(base64Text)
        return String(decrypt(decoded))
    }
}
