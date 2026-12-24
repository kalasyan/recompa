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

/**
 * Why talking to Steam failed, in the player's terms. [message], when there is one, is a short
 * note of what failed (shown to the player to report it).
 */
class SteamException(val reason: Reason, message: String? = null) : Exception(message) {
    enum class Reason { UNREACHABLE, SIGNED_OUT, NOT_OWNED, PASSWORD_BRANCH, NO_DEPOTS, MISSING_DLC, RATE_LIMITED, FAILED }
}

/**
 * One connection to Steam with JavaSteam: connect, sign in (with the saved refresh token, or by
 * QR or name and password during pairing), and the calls Recompa needs: licenses, app and package
 * info (PICS), depot keys, manifests and chunks from Steam's CDN. Opened when needed and closed by
 * its owner when idle. Nothing here logs tokens, the account, the steamid or paths.
 */
class SteamSession : Closeable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    // TCP to Steam's servers (port 27017, Steam's own encryption) and, where that port is blocked,
    // WebSockets over port 443 with OkHttp (see [SteamConnections]). Recompa asks Steam's
    // directory for both lists itself and alternates them, so a blocked port costs one attempt.
    /** What happened while connecting (kinds of failure only: no addresses, tokens or account). */
    val trail = SteamTrail()
    val client = SteamClient(SteamConfiguration.create {
        it.withProtocolTypes(java.util.EnumSet.of(ProtocolTypes.TCP, ProtocolTypes.WEB_SOCKET))
            .withConnectionFactory(SteamConnections(trail))
            .withDirectoryFetch(false)
            .withServerListProvider(SteamServers)
    })
    private val manager = CallbackManager(client)
    private val user = requireNotNull(client.getHandler<SteamUser>())
    private val apps = requireNotNull(client.getHandler<SteamApps>())
    private val content = requireNotNull(client.getHandler<SteamContent>())
    @Volatile private var connected = CompletableDeferred<Boolean>()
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
            // Recompa's own disconnect between attempts must not fail the next attempt.
            if (!it.isUserInitiated && !connected.isCompleted) connected.complete(false)
            if (!loggedOn.isCompleted) loggedOn.completeExceptionally(SteamException(SteamException.Reason.UNREACHABLE, trail.note("logon: disconnected")))
        }
        manager.subscribe(LoggedOnCallback::class.java) { loggedOn.complete(it) }
        manager.subscribe(LicenseListCallback::class.java) { if (it.result == EResult.OK) licenses.complete(it.licenseList) }
        Thread({ while (running) runCatching { manager.runWaitCallbacks(500) } }, "steam-callbacks").apply { isDaemon = true }.start()
    }

    /**
     * Connects to one of Steam's servers. A server that doesn't answer is marked bad by JavaSteam,
     * so each new attempt goes to the next one (port 443 and TCP alternate).
     */
    suspend fun connect() {
        SteamTrail.listen()
        repeat(CONNECT_TRIES) {
            connected = CompletableDeferred()
            // Off the main thread: the server list is fetched over the network here.
            kotlinx.coroutines.withContext(Dispatchers.IO) { SteamTrail.current = trail; client.connect() }
            val ok = runCatching { withTimeout(TRY_MS) { connected.await() } }.getOrElse { trail.add("timeout"); false }
            if (ok) return
            kotlinx.coroutines.withContext(Dispatchers.IO) { runCatching { client.disconnect() } }
        }
        throw SteamException(SteamException.Reason.UNREACHABLE, trail.note("connect"))
    }

    /** Signs in with a saved refresh token. */
    suspend fun logOn(accountName: String, refreshToken: String) {
        loggedOn = CompletableDeferred()
        licenses = CompletableDeferred()
        user.logOn(LogOnDetails(username = accountName, accessToken = refreshToken, shouldRememberPassword = true))
        val result = runCatching { withTimeout(CONNECT_MS) { loggedOn.await() } }.getOrElse {
            throw it as? SteamException ?: SteamException(SteamException.Reason.UNREACHABLE, trail.note("logon: no answer"))
        }
        when (result.result) {
            EResult.OK -> accountId = result.clientSteamID?.accountID ?: 0
            EResult.InvalidPassword, EResult.AccessDenied, EResult.Expired, EResult.Revoked, EResult.InvalidSignature ->
                throw SteamException(SteamException.Reason.SIGNED_OUT)
            EResult.RateLimitExceeded, EResult.AccountLoginDeniedThrottle -> throw SteamException(SteamException.Reason.RATE_LIMITED)
            EResult.ServiceUnavailable, EResult.TryAnotherCM, EResult.Busy ->
                throw SteamException(SteamException.Reason.UNREACHABLE, "logon: ${result.result}")
            else -> throw SteamException(SteamException.Reason.FAILED, "logon: ${result.result}")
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
        const val TRY_MS = 15_000L
        const val CONNECT_TRIES = 4
    }
}

