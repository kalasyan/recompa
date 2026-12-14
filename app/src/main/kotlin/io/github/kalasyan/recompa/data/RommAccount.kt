package io.github.kalasyan.recompa.data

import android.content.Context
import io.github.kalasyan.recompa.core.romm.RommResult
import io.github.kalasyan.recompa.core.romm.TokenCipher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.UUID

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
 * Keeps the RomM connection in [SecureStore] (source "romm"): address, token and the rest, sealed
 * together in the app's no-backup folder. When it can't be opened (the key is gone after a
 * restore, say), the connection is dropped. Recompa never keeps the RomM password. Nothing here is
 * logged.
 */
class RommAccount(private val context: Context) {
    private val store = SecureStore.file(context, SOURCE)
    private val legacyFile get() = File(context.applicationContext.noBackupFilesDir, "romm_account.json")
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
        store.write(RommSecrets.toMap(connection, clientDeviceIdentifier()))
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
        SecureStore.forget(context, SOURCE)
        legacyFile.delete()
        _connection.value = null
    }

    private fun load(): RommConnection? {
        store.read()?.let { return RommSecrets.fromMap(it) }
        if (store.exists) {
            // Sealed with a key this device no longer has: start again.
            store.delete()
            return null
        }
        return migrateLegacy()
    }

    /** Recompa before the common secret store kept RomM in romm_account.json, its token sealed alone. */
    private fun migrateLegacy(): RommConnection? {
        if (!legacyFile.exists()) return null
        val connection = runCatching {
            val o = JSONObject(legacyFile.readText())
            val token = TokenCipher.open(SecureStore.key(SecureStore.alias(SOURCE)), o.getString("sealedToken")) ?: return@runCatching null
            RommConnection(
                url = o.getString("url"),
                token = token,
                tokenId = if (o.isNull("tokenId")) null else o.getLong("tokenId"),
                deviceId = if (o.isNull("deviceId")) null else o.getString("deviceId"),
                username = if (o.isNull("username")) null else o.getString("username"),
                version = o.getString("version"),
                connectedAt = o.getLong("connectedAt"),
            )
        }.getOrNull()
        if (connection != null) store.write(RommSecrets.toMap(connection, clientDeviceIdentifier()))
        legacyFile.delete()
        return connection
    }

    private companion object {
        /** Same Keystore alias as before (recompa_romm), so the migration opens the old token. */
        const val SOURCE = "romm"
    }
}

/** A RomM connection as the secret store keeps it: every field, all sealed together. */
object RommSecrets {
    fun toMap(c: RommConnection, clientDeviceIdentifier: String): Map<String, String> = buildMap {
        put("url", c.url)
        put("token", c.token)
        c.tokenId?.let { put("tokenId", it.toString()) }
        c.deviceId?.let { put("deviceId", it) }
        c.username?.let { put("username", it) }
        put("version", c.version)
        put("connectedAt", c.connectedAt.toString())
        put("clientDeviceIdentifier", clientDeviceIdentifier)
    }

    fun fromMap(m: Map<String, String>): RommConnection? {
        return RommConnection(
            url = m["url"] ?: return null,
            token = m["token"] ?: return null,
            tokenId = m["tokenId"]?.toLongOrNull(),
            deviceId = m["deviceId"],
            username = m["username"],
            version = m["version"] ?: return null,
            connectedAt = m["connectedAt"]?.toLongOrNull() ?: 0,
        )
    }
}
