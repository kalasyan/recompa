package io.github.kalasyan.recompa.steam

import android.content.Context
import android.os.Build
import androidx.core.content.edit
import io.github.kalasyan.recompa.core.sources.GameUpdates
import io.github.kalasyan.recompa.core.steam.SteamLibrary
import io.github.kalasyan.recompa.data.SecureStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** The Steam account Recompa signed in to: its name, and whether Steam still takes its token. */
data class SteamLogin(val accountName: String, val expired: Boolean = false)

/**
 * The player's Steam account in Recompa: its refresh token (in [SecureStore] "steam", with the
 * account name, the steamid and Steam Guard's data; never the password), the games it owns (kept
 * on the device), and one [SteamSession] opened when needed and closed after a minute idle.
 * Nothing here is logged or sent to Recompa's servers.
 */
class SteamAccount(val context: Context) {
    private val store = SecureStore.file(context, SOURCE)
    private val prefs = context.getSharedPreferences("steam_library", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private var session: SteamSession? = null
    private var closer: Job? = null
    private var users = 0
    private val lock = Any()

    private val _login = MutableStateFlow(store.read()?.get("account")?.let { SteamLogin(it, prefs.getBoolean(EXPIRED, false)) })
    val login: StateFlow<SteamLogin?> = _login.asStateFlow()

    private val _library = MutableStateFlow(prefs.getString(APPS, null).orEmpty().split(',').mapNotNull { it.toIntOrNull() }.toSet())

    /** The app ids the account owns (not Family Sharing), as of [libraryCheckedAt]. */
    val library: StateFlow<Set<Int>> = _library.asStateFlow()
    val libraryCheckedAt: Long get() = prefs.getLong(CHECKED, 0)

    val deviceName: String get() = "Recompa (${Build.MODEL})"

    /** Saves a new sign-in (from QR or name and password). */
    fun save(accountName: String, refreshToken: String, steamId: Long, guardData: String?) {
        store.write(buildMap {
            put("account", accountName)
            put("refresh", refreshToken)
            put("steamid", steamId.toString())
            guardData?.let { put("guard", it) }
        })
        prefs.edit { putBoolean(EXPIRED, false) }
        _login.value = SteamLogin(accountName)
    }

    fun guardData(): String? = store.read()?.get("guard")

    /**
     * Runs [block] on a signed-in session, opening one when there is none. It closes a minute after
     * the last use. A token Steam no longer takes marks the account [SteamLogin.expired].
     */
    suspend fun <T> withSession(block: suspend (SteamSession) -> T): T = withContext(Dispatchers.IO) {
        // Off the main thread: over TCP every call to Steam writes to the socket right away.
        val s = acquire()
        try {
            block(s)
        } catch (e: SteamException) {
            if (e.reason == SteamException.Reason.SIGNED_OUT) markExpired()
            if (e.reason == SteamException.Reason.UNREACHABLE) dropSession(s)
            throw e
        } finally {
            release()
        }
    }

    private suspend fun acquire(): SteamSession = mutex.withLock {
        synchronized(lock) {
            closer?.cancel()
            users++
        }
        session ?: try {
            open().also { session = it }
        } catch (e: Exception) {
            synchronized(lock) { users-- }
            throw e
        }
    }

    /** One user less; the last one leaves the session to close after a minute idle. */
    private fun release() {
        synchronized(lock) {
            users--
            if (users > 0) return
            closer = scope.launch {
                delay(IDLE_MS)
                mutex.withLock {
                    val idle = synchronized(lock) { users == 0 }
                    if (idle) { session?.close(); session = null }
                }
            }
        }
    }

    private suspend fun open(): SteamSession {
        val secrets = store.read() ?: throw SteamException(SteamException.Reason.SIGNED_OUT)
        val s = SteamSession()
        try {
            s.connect()
            s.logOn(secrets["account"] ?: "", secrets["refresh"] ?: throw SteamException(SteamException.Reason.SIGNED_OUT))
            return s
        } catch (e: Exception) {
            s.close()
            throw e
        }
    }

    private suspend fun dropSession(s: SteamSession) = mutex.withLock {
        if (session === s) { s.close(); session = null }
    }

    private fun markExpired() {
        prefs.edit { putBoolean(EXPIRED, true) }
        _login.value = _login.value?.copy(expired = true)
    }

    /** Looks at the account's licenses again: the games it owns. Returns how many. */
    suspend fun refreshLibrary(): Int = withSession { s ->
        val licenses = s.licenses()
        val apps = s.appsOfPackages(licenses.map { it.packageId }.distinct())
        val owned = SteamLibrary.ownedApps(licenses, s.accountId.toInt(), apps)
        prefs.edit {
            putString(APPS, owned.joinToString(","))
            putLong(CHECKED, System.currentTimeMillis())
        }
        _library.value = owned
        owned.size
    }

    /** Signs out here: forgets the token and the library. (The device can also be removed in Steam > Security.) */
    suspend fun signOut() = withContext(Dispatchers.IO) {
        mutex.withLock {
            session?.close()
            session = null
        }
        SecureStore.forget(context, SOURCE)
        prefs.edit { clear() }
        _login.value = null
        _library.value = emptySet()
    }

    /** What was downloaded of each game: its manifests and build, to tell an update later. */
    fun recordInstall(appId: Int, buildId: Long?, manifests: Map<Int, Long>) = prefs.edit {
        putString("install_$appId", GameUpdates.SteamRecord(buildId?.toString(), manifests).encode())
    }

    /** What was downloaded of [appId], or null. */
    fun installRecord(appId: Int): GameUpdates.SteamRecord? = GameUpdates.SteamRecord.decode(prefs.getString("install_$appId", null))

    private companion object {
        const val SOURCE = "steam"
        const val APPS = "apps"
        const val CHECKED = "checked_at"
        const val EXPIRED = "expired"
        const val IDLE_MS = 60_000L
    }
}
