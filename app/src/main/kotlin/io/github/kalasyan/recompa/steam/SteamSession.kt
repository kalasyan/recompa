package io.github.kalasyan.recompa.steam

import `in`.dragonbra.javasteam.enums.EResult
import `in`.dragonbra.javasteam.steam.authentication.AuthSessionDetails
import `in`.dragonbra.javasteam.steam.authentication.IAuthenticator
import `in`.dragonbra.javasteam.steam.authentication.QrAuthSession
import `in`.dragonbra.javasteam.steam.cdn.Client
import `in`.dragonbra.javasteam.steam.cdn.DepotChunk
import `in`.dragonbra.javasteam.steam.cdn.Server
import `in`.dragonbra.javasteam.steam.handlers.steamapps.License
import `in`.dragonbra.javasteam.steam.handlers.steamapps.PICSRequest
import `in`.dragonbra.javasteam.steam.handlers.steamapps.SteamApps
import `in`.dragonbra.javasteam.steam.handlers.steamapps.callback.LicenseListCallback
import `in`.dragonbra.javasteam.steam.handlers.steamcontent.SteamContent
import `in`.dragonbra.javasteam.steam.handlers.steamuser.LogOnDetails
import `in`.dragonbra.javasteam.steam.handlers.steamuser.SteamUser
import `in`.dragonbra.javasteam.steam.handlers.steamuser.callback.LoggedOnCallback
import `in`.dragonbra.javasteam.networking.steam3.ProtocolTypes
import `in`.dragonbra.javasteam.steam.steamclient.SteamClient
import `in`.dragonbra.javasteam.steam.steamclient.configuration.SteamConfiguration
import `in`.dragonbra.javasteam.steam.discovery.IServerListProvider
import `in`.dragonbra.javasteam.steam.discovery.ServerRecord
import java.time.Instant
import `in`.dragonbra.javasteam.steam.steamclient.callbackmgr.CallbackManager
import `in`.dragonbra.javasteam.steam.steamclient.callbacks.ConnectedCallback
import `in`.dragonbra.javasteam.steam.steamclient.callbacks.DisconnectedCallback
import `in`.dragonbra.javasteam.types.ChunkData
import `in`.dragonbra.javasteam.types.DepotManifest
import `in`.dragonbra.javasteam.types.KeyValue
import io.github.kalasyan.recompa.core.steam.SteamBranch
import io.github.kalasyan.recompa.core.steam.SteamDepot
import io.github.kalasyan.recompa.core.steam.SteamLicense
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.future.await
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import java.io.Closeable
import java.util.concurrent.ConcurrentHashMap

/** Why talking to Steam failed, in the player's terms. */
class SteamException(val reason: Reason, message: String? = null) : Exception(message) {
    enum class Reason { UNREACHABLE, SIGNED_OUT, NOT_OWNED, PASSWORD_BRANCH, NO_DEPOTS, RATE_LIMITED, FAILED }
}

/**
 * One connection to Steam with JavaSteam: connect, sign in (with the saved refresh token, or by
 * QR or name and password during pairing), and the calls Recompa needs: licenses, app and package
 * info (PICS), depot keys, manifests and chunks from Steam's CDN. Opened when needed and closed by
 * its owner when idle. Nothing here logs tokens, the account, the steamid or paths.
 */