/**
 * Steam's servers from its directory over OkHttp, kept for an hour: TCP ("netfilter", port 27017)
 * and WebSockets on port 443, alternated so that a network blocking one kind still connects on
 * the next attempt. If the directory can't be reached, the last list (or none) is used.
 */
private object SteamServers : IServerListProvider {
    private val http = okhttp3.OkHttpClient.Builder().callTimeout(15, java.util.concurrent.TimeUnit.SECONDS).build()
    @Volatile private var servers: List<ServerRecord> = emptyList()
    @Volatile private var fetchedAt: Instant = Instant.EPOCH

    override val lastServerListRefresh: Instant get() = fetchedAt

    private var turn = 0

    /**
     * Each new session starts one TCP and one port 443 server further down the list, so trying
     * again (or the retry after TryAnotherCM) doesn't land on the same server.
     */
    @Synchronized
    override fun fetchServerList(): List<ServerRecord> {
        val list = currentList()
        if (list.isEmpty()) return list
        // Each kind rotated on its own, then alternated again with the first kind of the list first.
        val t = turn++
        val (first, second) = list.partition { it.protocolTypes == list.first().protocolTypes }
        fun List<ServerRecord>.rotated() = if (isEmpty()) this else (t % size).let { drop(it) + take(it) }
        val a = first.rotated()
        val b = second.rotated()
        return buildList { for (i in 0 until maxOf(a.size, b.size)) { a.getOrNull(i)?.let(::add); b.getOrNull(i)?.let(::add) } }
    }

    private fun currentList(): List<ServerRecord> {
        if (servers.isNotEmpty() && Instant.now().isBefore(fetchedAt.plusSeconds(3600))) return servers
        val tcp = endpoints("netfilter").mapNotNull { (host, port) -> runCatching { ServerRecord.createServer(host, port, ProtocolTypes.TCP) }.getOrNull() }
        val ws = endpoints("websockets").filter { it.second == 443 }
            .mapNotNull { (host, port) -> runCatching { ServerRecord.createServer(host, port, ProtocolTypes.WEB_SOCKET) }.getOrNull() }
        val fresh = buildList {
            // Port 443 first: most of the TCP servers the directory lists don't answer on 27017
            // any more (December 2026), and a dead first server was the whole sign-in failing.
            for (i in 0 until maxOf(tcp.size, ws.size)) {
                ws.getOrNull(i)?.let(::add)
                tcp.getOrNull(i)?.let(::add)
            }
        }
        if (fresh.isNotEmpty()) {
            servers = fresh
            fetchedAt = Instant.now()
        }
        // Steam's directory (api.steampowered.com) unreachable, blocked, or turned down over HTTPS
        // (a device whose date is wrong): a few of Steam's TCP servers (no HTTPS, so the date
        // doesn't matter) and port 443 servers by name, alternated, so the sign-in can still try.
        return servers.ifEmpty {
            SteamTrail.current?.add("no directory")
            buildList {
                for (i in 0 until maxOf(FALLBACK_TCP.size, FALLBACK.size)) {
                    FALLBACK_TCP.getOrNull(i)?.let { runCatching { ServerRecord.createServer(it, 27017, ProtocolTypes.TCP) }.getOrNull() }?.let(::add)
                    FALLBACK.getOrNull(i)?.let { runCatching { ServerRecord.createServer(it, 443, ProtocolTypes.WEB_SOCKET) }.getOrNull() }?.let(::add)
                }
            }
        }
    }

