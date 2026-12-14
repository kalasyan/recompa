package io.github.kalasyan.recompa

import android.app.Application
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import io.github.kalasyan.recompa.data.DownloadStorage
import io.github.kalasyan.recompa.data.DriverManager
import io.github.kalasyan.recompa.data.UserPrefs
import io.github.kalasyan.recompa.data.VoteStore
import io.github.kalasyan.recompa.display.SecondScreen
import io.github.kalasyan.recompa.install.InstallManager
import io.github.kalasyan.recompa.install.UpdateCheckWorker
import io.github.kalasyan.recompa.sources.GameNativeSource
import io.github.kalasyan.recompa.sources.PcCopier
import io.github.kalasyan.recompa.sources.SourceChoices
import io.github.kalasyan.recompa.sources.SourceMatchStore
import io.github.kalasyan.recompa.sources.RommConnect
import io.github.kalasyan.recompa.data.RommAccount
import io.github.kalasyan.recompa.data.RommHttp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class RecompaApplication : Application(), SingletonImageLoader.Factory {
    val installManager: InstallManager by lazy { InstallManager(this, storage, prefs::storageFor) }
    val storage: DownloadStorage by lazy { DownloadStorage(this) }
    val prefs: UserPrefs by lazy { UserPrefs(this) }
    val votes: VoteStore by lazy { VoteStore(this) }
    val secondScreen: SecondScreen by lazy { SecondScreen(this, prefs) }
    val drivers: DriverManager by lazy { DriverManager(this) }
    val gameNative: GameNativeSource by lazy { GameNativeSource(this, prefs) }
    val pcCopier: PcCopier by lazy { PcCopier(this) }
    val sourceChoices: SourceChoices by lazy { SourceChoices(this) }
    val sourceMatches: SourceMatchStore by lazy { SourceMatchStore(this) }
    val romm: RommAccount by lazy { RommAccount(this) }
    val rommConnect: RommConnect by lazy { RommConnect(romm, RommHttp.api, CoroutineScope(SupervisorJob() + Dispatchers.Main)) }

    override fun onCreate() {
        super.onCreate()
        UpdateCheckWorker.schedule(this)
    }

    /**
     * Cover art is cached on disk, so the library still has its covers offline. A short connect
     * timeout: when a CDN is blocked (Cloudflare during football matches in Spain) the cover moves
     * on to its next source in seconds instead of OkHttp's default ten.
     */
    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .crossfade(true)
            .components {
                val client = OkHttpClient.Builder()
                    .connectTimeout(4, TimeUnit.SECONDS)
                    .readTimeout(20, TimeUnit.SECONDS)
                    .build()
                add(OkHttpNetworkFetcherFactory(callFactory = client))
            }
            .build()
}