class SteamSession : Closeable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    // TCP to Steam's servers (Steam's own encryption): JavaSteam's websockets do their own TLS
    // check, which Android turns down when the app has a network security config per domain.
    // Steam's directory lists TCP servers only when asked for them, so Recompa asks itself.
    val client = SteamClient(SteamConfiguration.create {
        it.withProtocolTypes(ProtocolTypes.TCP).withDirectoryFetch(false).withServerListProvider(TcpServers)
    })
    private val manager = CallbackManager(client)
    private val user = requireNotNull(client.getHandler<SteamUser>())
    private val apps = requireNotNull(client.getHandler<SteamApps>())
    private val content = requireNotNull(client.getHandler<SteamContent>())
    private val connected = CompletableDeferred<Boolean>()
    private var loggedOn = CompletableDeferred<LoggedOnCallback>()
    private var licenses = CompletableDeferred<List<License>>()
    @Volatile private var running = true
    private val depotKeys = ConcurrentHashMap<Int, ByteArray>()
    private val cdnMutex = Mutex()
    private var cdn: Client? = null
    private var servers: List<Server> = emptyList()

    /** The account's id (the low 32 bits of its steamid), once signed in. */
    var accountId: Long = 0
        private set

    init {
        manager.subscribe(ConnectedCallback::class.java) { connected.complete(true) }
        manager.subscribe(DisconnectedCallback::class.java) {
            if (!connected.isCompleted) connected.complete(false)
            if (!loggedOn.isCompleted) loggedOn.completeExceptionally(SteamException(SteamException.Reason.UNREACHABLE))
        }
        manager.subscribe(LoggedOnCallback::class.java) { loggedOn.complete(it) }
        manager.subscribe(LicenseListCallback::class.java) { if (it.result == EResult.OK) licenses.complete(it.licenseList) }
        Thread({ while (running) runCatching { manager.runWaitCallbacks(500) } }, "steam-callbacks").apply { isDaemon = true }.start()
    }

    suspend fun connect() {
        // Off the main thread: the server list is fetched over the network here.
        kotlinx.coroutines.withContext(Dispatchers.IO) { client.connect() }
        val ok = runCatching { withTimeout(CONNECT_MS) { connected.await() } }.getOrDefault(false)
        if (!ok) throw SteamException(SteamException.Reason.UNREACHABLE)
    }

    /** Signs in with a saved refresh token. */
    suspend fun logOn(accountName: String, refreshToken: String) {
        loggedOn = CompletableDeferred()
        licenses = CompletableDeferred()
        user.logOn(LogOnDetails(username = accountName, accessToken = refreshToken, shouldRememberPassword = true))
        val result = runCatching { withTimeout(CONNECT_MS) { loggedOn.await() } }.getOrElse { throw SteamException(SteamException.Reason.UNREACHABLE) }
        when (result.result) {
            EResult.OK -> accountId = result.clientSteamID?.accountID ?: 0
            EResult.InvalidPassword, EResult.AccessDenied, EResult.Expired, EResult.Revoked, EResult.InvalidSignature ->
                throw SteamException(SteamException.Reason.SIGNED_OUT)
            EResult.RateLimitExceeded, EResult.AccountLoginDeniedThrottle -> throw SteamException(SteamException.Reason.RATE_LIMITED)
            EResult.ServiceUnavailable, EResult.TryAnotherCM, EResult.Busy -> throw SteamException(SteamException.Reason.UNREACHABLE)
            else -> throw SteamException(SteamException.Reason.FAILED)
        }
    }

    /** Starts a QR sign-in: the URL to show (it can change: [QrAuthSession.challengeUrlChanged]). */
    suspend fun beginQr(deviceName: String): QrAuthSession {
        val details = AuthSessionDetails().apply { this.deviceFriendlyName = deviceName; persistentSession = true }
        return client.authentication.beginAuthSessionViaQR(details).await()
    }

    /** Starts a sign-in with name and password; Steam Guard asks [authenticator] for codes. The password isn't kept. */
    suspend fun beginCredentials(name: String, password: String, guardData: String?, deviceName: String, authenticator: IAuthenticator) =
        client.authentication.beginAuthSessionViaCredentials(
            AuthSessionDetails().apply {
                username = name
                this.password = password
                this.guardData = guardData
                deviceFriendlyName = deviceName
                persistentSession = true
                this.authenticator = authenticator
            },
        ).await()

    /** The account's licenses (after [logOn]), as core sees them. */
    suspend fun licenses(): List<SteamLicense> =
        runCatching { withTimeout(CONNECT_MS) { licenses.await() } }.getOrElse { throw SteamException(SteamException.Reason.UNREACHABLE) }
            .map { SteamLicense(it.packageID, it.ownerAccountID) }

    private suspend fun accessTokens(appIds: List<Int>, packageIds: List<Int>): Pair<Map<Int, Long>, Map<Int, Long>> {
        val t = apps.picsGetAccessTokens(appIds, packageIds).await()
        return t.appTokens to t.packageTokens
    }

    /** The apps of each package (PICS). */
    suspend fun appsOfPackages(packageIds: List<Int>): Map<Int, List<Int>> {
        val out = HashMap<Int, List<Int>>()
        for (batch in packageIds.chunked(100)) {
            val (_, tokens) = accessTokens(emptyList(), batch)
            val result = apps.picsGetProductInfo(emptyList(), batch.map { PICSRequest(it, tokens[it] ?: 0L) }).await()
            for (cb in result.results) for ((id, info) in cb.packages) {
                out[id] = info.keyValues["appids"].children.mapNotNull { it.asInteger(-1).takeIf { a -> a > 0 } }
            }
        }
        return out
    }

    /** An app's PICS info: its depots, branches and installdir. */
    suspend fun appInfo(appId: Int): AppInfo {
        val (tokens, _) = accessTokens(listOf(appId), emptyList())
        val result = apps.picsGetProductInfo(listOf(PICSRequest(appId, tokens[appId] ?: 0L)), emptyList()).await()
        val kv = result.results.firstNotNullOfOrNull { it.apps[appId] }?.keyValues ?: throw SteamException(SteamException.Reason.NOT_OWNED)
        return parseAppInfo(kv)
    }

    data class AppInfo(val depots: List<SteamDepot>, val branches: List<SteamBranch>, val installdir: String?, val buildId: Long?)

    private fun parseAppInfo(kv: KeyValue): AppInfo {
        val depotsKv = kv["depots"]
        val branches = depotsKv["branches"].children.map { b -> SteamBranch(b.name ?: "", b["pwdrequired"].asBoolean(false)) }
        val depots = depotsKv.children.mapNotNull { d ->
            val id = d.name?.toIntOrNull() ?: return@mapNotNull null
            val config = d["config"]
            SteamDepot(
                id = id,
                oslist = config["oslist"].value?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }?.toSet().orEmpty(),
                language = config["language"].value?.takeIf { it.isNotBlank() },
                manifests = d["manifests"].children.mapNotNull { m -> m["gid"].value?.toLongOrNull()?.let { (m.name ?: "") to it } }.toMap(),
                osarch = config["osarch"].value?.takeIf { it.isNotBlank() },
                sharedInstall = d["sharedinstall"].asBoolean(false) || d["depotfromapp"].value != null,
                dlcAppId = d["dlcappid"].value?.toIntOrNull(),
            )
        }
        val installdir = kv["config"]["installdir"].value
        val buildId = depotsKv["branches"]["public"]["buildid"].value?.toLongOrNull()
        return AppInfo(depots, branches, installdir, buildId)
    }

    suspend fun depotKey(appId: Int, depotId: Int): ByteArray = depotKeys[depotId] ?: run {
        val cb = apps.getDepotDecryptionKey(depotId, appId).await()
        if (cb.result != EResult.OK) throw SteamException(SteamException.Reason.NOT_OWNED)
        cb.depotKey.also { depotKeys[depotId] = it }
    }

    private suspend fun cdn(): Pair<Client, List<Server>> = cdnMutex.withLock {
        val c = cdn ?: Client(client).also { cdn = it }
        if (servers.isEmpty()) {
            servers = content.getServersForSteamPipe(parentScope = scope).await()
                .filter { it.type == "SteamCache" || it.type == "CDN" }.sortedBy { it.weightedLoad }
            if (servers.isEmpty()) throw SteamException(SteamException.Reason.UNREACHABLE)
        }
        c to servers
    }

    /** A depot's manifest (file names already readable). */
    suspend fun manifest(appId: Int, depotId: Int, manifestId: Long, branch: String): DepotManifest {
        val code = content.getManifestRequestCode(depotId, appId, manifestId, branch, null, scope).await()
        val key = depotKey(appId, depotId)
        val (c, list) = cdn()
        var last: Exception? = null
        for (server in list.take(3)) {
            try {
                val m = c.downloadManifest(depotId, manifestId, code.toULong(), server, key)
                if (m.filenamesEncrypted) m.decryptFilenames(key)
                return m
            } catch (e: Exception) {
                last = e
            }
        }
        throw SteamException(SteamException.Reason.UNREACHABLE, last?.javaClass?.simpleName)
    }

    /** One chunk, decrypted, decompressed and checked: its bytes. */
    suspend fun chunk(appId: Int, depotId: Int, chunk: ChunkData): ByteArray {
        val key = depotKey(appId, depotId)
        val (c, list) = cdn()
        var last: Exception? = null
        for (server in list.take(4)) {
            try {
                val compressed = ByteArray(chunk.compressedLength)
                c.downloadDepotChunk(depotId, chunk, server, compressed, key)
                val out = ByteArray(chunk.uncompressedLength)
                val n = DepotChunk.process(chunk, compressed, out, key)
                return if (n == out.size) out else out.copyOf(n)
            } catch (e: Exception) {
                last = e
            }
        }
        throw SteamException(SteamException.Reason.UNREACHABLE, last?.javaClass?.simpleName)
    }

    override fun close() {
        running = false
        depotKeys.values.forEach { it.fill(0) }
        depotKeys.clear()
        // Logging off writes to the socket: never on the main thread (Cancel in the sign-in).
        Thread({
            runCatching { user.logOff() }
            runCatching { client.disconnect() }
            runCatching { cdn?.close() }
        }, "steam-close").apply { isDaemon = true }.start()
    }

    private companion object {
        const val CONNECT_MS = 30_000L
    }
}

