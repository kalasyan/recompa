package io.github.kalasyan.recompa.steam

import `in`.dragonbra.javasteam.networking.steam3.Connection
import `in`.dragonbra.javasteam.networking.steam3.IConnectionFactory
import `in`.dragonbra.javasteam.networking.steam3.NetMsgEventArgs
import `in`.dragonbra.javasteam.networking.steam3.ProtocolTypes
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Connections to Steam's servers: TCP as JavaSteam does it, and WebSockets over port 443 with
 * OkHttp. JavaSteam's own WebSockets do their own TLS check, which Android turns down when the
 * app has a network security config per domain; OkHttp uses Android's. Port 443 gets through
 * networks that block Steam's TCP port 27017 (workplaces, schools, public Wi-Fi, some carriers).
 */
internal class SteamConnections(private val trail: SteamTrail) : IConnectionFactory {

    override fun createConnection(
        configuration: `in`.dragonbra.javasteam.steam.steamclient.configuration.SteamConfiguration,
        protocol: java.util.EnumSet<ProtocolTypes>,
    ): Connection? =
        if (protocol.contains(ProtocolTypes.WEB_SOCKET)) OkHttpWebSocketConnection(http, trail) else IConnectionFactory.DEFAULT.createConnection(configuration, protocol)

    private companion object {
        val http: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .pingInterval(20, TimeUnit.SECONDS)
            .build()
    }
}

/** One WebSocket to a Steam server (`wss://host:port/cmsocket/`), each message one binary frame. */
internal class OkHttpWebSocketConnection(private val http: OkHttpClient, private val trail: SteamTrail) : Connection() {
    @Volatile private var socket: WebSocket? = null
    @Volatile private var endpoint: InetSocketAddress? = null
    private val ended = AtomicBoolean(false)
    @Volatile private var opened = false

    override fun connect(endPoint: InetSocketAddress, timeout: Int) {
        endpoint = endPoint
        ended.set(false)
        val client = if (timeout > 0) http.newBuilder().connectTimeout(timeout.toLong(), TimeUnit.MILLISECONDS).build() else http
        val request = Request.Builder().url("wss://${endPoint.hostString}:${endPoint.port}/cmsocket/").build()
        socket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                opened = true
                onConnected()
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) =
                onNetMsgReceived(NetMsgEventArgs(bytes.toByteArray(), endPoint))

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(NORMAL, null)
                end(false)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = end(false)

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                // Before the socket opened: why it couldn't (blocked, TLS, DNS, the device's clock...).
                if (!opened) trail.add("443 " + (response?.code?.let { "HTTP $it" } ?: t.javaClass.simpleName))
                end(false)
            }
        })
    }

    override fun disconnect(userInitiated: Boolean) {
        val s = socket ?: return
        // Reported on another thread, as JavaSteam's own connections do: its client is still
        // inside disconnect() here.
        Thread({
            runCatching { s.close(NORMAL, null) }
            end(userInitiated)
        }, "steam-ws-close").apply { isDaemon = true }.start()
    }

    private fun end(userInitiated: Boolean) {
        if (!ended.compareAndSet(false, true)) return
        socket?.cancel()
        socket = null
        onDisconnected(userInitiated)
    }

    override fun send(data: ByteArray) {
        if (socket?.send(data.toByteString()) != true) end(false)
    }

    override fun getLocalIP(): InetAddress = InetAddress.getLoopbackAddress()

    override fun getCurrentEndPoint(): InetSocketAddress? = endpoint

    override fun getProtocolTypes(): ProtocolTypes = ProtocolTypes.WEB_SOCKET

    private companion object {
        const val NORMAL = 1000
    }
}