    private fun endpoints(type: String): List<Pair<String, Int>> = runCatching {
        http.newCall(okhttp3.Request.Builder().url("$DIRECTORY&cmtype=$type").build()).execute().use { r ->
            val list = org.json.JSONObject(r.body.string()).getJSONObject("response").getJSONArray("serverlist")
            (0 until list.length()).mapNotNull { i ->
                val endpoint = list.getJSONObject(i).optString("endpoint")
                val port = endpoint.substringAfterLast(':').toIntOrNull() ?: return@mapNotNull null
                endpoint.substringBeforeLast(':') to port
            }
        }
    }.getOrElse {
        SteamTrail.current?.add("directory " + SteamTrail.kind(it))
        emptyList()
    }

    override fun updateServerList(endpoints: List<ServerRecord>) = Unit

    private const val DIRECTORY = "https://api.steampowered.com/ISteamDirectory/GetCMListForConnect/v1/?cellid=0"
    private val FALLBACK = listOf(
        "cmp1-ord1.steamserver.net", "cmp1-sea1.steamserver.net", "cmp1-dfw2.steamserver.net",
        "cmp1-lax1.steamserver.net", "cmp2-ord1.steamserver.net", "cmp1-sgp1.steamserver.net",
    )

    /** Steam's TCP servers ("netfilter") that answered on 27017 in December 2026. */
    private val FALLBACK_TCP = listOf("162.254.196.67", "155.133.248.38", "162.254.197.39", "162.254.192.101", "162.254.193.102")
}

/**
 * A short record of what went wrong while connecting to Steam, to show with the error so a
 * player's screenshot says why: the kind of each failure (an exception's class, "timeout"...),
 * never addresses, tokens or the account. JavaSteam reports its TCP failures only to its log
 * listeners, so one listener writes them to the trail of the session that is connecting.
 */
class SteamTrail {
    private val events = java.util.concurrent.ConcurrentLinkedQueue<String>()

    fun add(event: String) {
        val e = event.take(60)
        if (events.size < MAX && e !in events) events.add(e)
    }

    /** "[stage] event, event…" for the error message. */
    fun note(stage: String): String = (listOf(stage) + events).joinToString(" · ")

    companion object {
        private const val MAX = 12
        @Volatile var current: SteamTrail? = null
        private val listening = java.util.concurrent.atomic.AtomicBoolean(false)
        /** Shown in the trail when a server's certificate isn't valid at the device's date. */
        const val CLOCK = "clock"

        /**
         * The kind of [t]: [CLOCK] when HTTPS failed because a certificate is expired or not yet
         * valid at the device's date (the device's clock is wrong), else the exception's class.
         */
        fun kind(t: Throwable): String {
            var c: Throwable? = t
            while (c != null) {
                if (c is java.security.cert.CertificateExpiredException || c is java.security.cert.CertificateNotYetValidException) return CLOCK
                c = c.cause
            }
            return t.javaClass.simpleName
        }

        private val NETWORK = setOf("TcpConnection", "EnvelopeEncryptedConnection", "CMClient", "SmartCMServerList")

        fun listen() {
            if (!listening.compareAndSet(false, true)) return
            `in`.dragonbra.javasteam.util.log.LogManager.addListener(object : `in`.dragonbra.javasteam.util.log.LogListener {
                override fun onLog(clazz: Class<*>, message: String?, throwable: Throwable?) = record(clazz, message, throwable)
                override fun onError(clazz: Class<*>, message: String?, throwable: Throwable?) = record(clazz, message, throwable)
            })
        }

        private fun record(clazz: Class<*>, message: String?, throwable: Throwable?) {
            if (clazz.simpleName !in NETWORK) return
            val trail = current ?: return
            when {
                throwable != null -> trail.add("tcp " + throwable.javaClass.simpleName)
                message == null -> Unit
                message.startsWith("Timed out while connecting") -> trail.add("tcp timeout")
                message.startsWith("Encryption") || message.contains("universe") -> trail.add("tcp encryption")
                message.startsWith("No CM servers") -> trail.add("no servers")
            }
        }
    }
}
