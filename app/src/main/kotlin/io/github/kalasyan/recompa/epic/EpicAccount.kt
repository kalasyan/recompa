package io.github.kalasyan.recompa.epic

import android.content.Context
import androidx.core.content.edit
import androidx.core.net.toUri
import io.github.kalasyan.recompa.core.epic.EpicContent
import io.github.kalasyan.recompa.core.catalog.Asset
import io.github.kalasyan.recompa.core.catalog.Port
import io.github.kalasyan.recompa.core.epic.EpicGame
import io.github.kalasyan.recompa.core.epic.EpicIds
import io.github.kalasyan.recompa.core.epic.EpicMatch
import io.github.kalasyan.recompa.core.epic.EpicOwned
import io.github.kalasyan.recompa.data.Http
import io.github.kalasyan.recompa.data.SecureStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Why talking to Epic failed, in the player's terms. */
class EpicException(val reason: Reason) : Exception(reason.name) {
    enum class Reason { UNREACHABLE, SIGNED_OUT, NOT_OWNED, NO_BUILD, WRONG_GAME, FAILED }
}

data class EpicLogin(val name: String, val expired: Boolean = false)

/**
 * The player's Epic Games account in Recompa: signed in with Epic's own web login (OAuth), its
 * refresh token in [SecureStore] "epic" with the account's name (never the password), the games it
 * owns kept on the device. Access tokens live in memory. Nothing is logged or sent to Recompa.
 */
