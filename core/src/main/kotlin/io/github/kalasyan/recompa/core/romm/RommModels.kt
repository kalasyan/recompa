package io.github.kalasyan.recompa.core.romm

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** What RomM's API answers, as far as Recompa reads it (RomM 5.x; unknown keys are ignored). */
internal val RommJson = Json { ignoreUnknownKeys = true; coerceInputValues = true; explicitNulls = false; encodeDefaults = true }

@Serializable
data class RommHeartbeat(@SerialName("SYSTEM") val system: System? = null) {
    @Serializable
    data class System(@SerialName("VERSION") val version: String? = null)

    val version: String? get() = system?.version
}

@Serializable
data class DeviceInitRequest(
    @SerialName("client_device_identifier") val clientDeviceIdentifier: String,
    val name: String,
    val client: String = "recompa",
    val platform: String = "android",
    @SerialName("client_version") val clientVersion: String,
    @SerialName("requested_scopes") val requestedScopes: List<String> = SCOPES,
) {
    companion object {
        /** Read only: Recompa looks at platforms and ROMs, and at who it is connected as. */
        val SCOPES = listOf("roms.read", "platforms.read", "me.read")
    }
}

@Serializable
data class DeviceInit(
    @SerialName("device_code") val deviceCode: String,
    @SerialName("user_code") val userCode: String,
    @SerialName("verification_path") val verificationPath: String? = null,
    @SerialName("verification_path_complete") val verificationPathComplete: String? = null,
    @SerialName("expires_in") val expiresIn: Int = 600,
    val interval: Int = 5,
)

/** A token RomM gave Recompa: by the device flow ([accessToken]) or for a pairing code ([rawToken]). */
@Serializable
data class RommToken(
    val id: Long? = null,
    @SerialName("access_token") val accessToken: String? = null,
    @SerialName("raw_token") val rawToken: String? = null,
    @SerialName("device_id") val deviceId: String? = null,
    val scopes: List<String> = emptyList(),
    @SerialName("expires_at") val expiresAt: String? = null,
) {
    val token: String? get() = accessToken ?: rawToken
}

@Serializable
data class RommUser(val id: Long? = null, val username: String? = null)

@Serializable
data class RommPlatform(
    val id: Long,
    val slug: String,
    @SerialName("fs_slug") val fsSlug: String? = null,
    val name: String? = null,
    @SerialName("rom_count") val romCount: Int = 0,
)

@Serializable
internal data class RommError(val detail: kotlinx.serialization.json.JsonElement? = null)
