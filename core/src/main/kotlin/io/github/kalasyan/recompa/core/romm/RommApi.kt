package io.github.kalasyan.recompa.core.romm

import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import javax.net.ssl.SSLException

/** How a call to RomM went. */
sealed interface RommResult<out T> {
    data class Ok<T>(val value: T) : RommResult<T>

    /** No answer: wrong address, server off, or a network the device isn't on. */
    data object Unreachable : RommResult<Nothing>

    /** The server's certificate isn't trusted (self-signed and not installed on the device...). */
    data object BadCertificate : RommResult<Nothing>

    /** Something answered, but it isn't RomM. */
    data object NotRomm : RommResult<Nothing>

    /** RomM older than Recompa needs. */
    data class TooOld(val version: RommVersion) : RommResult<Nothing>

    data object Unauthorized : RommResult<Nothing>
    data object Forbidden : RommResult<Nothing>
    data object RateLimited : RommResult<Nothing>

    /** Device flow: the player hasn't approved yet. */
    data object Pending : RommResult<Nothing>

    /** Device flow: ask less often (5 s more). */
    data object SlowDown : RommResult<Nothing>
    data object Denied : RommResult<Nothing>

    /** The code ran out (device code, or a pairing code after 60 s). */
    data object Expired : RommResult<Nothing>
    data class ServerError(val code: Int) : RommResult<Nothing>
}

/** RomM's API, the parts Recompa uses. Blocking: call it off the main thread. */
interface RommApi {
    /** No login needed: tells whether it is RomM and its version. */
    fun heartbeat(baseUrl: String): RommResult<RommVersion>
    fun deviceInit(baseUrl: String, request: DeviceInitRequest): RommResult<DeviceInit>
    fun devicePoll(baseUrl: String, deviceCode: String): RommResult<RommToken>
    fun exchange(baseUrl: String, pairCode: String): RommResult<RommToken>
    fun me(baseUrl: String, token: String): RommResult<RommUser>
    fun platforms(baseUrl: String, token: String): RommResult<List<RommPlatform>>
    fun revoke(baseUrl: String, token: String, tokenId: Long): RommResult<Unit>

    /** The game with a file of this SHA-1, or Ok(null) when there is none. */
    fun romByHash(baseUrl: String, token: String, sha1: String): RommResult<RommRom?>

    /** Games whose name matches [term] on these platforms (all when empty), most relevant first. */
    fun searchRoms(baseUrl: String, token: String, platformIds: List<Long>, term: String, limit: Int = 10): RommResult<List<RommRom>>

    /** Where a game's file (or, with no [fileId], the whole game as a .zip) is downloaded from. */
    fun contentUrl(baseUrl: String, rom: RommRom, fileId: Long?, fileName: String): String
}

/**
 * [RommApi] over OkHttp. The client must be Recompa's RomM client (see RommHttp in the app), never
 * the one for Recompa's own servers. Nothing here logs the token, the headers or the server's URL.
 */
class OkHttpRommApi(private val client: OkHttpClient) : RommApi {
    override fun heartbeat(baseUrl: String): RommResult<RommVersion> =
        call(get("$baseUrl/api/heartbeat", null), RommHeartbeat.serializer()) { beat ->
            val version = RommVersion.parse(beat.version) ?: return@call RommResult.NotRomm
            if (!version.supported) RommResult.TooOld(version) else RommResult.Ok(version)
        }

    override fun deviceInit(baseUrl: String, request: DeviceInitRequest): RommResult<DeviceInit> =
        call(post("$baseUrl/api/auth/device/init", RommJson.encodeToString(request)), DeviceInit.serializer())

    override fun devicePoll(baseUrl: String, deviceCode: String): RommResult<RommToken> =
        call(post("$baseUrl/api/auth/device/token", RommJson.encodeToString(mapOf("device_code" to deviceCode))), RommToken.serializer())

    override fun exchange(baseUrl: String, pairCode: String): RommResult<RommToken> = call(
        post("$baseUrl/api/client-tokens/exchange", RommJson.encodeToString(mapOf("code" to RommUrl.normalizePairCode(pairCode)))),
        RommToken.serializer(),
        notFound = RommResult.Expired,
    )

    override fun me(baseUrl: String, token: String): RommResult<RommUser> =
        call(get("$baseUrl/api/users/me", token), RommUser.serializer())

    override fun platforms(baseUrl: String, token: String): RommResult<List<RommPlatform>> =
        call(get("$baseUrl/api/platforms", token), ListSerializer(RommPlatform.serializer()))

