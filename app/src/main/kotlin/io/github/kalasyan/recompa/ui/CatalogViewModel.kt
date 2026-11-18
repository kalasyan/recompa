package io.github.kalasyan.recompa.ui

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.kalasyan.recompa.RecompaApplication
import io.github.kalasyan.recompa.core.catalog.LiveReports
import io.github.kalasyan.recompa.core.catalog.Port
import io.github.kalasyan.recompa.core.catalog.UnsupportedCatalogException
import io.github.kalasyan.recompa.core.device.Compatibility
import io.github.kalasyan.recompa.core.device.CompatibilityIssue
import io.github.kalasyan.recompa.core.device.DeviceProfile
import io.github.kalasyan.recompa.core.net.CatalogRefresh
import io.github.kalasyan.recompa.core.net.Servers
import io.github.kalasyan.recompa.data.AndroidDevice
import io.github.kalasyan.recompa.data.AppLanguage
import io.github.kalasyan.recompa.data.CatalogRefreshResult
import io.github.kalasyan.recompa.data.CatalogRepository
import io.github.kalasyan.recompa.data.CatalogSource
import io.github.kalasyan.recompa.data.FeedbackClient
import io.github.kalasyan.recompa.data.LoadedCatalog
import io.github.kalasyan.recompa.install.InstallPhase
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import kotlin.coroutines.cancellation.CancellationException
import kotlin.random.Random

data class PortItem(val port: Port, val issues: List<CompatibilityIssue>) {
    val compatible: Boolean get() = issues.isEmpty()
}

sealed interface CatalogState {
    data object Loading : CatalogState
    data class Ready(
        val items: List<PortItem>,
        val fromCache: Boolean,
        val feedbackUrls: List<String> = emptyList(),
        /** Platform names from the catalog, by id. */
        val platformNames: Map<String, String> = emptyMap(),
    ) : CatalogState
    data class Failed(val reason: Reason) : CatalogState

    enum class Reason { NETWORK, NEWER_CATALOG }
}

class CatalogViewModel(application: Application) : AndroidViewModel(application) {
    private val prefs = (application as RecompaApplication).prefs
    private val repository = CatalogRepository(
        catalogUrls = prefs.servers(Servers.CATALOG),
        cacheFile = File(application.filesDir, "catalog/index.json"),
    )
    private val device: DeviceProfile = AndroidDevice.profile(application)

    private val _state = MutableStateFlow<CatalogState>(CatalogState.Loading)
    val state: StateFlow<CatalogState> = _state.asStateFlow()

    private var loaded: LoadedCatalog? = null
    private var loadJob: Job? = null
    private var language = AppLanguage.current(application)

    /** Reports from the feedback endpoint, newer than the catalog's; null until they arrive. */
    private var live: LiveReports? = null
    /** Whether [live] came from the endpoint (all ports) or only holds reports sent from here. */
    private var liveComplete = false
    private var liveAt = 0L

    init {
        refresh()
    }

