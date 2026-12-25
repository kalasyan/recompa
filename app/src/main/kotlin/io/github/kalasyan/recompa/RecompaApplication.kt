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
import io.github.kalasyan.recompa.sources.LocalFolderSource
import io.github.kalasyan.recompa.sources.PcCopier
import io.github.kalasyan.recompa.sources.SourceChoices
import io.github.kalasyan.recompa.sources.SourceMatchStore
import io.github.kalasyan.recompa.sources.RommConnect
import io.github.kalasyan.recompa.sources.RommChoices
import io.github.kalasyan.recompa.sources.RommDownloads
import io.github.kalasyan.recompa.sources.GameDownloads
import io.github.kalasyan.recompa.steam.SteamAccount
import io.github.kalasyan.recompa.epic.EpicAccount
import io.github.kalasyan.recompa.epic.EpicDownloads
import io.github.kalasyan.recompa.gog.GogAccount
import io.github.kalasyan.recompa.gog.GogDownloads
import io.github.kalasyan.recompa.steam.SteamConnect
import io.github.kalasyan.recompa.steam.SteamDownloads
import io.github.kalasyan.recompa.sources.RommSource
import io.github.kalasyan.recompa.sources.RommSuggester
import io.github.kalasyan.recompa.data.RommAccount
import io.github.kalasyan.recompa.data.RommHttp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class RecompaApplication : Application(), SingletonImageLoader.Factory {
    val installManager: InstallManager by lazy { InstallManager(this, storage, prefs::storageFor) }
    val storage: DownloadStorage by lazy { DownloadStorage(this) }
    val prefs: UserPrefs by lazy { UserPrefs(this) }
    val votes: VoteStore by lazy { VoteStore(this) }
    val secondScreen: SecondScreen by lazy { SecondScreen(this, prefs) }
    val drivers: DriverManager by lazy { DriverManager(this) }
    val externalApps: io.github.kalasyan.recompa.data.ExternalApps by lazy { io.github.kalasyan.recompa.data.ExternalApps(this) }
    val localFolder: LocalFolderSource by lazy { LocalFolderSource(this, prefs) }
    val pcCopier: PcCopier by lazy { PcCopier(this) }
    val sourceChoices: SourceChoices by lazy { SourceChoices(this) }
    val sourceMatches: SourceMatchStore by lazy { SourceMatchStore(this) }
    val romm: RommAccount by lazy { RommAccount(this) }
    val rommSource: RommSource by lazy { RommSource(romm, RommHttp.api) }
    val rommChoices: RommChoices by lazy { RommChoices(this) }
    val steam: SteamAccount by lazy { SteamAccount(this) }
    val steamDownloads: SteamDownloads by lazy { SteamDownloads(steam) }
    val steamConnect: SteamConnect by lazy { SteamConnect(steam, CoroutineScope(SupervisorJob() + Dispatchers.Main)) }
    val gog: GogAccount by lazy { GogAccount(this) }
    val gogDownloads: GogDownloads by lazy { GogDownloads(gog) }
    val epic: EpicAccount by lazy { EpicAccount(this) }
    val epicDownloads: EpicDownloads by lazy { EpicDownloads(epic) }
    val gameDownloads: GameDownloads by lazy {
        GameDownloads(this) { source ->
            when (source) {
                io.github.kalasyan.recompa.core.gog.GogContent.SOURCE ->
                    gog.login.value?.takeIf { !it.expired }?.let { gogDownloads.byteSource }
                io.github.kalasyan.recompa.core.epic.EpicContent.SOURCE ->
                    epic.login.value?.takeIf { !it.expired }?.let { epicDownloads.byteSource }
                io.github.kalasyan.recompa.core.steam.SteamPlanner.SOURCE ->
                    steam.login.value?.takeIf { !it.expired }?.let { steamDownloads.byteSource }
                RommSource.ID -> romm.connection.value?.let { c ->
                    io.github.kalasyan.recompa.core.download.HttpByteSource(RommHttp.downloadClient, mapOf("Authorization" to "Bearer ${c.token}"))
                }
                else -> null
            }
        }
    }
    val rommDownloads: RommDownloads by lazy { RommDownloads(romm, gameDownloads) }
    val rommSuggester: RommSuggester by lazy { RommSuggester(this, romm, rommSource, rommChoices, sourceMatches) }
    val portFolders by lazy { io.github.kalasyan.recompa.sources.PortFolders(this) }
    val filesReady by lazy { io.github.kalasyan.recompa.sources.FilesReadyMarks(this) }
    val storeOffers by lazy { io.github.kalasyan.recompa.sources.StoreOffers(this) }
    val updateFlags by lazy { io.github.kalasyan.recompa.sources.UpdateFlags(this) }
    val storePlans by lazy { io.github.kalasyan.recompa.sources.StorePlans(this) }
    val updateChecker by lazy { io.github.kalasyan.recompa.sources.GameUpdateChecker(this) }
    val rommConnect: RommConnect by lazy { RommConnect(romm, RommHttp.api, CoroutineScope(SupervisorJob() + Dispatchers.Main)) }

    override fun onCreate() {
        super.onCreate()
        UpdateCheckWorker.schedule(this)
        // A port installed for the first time: is its ROM on the player's RomM?
        installManager.onFirstInstall = { portId ->
            if (romm.connection.value != null) rommSuggester.onFirstInstall(portId)
            // A PC port: its page offers the game from Steam, GOG or Epic when the player has it there.
            storeOffers.offer(portId)
        }
        // The daily RomM sweep by hash runs only while connected.
        CoroutineScope(SupervisorJob() + Dispatchers.Main).launch {
            romm.connection.collect { c ->
                if (c != null) io.github.kalasyan.recompa.sources.RommSweepWorker.schedule(this@RecompaApplication)
                else io.github.kalasyan.recompa.sources.RommSweepWorker.cancel(this@RecompaApplication)
            }
        }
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
