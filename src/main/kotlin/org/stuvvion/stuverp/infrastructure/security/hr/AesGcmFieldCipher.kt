package org.stuvvion.stuverp.infrastructure.security.hr

import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import org.stuvvion.stuverp.core.port.output.hr.FieldCipherPort
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * AES-256-GCM con IV aleatorio de 96 bits y AAD = contexto (tenant|registro). Formato: `v1:` + Base64(IV ‖ cifrado ‖ tag).
 * La clave (`APP_HR_ENCRYPTION_KEY`, Base64 de 32 bytes) es exclusiva de RR. HH.; sin ella el módulo bancario no opera (fail-closed).
 * Rotación: nuevo prefijo de versión con su clave; descifrar por prefijo. No se registra nunca el texto plano.
 */
@Component
class AesGcmFieldCipher(@Value("\${app.hr.encryption-key:}") base64Key: String) : FieldCipherPort {

    private val key: SecretKeySpec? = base64Key.trim().takeIf { it.isNotEmpty() }?.let {
        val bytes = runCatching { Base64.getDecoder().decode(it) }.getOrNull()
        require(bytes != null && bytes.size == KEY_BYTES) { "app.hr.encryption-key debe ser Base64 de 32 bytes" }
        SecretKeySpec(bytes, "AES")
    }
    private val random = SecureRandom()

    override fun encrypt(plain: String, context: String): String {
        val iv = ByteArray(IV_BYTES).also(random::nextBytes)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, requireKey(), GCMParameterSpec(TAG_BITS, iv))
        cipher.updateAAD(context.toByteArray())
        return PREFIX + Base64.getEncoder().encodeToString(iv + cipher.doFinal(plain.toByteArray()))
    }

    override fun decrypt(cipherText: String, context: String): String {
        require(cipherText.startsWith(PREFIX)) { "Formato de cifrado no soportado" }
        val raw = Base64.getDecoder().decode(cipherText.removePrefix(PREFIX))
        require(raw.size > IV_BYTES) { "Texto cifrado inválido" }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, requireKey(), GCMParameterSpec(TAG_BITS, raw, 0, IV_BYTES))
        cipher.updateAAD(context.toByteArray())
        return String(cipher.doFinal(raw, IV_BYTES, raw.size - IV_BYTES))
    }

    private fun requireKey() = key ?: throw IllegalStateException("Falta APP_HR_ENCRYPTION_KEY: datos bancarios de RR. HH. deshabilitados")

    private companion object {
        const val PREFIX = "v1:"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val KEY_BYTES = 32
        const val IV_BYTES = 12
        const val TAG_BITS = 128
    }
}