/** Steam's TCP servers ("netfilter"), from its directory over OkHttp; kept for an hour. */
private object TcpServers : IServerListProvider {
    private val http = okhttp3.OkHttpClient.Builder().callTimeout(15, java.util.concurrent.TimeUnit.SECONDS).build()
    @Volatile private var servers: List<ServerRecord> = emptyList()
    @Volatile private var fetchedAt: Instant = Instant.EPOCH

    override val lastServerListRefresh: Instant get() = fetchedAt

    @Synchronized
    override fun fetchServerList(): List<ServerRecord> {
        if (servers.isNotEmpty() && Instant.now().isBefore(fetchedAt.plusSeconds(3600))) return servers
        val fresh = runCatching {
            http.newCall(okhttp3.Request.Builder().url(DIRECTORY).build()).execute().use { r ->
                val list = org.json.JSONObject(r.body.string()).getJSONObject("response").getJSONArray("serverlist")
                (0 until list.length()).mapNotNull { i ->
                    val endpoint = list.getJSONObject(i).optString("endpoint")
                    val host = endpoint.substringBeforeLast(':')
                    val port = endpoint.substringAfterLast(':').toIntOrNull() ?: return@mapNotNull null
                    ServerRecord.createServer(host, port, ProtocolTypes.TCP)
                }
            }
        }.getOrDefault(emptyList())
        if (fresh.isNotEmpty()) {
            servers = fresh
            fetchedAt = Instant.now()
        }
        return servers
    }

    override fun updateServerList(endpoints: List<ServerRecord>) = Unit

    private const val DIRECTORY = "https://api.steampowered.com/ISteamDirectory/GetCMListForConnect/v1/?cellid=0&cmtype=netfilter"
}