    override fun revoke(baseUrl: String, token: String, tokenId: Long): RommResult<Unit> {
        val request = Request.Builder().url("$baseUrl/api/client-tokens/$tokenId").delete().bearer(token).build()
        return execute(request) { response ->
            if (response.isSuccessful) RommResult.Ok(Unit) else failure(response, null)
        }
    }

    override fun romByHash(baseUrl: String, token: String, sha1: String): RommResult<RommRom?> {
        val url = "$baseUrl/api/roms/by-hash".toHttpUrl().newBuilder().addQueryParameter("sha1_hash", sha1.lowercase()).build()
        return when (val r = call(Request.Builder().url(url).get().bearer(token).build(), RommRom.serializer(), notFound = NOT_FOUND)) {
            is RommResult.Ok -> r
            NOT_FOUND -> RommResult.Ok(null)
            else -> r
        }
    }

    override fun searchRoms(baseUrl: String, token: String, platformIds: List<Long>, term: String, limit: Int): RommResult<List<RommRom>> {
        val url = "$baseUrl/api/roms".toHttpUrl().newBuilder().apply {
            platformIds.forEach { addQueryParameter("platform_ids", it.toString()) }
            addQueryParameter("search_term", term)
            addQueryParameter("order_by", "relevance")
            addQueryParameter("limit", limit.toString())
        }.build()
        val request = Request.Builder().url(url).get().bearer(token).build()
        // RomM 5 answers a page ({"items": [...]}); older ones a plain list.
        return execute(request) { response ->
            if (!response.isSuccessful) return@execute failure(response, null)
            val body = response.body?.string().orEmpty()
            val items = runCatching { RommJson.decodeFromString(RommRomPage.serializer(), body).items }.getOrNull()
                ?: runCatching { RommJson.decodeFromString(ListSerializer(RommRom.serializer()), body) }.getOrNull()
                ?: return@execute RommResult.NotRomm
            RommResult.Ok(items)
        }
    }

    override fun contentUrl(baseUrl: String, rom: RommRom, fileId: Long?, fileName: String): String =
        "$baseUrl/api/roms/${rom.id}/content".toHttpUrl().newBuilder().addPathSegment(fileName).apply {
            if (fileId != null) addQueryParameter("file_ids", fileId.toString())
        }.build().toString()

    private fun get(url: String, token: String?): Request = Request.Builder().url(url).get().bearer(token).build()

    private fun post(url: String, json: String): Request =
        Request.Builder().url(url).post(json.toRequestBody(JSON)).header("Accept", "application/json").build()

    private fun Request.Builder.bearer(token: String?): Request.Builder =
        apply { if (token != null) header("Authorization", "Bearer $token") }

    private fun <T, R> call(
        request: Request,
        serializer: KSerializer<T>,
        notFound: RommResult<Nothing>? = null,
        map: (T) -> RommResult<R>,
    ): RommResult<R> = execute(request) { response ->
        if (!response.isSuccessful) return@execute failure(response, notFound)
        val body = response.body?.string().orEmpty()
        val value = runCatching { RommJson.decodeFromString(serializer, body) }.getOrNull() ?: return@execute RommResult.NotRomm
        map(value)
    }

    private fun <T> call(request: Request, serializer: KSerializer<T>, notFound: RommResult<Nothing>? = null): RommResult<T> =
        call(request, serializer, notFound) { RommResult.Ok(it) }

    private fun <R> execute(request: Request, block: (Response) -> RommResult<R>): RommResult<R> = try {
        client.newCall(request).execute().use(block)
    } catch (e: SSLException) {
        RommResult.BadCertificate
    } catch (e: IOException) {
        RommResult.Unreachable
    } catch (e: IllegalArgumentException) {
        RommResult.Unreachable   // a URL OkHttp can't use
    }

    private fun failure(response: Response, notFound: RommResult<Nothing>?): RommResult<Nothing> {
        val detail = runCatching {
            val error = RommJson.decodeFromString(RommError.serializer(), response.body?.string().orEmpty())
            (error.detail as? JsonPrimitive)?.jsonPrimitive?.content
        }.getOrNull()
        return when (response.code) {
            400 -> when (detail) {
                "authorization_pending" -> RommResult.Pending
                "slow_down" -> RommResult.SlowDown
                "access_denied" -> RommResult.Denied
                "expired_token" -> RommResult.Expired
                else -> RommResult.ServerError(400)
            }
            401 -> RommResult.Unauthorized
            403 -> RommResult.Forbidden
            404 -> notFound ?: RommResult.NotRomm
            429 -> RommResult.RateLimited
            else -> RommResult.ServerError(response.code)
        }
    }

    private companion object {
        val JSON = "application/json".toMediaType()

        /** A 404 that only means "no such game". */
        val NOT_FOUND = RommResult.ServerError(404)
    }
}