    fun refresh() {
        if (loadJob?.isActive == true) return
        _state.value = CatalogState.Loading
        prefs.recordCatalogCheck()
        loadJob = viewModelScope.launch {
            _state.value = try {
                val catalog = repository.load().also { loaded = it }
                if (catalog.source == CatalogSource.NETWORK) {
                    prefs.catalogEtag = catalog.etag
                    prefs.saveServers(catalog.index.servers, catalog.index.feedbackUrl)
                }
                ready(catalog).also {
                    refreshReports(force = true)
                    followMerges()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: UnsupportedCatalogException) {
                CatalogState.Failed(CatalogState.Reason.NEWER_CATALOG)
            } catch (e: Exception) {
                CatalogState.Failed(CatalogState.Reason.NETWORK)
            }
        }
    }

    /**
     * When the app comes back to the foreground, checks for a newer catalog if enough time passed.
     * It asks with the last ETag, so an unchanged catalog is a 304 with no download or parse. The
     * state is only replaced when something new arrives: a failure leaves the current catalog alone.
     */
    fun refreshIfStale() {
        if (loadJob?.isActive == true) return
        val now = System.currentTimeMillis()
        if (!CatalogRefresh.isDue(prefs.lastCatalogCheck(), now, Random.nextDouble())) return
        // Applying a new catalog now could reorder the list under the user's finger.
        if (installing()) return
        prefs.recordCatalogCheck(now)
        loadJob = viewModelScope.launch {
            when (val result = repository.refresh(prefs.catalogEtag)) {
                CatalogRefreshResult.NotModified -> Log.i(TAG, "Catalog check: 304, unchanged")
                CatalogRefreshResult.Failed -> Log.w(TAG, "Catalog check failed")
                is CatalogRefreshResult.Updated -> {
                    val catalog = result.catalog
                    Log.i(TAG, "Catalog check: 200, ${catalog.index.ports.size} ports")
                    loaded = catalog
                    prefs.catalogEtag = catalog.etag
                    prefs.saveServers(catalog.index.servers, catalog.index.feedbackUrl)
                    _state.value = ready(catalog)
                    followMerges()
                }
            }
        }
    }

    private fun installing(): Boolean =
        getApplication<RecompaApplication>().installManager.phases.value.values.any {
            it is InstallPhase.Downloading || it is InstallPhase.Paused ||
                it is InstallPhase.Verifying || it is InstallPhase.Installing ||
                it is InstallPhase.AwaitingUser
        }

    /** Shows the catalog's texts in [language] (the activity's), without downloading it again. */
    fun setLanguage(language: String) {
        if (language == this.language) return
        this.language = language
        loaded?.let { _state.value = ready(it) }
    }

    /**
     * Fetches the reports as the feedback endpoint counts them now, so a report shows up in
     * minutes instead of at the next catalog build. Every request to the endpoint counts toward
     * its daily limit (shared by every player), so at most every [REPORTS_EVERY] ms when a port
     * opens, and every [REPORTS_FORCED_EVERY] ms when the catalog loads ([force]).
     */
    fun refreshReports(force: Boolean = false) {
        val urls = feedbackUrls()
        if (urls.isEmpty()) return
        val now = System.currentTimeMillis()
        val every = if (force) REPORTS_FORCED_EVERY else REPORTS_EVERY
        if (now - liveAt < every) return
        liveAt = now
        viewModelScope.launch {
            val fresh = FeedbackClient(urls).reports() ?: return@launch
            live = fresh
            liveComplete = true
            loaded?.let { _state.value = ready(it) }
        }
    }

    /** Counts a report the player just sent about [fork], before the endpoint's next answer includes it. */
    fun reportSent(portId: String, fork: String, device: String, result: String, tag: String?) {
        val port = loaded?.index?.ports?.firstOrNull { it.id == portId }
        live = (live ?: LiveReports()).withReport(
            portId, fork, device, result, tag,
            fallback = port?.reports.orEmpty(),
            forkFallback = port?.fork(fork)?.reports.orEmpty(),
        )
        // The endpoint caches its answer for a couple of minutes: don't overwrite this with it yet.
        liveAt = System.currentTimeMillis()
        loaded?.let { _state.value = ready(it) }
    }

    /** Favorites of ports merged into another one become favorites of that one. */
    private fun followMerges() {
        val aliases = loaded?.index?.ports.orEmpty().flatMap { port -> port.aliases.map { it to port.id } }.toMap()
        if (aliases.isNotEmpty()) getApplication<RecompaApplication>().prefs.followMerges(aliases)
    }

    /**
     * The feedback endpoints to try: the catalog's `feedback_url`, then the lists it publishes
     * and the ones kept from the last good catalog, then the factory ones.
     */
    private fun feedbackUrls(): List<String> {
        val index = loaded?.index
        val first = index?.feedbackUrl?.takeIf { it.startsWith("https://") }
        val published = index?.servers?.get(Servers.FEEDBACK).orEmpty()
        return Servers.merged(listOfNotNull(first) + published, prefs.servers(Servers.FEEDBACK))
    }

    private fun ready(loaded: LoadedCatalog): CatalogState.Ready {
        val reports = live?.reports
        val forkReports = live?.forks
        val items = loaded.index.ports
            .map { it.localized(language) }
            .map { port ->
                val rows = reports?.get(port.id) ?: if (liveComplete) emptyList() else port.reports
                // An endpoint from before versions had their own reports answers without them.
                val byFork = forkReports?.get(port.id)
                val forks = port.forks.map { fork ->
                    fork.copy(reports = byFork?.get(fork.repo) ?: if (liveComplete && forkReports != null) emptyList() else fork.reports)
                }
                port.copy(reports = rows, forks = forks)
            }
            .map { PortItem(it, Compatibility.check(it.requirements, device)) }
            .sortedWith(compareBy({ !it.compatible }, { it.port.name.lowercase() }))
        return CatalogState.Ready(
            items,
            fromCache = loaded.source == CatalogSource.CACHE,
            feedbackUrls = feedbackUrls(),
            platformNames = loaded.index.platforms.associate { it.id to it.name },
        )
    }

    private companion object {
        const val TAG = "RecompaCatalog"
        /** When a port opens: the endpoint's answer is only a few minutes newer than the catalog's. */
        const val REPORTS_EVERY = 15 * 60_000L
        /** When the catalog loads: the endpoint caches its answer for 2 minutes anyway. */
        const val REPORTS_FORCED_EVERY = 2 * 60_000L
    }
}