class EpicAccount(val context: Context) {
    private val store = SecureStore.file(context, EpicContent.SOURCE)
    private val prefs = context.getSharedPreferences("epic_library", Context.MODE_PRIVATE)
    private val mutex = Mutex()
    @Volatile private var access: String? = null
    private var accessUntil = 0L

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS)
        .addInterceptor { chain -> chain.proceed(chain.request().newBuilder().header("User-Agent", Http.userAgent).build()) }
        .build()

    private val _login = MutableStateFlow(store.read()?.get("name")?.let { EpicLogin(it, prefs.getBoolean(EXPIRED, false)) })
    val login: StateFlow<EpicLogin?> = _login.asStateFlow()
    private val _library = MutableStateFlow(EpicContent.decodeLibrary(prefs.getString(GAMES, null)))
    /** What the account owns with files to download, DLC included. */
    val library: StateFlow<List<EpicGame>> = _library.asStateFlow()

    private val _choices = MutableStateFlow(prefs.all.mapNotNull { (k, v) ->
        if (k.startsWith(CHOICE) && v is String) k.removePrefix(CHOICE) to v else null
    }.toMap())
    /** The game the player chose for a port, by [EpicIds.key]: its app name, or "" for none of them. */
    val choices: StateFlow<Map<String, String>> = _choices.asStateFlow()

    /** Remembers the player's game for a port; null goes back to what Recompa finds. */
    fun choose(key: String, appName: String?) = synchronized(_choices) {
        prefs.edit { if (appName == null) remove(CHOICE + key) else putString(CHOICE + key, appName) }
        _choices.value = if (appName == null) _choices.value - key else _choices.value + (key to appName)
    }

    @Volatile private var lookup = EpicOwned(emptyList())

    /** [library], ready to look games up. */
    fun owned(): EpicOwned = _library.value.let { games -> lookup.takeIf { it.all === games } ?: EpicOwned(games).also { lookup = it } }

    /** The owned game [port] takes for [asset]. */
    fun match(port: Port, asset: Asset): EpicMatch? =
        EpicContent.match(port, owned(), chose = _choices.value[EpicIds.key(port, asset)], asset = asset)

    /** Whether a page the login has gone to is the one that says the code. */
    fun isLoginEnd(url: String): Boolean = url.toUri().let { it.scheme == "https" && it.host == "www.epicgames.com" && it.path == "/id/api/redirect" }

    /** Turns the login page's code into tokens, and looks up the account's games. */
    suspend fun finishLogin(code: String) = withContext(Dispatchers.IO) {
        val name = mutex.withLock {
            val tokens = token("authorization_code", "code", code)
            val name = tokens.optString("displayName").ifEmpty { "Epic Games" }
            store.write(mapOf("refresh" to tokens.getString("refresh_token"), "name" to name))
            name
        }
        prefs.edit { putBoolean(EXPIRED, false) }
        _login.value = EpicLogin(name)
        refreshLibrary()
    }

    private fun token(grant: String, field: String, value: String): JSONObject {
        val form = FormBody.Builder().add("grant_type", grant).add(field, value).add("token_type", "eg1").build()
        val request = Request.Builder().url(TOKEN).header("Authorization", Credentials.basic(CLIENT_ID, CLIENT_SECRET)).post(form).build()
        val body = try {
            client.newCall(request).execute().use { r ->
                if (r.code == 400 || r.code == 401) throw EpicException(EpicException.Reason.SIGNED_OUT)
                if (!r.isSuccessful) throw EpicException(EpicException.Reason.FAILED)
                r.body.string()
            }
        } catch (e: IOException) {
            throw EpicException(EpicException.Reason.UNREACHABLE)
        }
        val o = JSONObject(body)
        access = o.getString("access_token")
        accessUntil = System.currentTimeMillis() + o.optLong("expires_in", 3600) * 1000 - 60_000
        return o
    }

    /**
     * Tells Epic the player accepted the terms their sign-in waits on ([path] and [continuation]
     * from the login page). Only after they said so.
     */
    suspend fun acceptTerms(path: String, continuation: String) = withContext(Dispatchers.IO) {
        fun send(request: Request): String = try {
            client.newCall(request).execute().use { r -> if (r.isSuccessful) r.body.string() else throw EpicException(EpicException.Reason.FAILED) }
        } catch (e: IOException) {
            throw EpicException(EpicException.Reason.UNREACHABLE)
        }
        // Nobody is signed in yet: the launcher's own token, not an account's.
        val token = JSONObject(send(Request.Builder().url(TOKEN).header("Authorization", Credentials.basic(CLIENT_ID, CLIENT_SECRET))
            .post(FormBody.Builder().add("grant_type", "client_credentials").build()).build())).getString("access_token")
        send(Request.Builder().url("$CORRECTIONS/$path").header("Authorization", "Bearer $token")
            .put(JSONObject().put("continuation", continuation).toString().toRequestBody("application/json".toMediaType())).build())
        Unit
    }

    private suspend fun accessToken(): String = mutex.withLock {
        access?.takeIf { System.currentTimeMillis() < accessUntil }?.let { return it }
        val saved = store.read() ?: throw EpicException(EpicException.Reason.SIGNED_OUT)
        val refresh = saved["refresh"] ?: throw EpicException(EpicException.Reason.SIGNED_OUT)
        try {
            val o = token("refresh_token", "refresh_token", refresh)
            o.optString("refresh_token").takeIf { it.isNotEmpty() && it != refresh }?.let { store.write(saved + ("refresh" to it)) }
        } catch (e: EpicException) {
            if (e.reason == EpicException.Reason.SIGNED_OUT) {
                prefs.edit { putBoolean(EXPIRED, true) }
                _login.value = _login.value?.copy(expired = true)
            }
            throw e
        }
        access!!
    }

    /** GETs [url] from Epic's services with the account's access token. */
    private suspend fun get(url: HttpUrl): String = withContext(Dispatchers.IO) {
        val token = accessToken()
        try {
            fetch(url, token)
        } catch (e: EpicException) {
            // Epic ends sessions before their time (a sign-in elsewhere): once more with a new token.
            if (e.reason != EpicException.Reason.SIGNED_OUT) throw e
            mutex.withLock { if (access == token) access = null }
            fetch(url, accessToken())
        }.decodeToString()
    }

    /** GETs [url] from Epic's CDNs: they take no account. */
    suspend fun getPublic(url: String): ByteArray = withContext(Dispatchers.IO) { fetch(url.toHttpUrl(), null) }

    private fun fetch(url: HttpUrl, token: String?): ByteArray {
        val request = Request.Builder().url(url).apply { if (token != null) header("Authorization", "Bearer $token") }.build()
        try {
            client.newCall(request).execute().use { r ->
                when {
                    r.code == 401 -> throw EpicException(EpicException.Reason.SIGNED_OUT)
                    r.code == 403 || r.code == 404 -> throw EpicException(EpicException.Reason.NOT_OWNED)
                    !r.isSuccessful -> throw EpicException(EpicException.Reason.FAILED)
                    else -> return r.body.bytes()
                }
            }
        } catch (e: IOException) {
            throw EpicException(EpicException.Reason.UNREACHABLE)
        }
    }

    /** The games the account owns, looked up again; titles are asked once per game. Returns how many games. */
    suspend fun refreshLibrary(): Int {
        val known = _library.value.associateBy { it.appName }
        val owned = EpicContent.assets(get("$LAUNCHER/assets/Windows?label=Live".toHttpUrl()))
        val slots = Semaphore(6)
        val games = coroutineScope {
            owned.map { game ->
                val old = known[game.appName]
                val now = if (old == null) game else game.copy(title = old.title, dlc = old.dlc, mainItem = old.mainItem)
                async { if (isComplete(now)) now else slots.withPermit { withDetails(now) } }
            }.awaitAll()
        }
        prefs.edit { putString(GAMES, EpicContent.encodeLibrary(games)) }
        _library.value = games
        return games.count { !it.dlc }
    }

    private fun isComplete(game: EpicGame) = game.title.isNotEmpty() && (!game.dlc || game.mainItem.isNotEmpty())

    /** A library kept by a version that didn't note which game each DLC is for: asked again, once per DLC. */
    suspend fun completeDlc() {
        if (_library.value.any { it.dlc && it.mainItem.isEmpty() }) refreshLibrary()
    }

    /** A title that can't be had now is asked again on the next look at the library. */
    private suspend fun withDetails(game: EpicGame): EpicGame = try {
        // In English: the catalog's names are.
        val url = "$CATALOG/namespace".toHttpUrl().newBuilder().addPathSegment(game.namespace).addPathSegments("bulk/items")
            .addQueryParameter("id", game.itemId).addQueryParameter("includeMainGameDetails", "true")
            .addQueryParameter("country", "US").addQueryParameter("locale", "en").build()
        EpicContent.withDetails(game, get(url))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        game
    }

    /** What the launcher service says of a game's current build. */
    suspend fun buildInfo(namespace: String, itemId: String, appName: String): String =
        get("$LAUNCHER/assets/v2/platform/Windows/namespace".toHttpUrl().newBuilder().addPathSegment(namespace)
            .addPathSegment("catalogItem").addPathSegment(itemId).addPathSegment("app").addPathSegment(appName)
            .addPathSegments("label/Live").build())

    fun signOut() {
        SecureStore.forget(context, EpicContent.SOURCE)
        prefs.edit { clear() }
        access = null
        _login.value = null
        _library.value = emptyList()
        _choices.value = emptyMap()
    }

    fun recordInstall(appName: String, build: String) = prefs.edit { putString("install_$appName", build) }

    /** The build downloaded of [appName], or null. */
    fun installedBuild(appName: String): String? = prefs.getString("install_$appName", null)

    companion object {
        private const val GAMES = "games"
        private const val EXPIRED = "expired"
        private const val CHOICE = "choice_"
        // The Epic Games Launcher's public client (the one Legendary, Heroic and GameNative also use).
        private const val CLIENT_ID = "34a02cf8f4414e29b15921876da36f9a"
        private const val CLIENT_SECRET = "daafbccc737745039dffe53d94fc76cf"
        private const val TOKEN = "https://account-public-service-prod03.ol.epicgames.com/account/api/oauth/token"
        private const val CORRECTIONS = "https://account-public-service-prod03.ol.epicgames.com/account/api/public/corrections"
        private const val LAUNCHER = "https://launcher-public-service-prod06.ol.epicgames.com/launcher/api/public"
        private const val CATALOG = "https://catalog-public-service-prod06.ol.epicgames.com/catalog/api/shared"
        const val EULA_URL = "https://legal.epicgames.com/store/eula"
        const val PRIVACY_URL = "https://legal.epicgames.com/privacy-policy"
        const val LOGIN_URL = "https://www.epicgames.com/id/login?redirectUrl=" +
            "https%3A%2F%2Fwww.epicgames.com%2Fid%2Fapi%2Fredirect%3FclientId%3D$CLIENT_ID%26responseType%3Dcode"
    }
}
