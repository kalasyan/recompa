package io.github.kalasyan.recompa.data

import io.github.kalasyan.recompa.core.romm.OkHttpRommApi
import io.github.kalasyan.recompa.core.romm.RommApi
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * The HTTP client for the player's RomM server, apart from [Http] (Recompa's own servers): its own
 * timeouts, and nothing of it is logged. OkHttp drops the Authorization header when a redirect
 * goes to another host, so the token only ever reaches the server it was given for.
 */
object RommHttp {
    fun newClient(userAgent: String): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            chain.proceed(chain.request().newBuilder().header("User-Agent", userAgent).build())
        }
        .build()

    val client: OkHttpClient by lazy { newClient(Http.userAgent) }

    val api: RommApi by lazy { OkHttpRommApi(client) }

    /** For game files: no read timeout beyond a stalled connection (a game can take an hour). */
    val downloadClient: OkHttpClient by lazy { client.newBuilder().readTimeout(2, TimeUnit.MINUTES).build() }
}
