package io.github.kalasyan.recompa.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import io.github.kalasyan.recompa.core.store.SecretFile
import java.io.File
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/**
 * Each source's secrets (RomM, Steam, GOG, Epic: addresses, tokens, sessions), sealed with an AES key of
 * Android's Keystore (alias `recompa_<source>`) in the app's no-backup folder: they never leave
 * the device in a backup, and are never logged.
 */
object SecureStore {
    fun file(context: Context, source: String): SecretFile =
        SecretFile(File(context.applicationContext.noBackupFilesDir, "secure/$source.json")) { key(alias(source)) }

    /** Forgets a source's secrets and its key. */
    fun forget(context: Context, source: String) {
        file(context, source).delete()
        runCatching { keyStore().deleteEntry(alias(source)) }
    }

    fun alias(source: String) = "recompa_$source"

    private fun keyStore(): KeyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }

    internal fun key(alias: String): SecretKey {
        (keyStore().getEntry(alias, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    private const val KEYSTORE = "AndroidKeyStore"
}
