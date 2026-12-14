package io.github.kalasyan.recompa.core.romm

import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Seals the RomM token with AES-GCM before it is written to the device (the key itself lives in
 * Android's Keystore, see RommAccount). Text form: base64 of the 12-byte IV and then the ciphertext.
 */
object TokenCipher {
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val TAG_BITS = 128

    fun seal(key: SecretKey, plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)   // the provider picks a fresh random IV
        val iv = cipher.iv
        val body = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.getEncoder().encodeToString(iv + body)
    }

    /** The token, or null when it can't be opened (another key, a damaged file). */
    fun open(key: SecretKey, sealed: String): String? = runCatching {
        val bytes = Base64.getDecoder().decode(sealed)
        if (bytes.size <= 12) return null
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, bytes, 0, 12))
        String(cipher.doFinal(bytes, 12, bytes.size - 12), Charsets.UTF_8)
    }.getOrNull()
}
