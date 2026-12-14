package io.github.kalasyan.recompa.gog

import android.content.Context
import android.net.Uri
import androidx.core.content.edit
import androidx.core.net.toUri
import io.github.kalasyan.recompa.core.gog.GogContent
import io.github.kalasyan.recompa.data.Http
import io.github.kalasyan.recompa.data.SecureStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Why talking to GOG failed, in the player's terms. */
class GogException(val reason: Reason) : Exception(reason.name) {
    enum class Reason { UNREACHABLE, SIGNED_OUT, NOT_OWNED, OLD_BUILD, NO_BUILD, FAILED }
}

data class GogLogin(val name: String, val expired: Boolean = false)

/**
 * The player's GOG account in Recompa: signed in with GOG Galaxy's own web login (OAuth), its
 * refresh token in [SecureStore] "gog" with the user id and name (never the password), the games
 * it owns kept on the device. Access tokens live in memory. Nothing is logged or sent to Recompa.
 */
class GogAccount(val context: Context) {
    private val store = SecureStore.file(context, SOURCE)
    private val prefs = context.getSharedPreferences("gog_library", Context.MODE_PRIVATE)
    private val mutex = Mutex()
    private var access: String? = null
    private var accessUntil = 0L

    val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS)
        .addInterceptor { chain -> chain.proceed(chain.request().newBuilder().header("User-Agent", Http.userAgent).build()) }
        .build()

    private val _login = MutableStateFlow(store.read()?.get("name")?.let { GogLogin(it, prefs.getBoolean(EXPIRED, false)) })
    val login: StateFlow<GogLogin?> = _login.asStateFlow()
    private val _library = MutableStateFlow(prefs.getString(GAMES, null).orEmpty().split(',').filter { it.isNotEmpty() }.toSet())
    val library: StateFlow<Set<String>> = _library.asStateFlow()

    /** Whether a page the login is going to is GOG's "logged in" page, with the code. */
    fun isLoginRedirect(url: String) = url.startsWith(REDIRECT_PREFIX)

    /** Turns the login page's code into tokens, and looks up the account. */
    suspend fun finishLogin(redirectUrl: String) = withContext(Dispatchers.IO) {
        val code = redirectUrl.toUri().getQueryParameter("code") ?: throw GogException(GogException.Reason.FAILED)
        val tokens = token("grant_type=authorization_code&code=${Uri.encode(code)}&redirect_uri=${Uri.encode(REDIRECT)}")
        val name = runCatching { JSONObject(get("https://embed.gog.com/userData.json")).optString("username") }.getOrNull()
        store.write(mapOf("refresh" to tokens.getString("refresh_token"), "user" to tokens.optString("user_id"),
            "name" to (name?.takeIf { it.isNotEmpty() } ?: "GOG")))
        prefs.edit { putBoolean(EXPIRED, false) }
        _login.value = GogLogin(name ?: "GOG")
        refreshLibrary()
    }

    private fun token(grant: String): JSONObject {
        val url = "$AUTH/token?client_id=$CLIENT_ID&client_secret=$CLIENT_SECRET&$grant"
        val body = try {
            client.newCall(Request.Builder().url(url).build()).execute().use { r ->
                if (r.code == 400 || r.code == 401) throw GogException(GogException.Reason.SIGNED_OUT)
                if (!r.isSuccessful) throw GogException(GogException.Reason.FAILED)
                r.body?.string().orEmpty()
            }
        } catch (e: IOException) {
            throw GogException(GogException.Reason.UNREACHABLE)
        }
        val o = JSONObject(body)
        access = o.getString("access_token")
        accessUntil = System.currentTimeMillis() + o.optLong("expires_in", 3600) * 1000 - 60_000
        return o
    }

    private suspend fun accessToken(): String = mutex.withLock {
        access?.takeIf { System.currentTimeMillis() < accessUntil }?.let { return it }
        val refresh = store.read()?.get("refresh") ?: throw GogException(GogException.Reason.SIGNED_OUT)
        try {
            val o = token("grant_type=refresh_token&refresh_token=${Uri.encode(refresh)}")
            o.optString("refresh_token").takeIf { it.isNotEmpty() && it != refresh }?.let { newRefresh ->
                store.write((store.read() ?: emptyMap()) + ("refresh" to newRefresh))
            }
        } catch (e: GogException) {
            if (e.reason == GogException.Reason.SIGNED_OUT) {
                prefs.edit { putBoolean(EXPIRED, true) }
                _login.value = _login.value?.copy(expired = true)
            }
            throw e
        }
        access!!
    }

    /** GETs [url] with the account's access token (or none when [auth] is false). */
    suspend fun get(url: String, auth: Boolean = true): String = String(getBytes(url, auth))

    suspend fun getBytes(url: String, auth: Boolean = true): ByteArray = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(url).apply { if (auth) header("Authorization", "Bearer ${accessToken()}") }.build()
        try {
            client.newCall(request).execute().use { r ->
                when {
                    r.code == 401 -> throw GogException(GogException.Reason.SIGNED_OUT)
                    r.code == 403 || r.code == 404 -> throw GogException(GogException.Reason.NOT_OWNED)
                    !r.isSuccessful -> throw GogException(GogException.Reason.FAILED)
                    else -> r.body?.bytes() ?: ByteArray(0)
                }
            }
        } catch (e: IOException) {
            throw GogException(GogException.Reason.UNREACHABLE)
        }
    }

    /** The games the account owns, looked up again. Returns how many. */
    suspend fun refreshLibrary(): Int {
        val owned = GogContent.ownedGames(get("https://embed.gog.com/user/data/games"))
        prefs.edit { putString(GAMES, owned.joinToString(",")) }
        _library.value = owned
        return owned.size
    }

    fun signOut() {
        SecureStore.forget(context, SOURCE)
        prefs.edit { clear() }
        access = null
        _login.value = null
        _library.value = emptySet()
    }

    fun recordInstall(productId: String, buildId: String) = prefs.edit { putString("install_$productId", buildId) }

    /** The build downloaded of [productId], or null. */
    fun installedBuild(productId: String): String? = prefs.getString("install_$productId", null)

    companion object {
        private const val SOURCE = "gog"
        private const val GAMES = "games"
        private const val EXPIRED = "expired"
        // GOG Galaxy's public client (the one Heroic, Minigalaxy and lgogdownloader also use).
        private const val CLIENT_ID = "46899977096215655"
        private const val CLIENT_SECRET = "9d85c43b1482497dbbce61f6e4aa173a433796eeae2ca8c5f6129f2dc4de46d9"
        private const val AUTH = "https://auth.gog.com"
        private const val REDIRECT = "https://embed.gog.com/on_login_success?origin=client"
        private const val REDIRECT_PREFIX = "https://embed.gog.com/on_login_success"
        const val LOGIN_URL = "$AUTH/auth?client_id=$CLIENT_ID&redirect_uri=https%3A%2F%2Fembed.gog.com%2Fon_login_success%3Forigin%3Dclient" +
            "&response_type=code&layout=client2"
    }
}
