package io.github.kalasyan.recompa.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import io.github.kalasyan.recompa.core.romm.RommResult
import io.github.kalasyan.recompa.core.romm.TokenCipher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import java.util.UUID
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/** Recompa's connection to the player's RomM server (one server). */
data class RommConnection(
    val url: String,
    val token: String,
    val tokenId: Long?,
    val deviceId: String?,
    val username: String?,
    val version: String,
    val connectedAt: Long,
)

/**
 * Keeps the RomM connection in the app's no-backup folder, so it never leaves the device in a
 * backup. The token is sealed with an AES key from Android's Keystore (alias [KEY_ALIAS]); when it
 * can't be opened (the key is gone after a restore, say), the connection is dropped. Recompa never
 * keeps the RomM password. Nothing here is logged.
 */
class RommAccount(private val context: Context) {
    private data class Stored(
        val url: String,
        val sealedToken: String,
        val tokenId: Long? = null,
        val deviceId: String? = null,
        val clientDeviceIdentifier: String,
        val username: String? = null,
        val version: String,
        val connectedAt: Long,
    ) {
        fun toJson(): JSONObject = JSONObject()
            .put("url", url).put("sealedToken", sealedToken).put("tokenId", tokenId ?: JSONObject.NULL)
            .put("deviceId", deviceId ?: JSONObject.NULL).put("clientDeviceIdentifier", clientDeviceIdentifier)
            .put("username", username ?: JSONObject.NULL).put("version", version).put("connectedAt", connectedAt)

        companion object {
            fun fromJson(o: JSONObject) = Stored(
                url = o.getString("url"),
                sealedToken = o.getString("sealedToken"),
                tokenId = if (o.isNull("tokenId")) null else o.getLong("tokenId"),
                deviceId = if (o.isNull("deviceId")) null else o.getString("deviceId"),
                clientDeviceIdentifier = o.getString("clientDeviceIdentifier"),
                username = if (o.isNull("username")) null else o.getString("username"),
                version = o.getString("version"),
                connectedAt = o.getLong("connectedAt"),
            )
        }
    }

    private val file get() = File(context.applicationContext.noBackupFilesDir, "romm_account.json")
    private val idFile get() = File(context.applicationContext.noBackupFilesDir, "romm_device_id")
    private val _connection = MutableStateFlow(load())

    /** The connection, or null when Recompa isn't connected to a RomM server. */
    val connection: StateFlow<RommConnection?> = _connection.asStateFlow()

    /**
     * A random id for this install, the same for every pairing (not ANDROID_ID), so RomM shows one
     * device for Recompa.
     */
    fun clientDeviceIdentifier(): String = synchronized(this) {
        idFile.takeIf { it.exists() }?.readText()?.trim()?.takeIf { it.isNotEmpty() }
            ?: UUID.randomUUID().toString().also { idFile.writeText(it) }
    }

    fun save(connection: RommConnection) = synchronized(this) {
        val stored = Stored(
            url = connection.url,
            sealedToken = TokenCipher.seal(key(), connection.token),
            tokenId = connection.tokenId,
            deviceId = connection.deviceId,
            clientDeviceIdentifier = clientDeviceIdentifier(),
            username = connection.username,
            version = connection.version,
            connectedAt = connection.connectedAt,
        )
        file.writeText(stored.toJson().toString())
        _connection.value = connection
    }

    /**
     * Disconnects: asks RomM to revoke the token (RomM before 5.5 refuses: then false, and the player
     * revokes it in RomM), then forgets it here whatever RomM says.
     */
    suspend fun disconnect(): Boolean = withContext(Dispatchers.IO) {
        val current = _connection.value
        // A pasted token has no id Recompa knows: the player revokes it in RomM.
        val revoked = if (current == null) true else current.tokenId?.let { id ->
            RommHttp.api.revoke(current.url, current.token, id) is RommResult.Ok
        } ?: false
        forget()
        revoked
    }

    /** Forgets the connection and its key, without asking RomM. */
    fun forget() = synchronized(this) {
        file.delete()
        runCatching { keyStore().deleteEntry(KEY_ALIAS) }
        _connection.value = null
    }

    private fun load(): RommConnection? {
        val stored = runCatching { Stored.fromJson(JSONObject(file.readText())) }.getOrNull() ?: return null
        val token = runCatching { TokenCipher.open(key(), stored.sealedToken) }.getOrNull()
        if (token == null) {
            // Sealed with a key this device no longer has: start again.
            file.delete()
            return null
        }
        return RommConnection(stored.url, token, stored.tokenId, stored.deviceId, stored.username, stored.version, stored.connectedAt)
    }

    private fun keyStore(): KeyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }

    private fun key(): SecretKey {
        (keyStore().getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "recompa_romm"
    }
}
