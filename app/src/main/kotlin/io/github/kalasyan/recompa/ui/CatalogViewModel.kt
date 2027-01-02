package io.github.kalasyan.recompa.ui

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.kalasyan.recompa.RecompaApplication
import io.github.kalasyan.recompa.core.catalog.Driver
import io.github.kalasyan.recompa.core.catalog.Gpu
import io.github.kalasyan.recompa.core.catalog.Fork
import io.github.kalasyan.recompa.core.catalog.LiveReports
import io.github.kalasyan.recompa.core.catalog.Port
import io.github.kalasyan.recompa.core.catalog.UnsupportedCatalogException
import io.github.kalasyan.recompa.core.device.Compatibility
import io.github.kalasyan.recompa.core.device.CompatibilityIssue
import io.github.kalasyan.recompa.core.device.DeviceProfile
import io.github.kalasyan.recompa.core.net.CatalogRefresh
import io.github.kalasyan.recompa.core.net.Servers
import io.github.kalasyan.recompa.install.NewPortsNotifier
import io.github.kalasyan.recompa.data.Sections
import io.github.kalasyan.recompa.data.SectionsRepository
import io.github.kalasyan.recompa.data.AndroidDevice
import io.github.kalasyan.recompa.data.AppLanguage
import io.github.kalasyan.recompa.data.CatalogRefreshResult
import io.github.kalasyan.recompa.data.CatalogRepository
import io.github.kalasyan.recompa.data.CatalogSource
import io.github.kalasyan.recompa.data.FeedbackClient
import io.github.kalasyan.recompa.data.ReportsStore
import io.github.kalasyan.recompa.data.FeedbackResult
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

/** A bug report being written, kept in memory so closing the dialog (or rotating) doesn't lose it. */
data class BugDraft(
    val category: String? = null,
    val description: String = "",
    val version: String = "",
    val includeDevice: Boolean = true,
)

sealed interface CatalogState {
    data object Loading : CatalogState
    data class Ready(
        val items: List<PortItem>,
        val fromCache: Boolean,
        val feedbackUrls: List<String> = emptyList(),
        /** Platform names from the catalog, by id. */
        val platformNames: Map<String, String> = emptyMap(),
        /** Each platform's RomM slugs (where to look for a port's ROM on the player's RomM). */
        val platformRomm: Map<String, List<String>> = emptyMap(),
        /** The catalog's emulator apps, as ports, with whether they run here. */
        val emulators: List<PortItem> = emptyList(),
        val drivers: List<Driver> = emptyList(),
        val gpus: List<Gpu> = emptyList(),
    ) : CatalogState
    data class Failed(val reason: Reason) : CatalogState

    enum class Reason { NETWORK, NEWER_CATALOG }
}

class CatalogViewModel(application: Application) : AndroidViewModel(application) {
    private val prefs = (application as RecompaApplication).prefs
    private val voteStore = (application as RecompaApplication).votes
    private val repository = CatalogRepository(
        catalogUrls = prefs.servers(Servers.CATALOG),
        cacheFile = File(application.filesDir, "catalog/index.json"),
    )
    private val device: DeviceProfile = AndroidDevice.profile(application)
    private val sectionsRepository = SectionsRepository(
        catalogUrls = prefs.servers(Servers.CATALOG),
        cacheDir = File(application.filesDir, "catalog"),
    )
    /** Emulators and drivers: their own files, loaded beside the ports' catalog. */
    private var sections: Sections = Sections()
    private var sectionsJob: Job? = null

    private val _state = MutableStateFlow<CatalogState>(CatalogState.Loading)
    val state: StateFlow<CatalogState> = _state.asStateFlow()

    private var loaded: LoadedCatalog? = null
    private var loadJob: Job? = null
    private var language = AppLanguage.current(application)

    /** Reports from the feedback endpoint, newer than the catalog's; null until they arrive. */
    private var live: LiveReports? = null
    private val bugDrafts = MutableStateFlow<Map<String, BugDraft>>(emptyMap())
    /** Whether [live] came from the endpoint (all ports) or only holds reports sent from here. */
    private var liveComplete = false
    /** The reports kept on the phone, so they aren't downloaded again on every start. */
    private val reportsStore = ReportsStore(application)
    private var reportsJob: Job? = null

    init {
        refresh()
        refreshSections()
    }

    /** Fetches emulators.json and drivers.json; whatever arrives is shown with the catalog. */
    private fun refreshSections() {
        if (sectionsJob?.isActive == true) return
        sectionsJob = viewModelScope.launch {
            if (sections.emulators == null && sections.drivers == null) {
                sections = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { sectionsRepository.cached() }
                republish()
            }
            sections = sectionsRepository.load(sections)
            republish()
        }
    }

    private fun republish() {
        val current = loaded ?: return
        if (_state.value is CatalogState.Ready) _state.value = ready(current)
    }

    fun refresh() {
        refreshSections()
        if (loadJob?.isActive == true) return
        _state.value = CatalogState.Loading
        prefs.recordCatalogCheck()
        loadJob = viewModelScope.launch {
            _state.value = try {
                val catalog = repository.load().also { loaded = it }
                NewPortsNotifier.seen(getApplication(), catalog.index.ports)
                if (catalog.source == CatalogSource.NETWORK) {
                    prefs.saveServers(catalog.index.servers, catalog.index.feedbackUrl)
                }
                ready(catalog).also {
                    refreshReports(force = true)
                    retryPendingVotes()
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
        refreshSections()
        loadJob = viewModelScope.launch {
            when (val result = repository.refresh(loaded?.etag)) {
                CatalogRefreshResult.NotModified -> {
                    Log.i(TAG, "Catalog check: 304, unchanged")
                    // Opened without a connection: the copy shown is now known to be current.
                    loaded?.takeIf { it.source == CatalogSource.CACHE }?.let {
                        loaded = it.copy(source = CatalogSource.NETWORK)
                        republish()
                    }
                }
                CatalogRefreshResult.Failed -> Log.w(TAG, "Catalog check failed")
                is CatalogRefreshResult.Updated -> {
                    val catalog = result.catalog
                    Log.i(TAG, "Catalog check: 200, ${catalog.index.ports.size} ports")
                    loaded = catalog
                    NewPortsNotifier.seen(getApplication(), catalog.index.ports)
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
     * The reports newer than the catalog's: the copy kept on the phone at once, and a fresh one
     * at most every [REPORTS_EVERY] ms (from the file hosts, see [ReportsStore]). The answer
     * changed every few minutes but was downloaded on every start and port page, which made it
     * over half of the feedback Worker's daily requests. [force] is kept for the callers: the
     * interval applies either way.
     */
    @Suppress("UNUSED_PARAMETER")
    fun refreshReports(force: Boolean = false) {
        if (reportsJob?.isActive == true) return
        reportsJob = viewModelScope.launch {
            if (live == null) {
                val kept = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { reportsStore.cached() }
                if (kept != null && live == null) {
                    live = kept
                    liveComplete = true
                    loaded?.let { _state.value = ready(it) }
                }
            }
            if (System.currentTimeMillis() - reportsStore.fetchedAt() < REPORTS_EVERY) return@launch
            val fresh = reportsStore.fetch(filesUrls(), feedbackUrls()) ?: return@launch
            live = fresh
            liveComplete = true
            loaded?.let { _state.value = ready(it) }
        }
    }

    /** A report or vote just sent shows here at once; the static copy has it in a quarter of an hour. */
    private fun keepLocalForAWhile() {
        reportsStore.dueAt(System.currentTimeMillis() + REPORTS_AFTER_SEND, REPORTS_EVERY)
    }

    /** Counts a report the player just sent about [fork], before the endpoint's next answer includes it. */
    fun reportSent(portId: String, fork: String, device: String, result: String, tag: String?, game: String? = null) {
        val port = loaded?.index?.ports?.firstOrNull { it.id == portId }
        live = (live ?: LiveReports()).withReport(
            portId, fork, device, result, tag,
            fallback = port?.reports.orEmpty(),
            forkFallback = port?.fork(fork)?.reports.orEmpty(),
            game = game,
            gameFallback = port?.game(game)?.reports.orEmpty(),
        )
        keepLocalForAWhile()
        loaded?.let { _state.value = ready(it) }
    }

    /**
     * Votes [stars] (0 removes the vote) on [fork], showing it at once. Offline or the endpoint
     * down keeps it pending for the next catalog load; a 4xx (say the description was bad) puts
     * the previous vote back. Neither bothers the player: it fails in silence.
     */
    fun vote(port: Port, fork: Fork, stars: Int) {
        val repo = fork.repo
        val old = voteStore.votes.value[repo.lowercase()]?.stars ?: 0
        if (old == stars || (old == 0 && stars == 0)) return
        voteStore.vote(repo, stars)
        live = (live ?: LiveReports(ratings = emptyMap())).withVote(repo, old, stars)
        keepLocalForAWhile()
        loaded?.let { _state.value = ready(it) }
        val token = voteStore.tokenFor(repo)
        viewModelScope.launch {
            when (val result = FeedbackClient(feedbackUrls()).sendRating(port.id, repo, token, stars)) {
                FeedbackResult.Sent -> voteStore.markSent(repo)
                is FeedbackResult.Rejected -> {
                    Log.w(TAG, "Vote on $repo rejected: ${result.code}")
                    voteStore.markFailed(repo, old)
                    live = live?.withVote(repo, stars, old)
                }
                else -> return@launch // no answer or a rate limit: pending, retried later
            }
            loaded?.let { _state.value = ready(it) }
        }
    }

    /** The bug report being written for [portId], if any. */
    fun bugDraft(portId: String): BugDraft? = bugDrafts.value[portId]

    fun saveBugDraft(portId: String, draft: BugDraft) {
        bugDrafts.value = bugDrafts.value + (portId to draft)
    }

    fun clearBugDraft(portId: String) {
        bugDrafts.value = bugDrafts.value - portId
    }

    /** Sends up to [PENDING_PER_LOAD] votes left pending by an offline moment, one at a time. */
    private fun retryPendingVotes() {
        val pending = voteStore.pending().take(PENDING_PER_LOAD)
        val index = loaded?.index ?: return
        if (pending.isEmpty()) return
        viewModelScope.launch {
            for ((repo, vote) in pending) {
                val port = index.ports.firstOrNull { p -> p.forks.any { it.repo.equals(repo, ignoreCase = true) } }
                    ?: continue
                when (val result = FeedbackClient(feedbackUrls()).sendRating(port.id, repo, vote.token, vote.stars)) {
                    FeedbackResult.Sent -> voteStore.markSent(repo)
                    is FeedbackResult.Rejected -> {
                        Log.w(TAG, "Pending vote on $repo rejected: ${result.code}")
                        voteStore.markFailed(repo, null)
                    }
                    else -> break // still offline, or the endpoint is down: try again next load
                }
            }
            loaded?.let { _state.value = ready(it) }
        }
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
    private fun filesUrls(): List<String> {
        val published = loaded?.index?.servers?.get(Servers.FILES).orEmpty()
        return Servers.merged(published, prefs.servers(Servers.FILES))
    }

    private fun feedbackUrls(): List<String> {
        val index = loaded?.index
        val first = index?.feedbackUrl?.takeIf { it.startsWith("https://") }
        val published = index?.servers?.get(Servers.FEEDBACK).orEmpty()
        return Servers.merged(listOfNotNull(first) + published, prefs.servers(Servers.FEEDBACK))
    }

    private fun ready(loaded: LoadedCatalog): CatalogState.Ready {
        val reports = live?.reports
        val forkReports = live?.forks
        val liveRatings = live?.ratings
        val items = loaded.index.ports
            .map { it.localized(language) }
            .map { port ->
                val rows = reports?.get(port.id) ?: if (liveComplete) emptyList() else port.reports
                // An endpoint from before versions had their own reports answers without them.
                val byFork = forkReports?.get(port.id)
                val forks = port.forks.map { fork ->
                    val fromLive = live?.ratingOf(fork.repo)
                    // Old endpoints without `ratings` leave the catalog's stars in place.
                    val rating = when {
                        liveComplete && liveRatings != null -> fromLive
                        fromLive != null -> fromLive
                        else -> fork.rating
                    }
                    fork.copy(
                        reports = byFork?.get(fork.repo) ?: if (liveComplete && forkReports != null) emptyList() else fork.reports,
                        rating = rating,
                    )
                }
                // A collection's games: their live reports, and the first game's cover as the
                // fallback cover of the styles that show one image (PortCover makes a mosaic).
                val games = port.games.map { game ->
                    game.copy(reports = live?.gameReports(port.id, game.id, game.reports) ?: game.reports)
                }
                val art = if (port.isCollection && port.art?.cover == null) {
                    games.firstNotNullOfOrNull { it.cover }?.let { cover ->
                        (port.art ?: io.github.kalasyan.recompa.core.catalog.Art()).copy(igdbCover = cover)
                    } ?: port.art
                } else {
                    port.art
                }
                port.copy(reports = rows, forks = forks, rating = port.ratingFrom(forks) ?: port.rating, games = games, art = art)
            }
            .map { PortItem(it, Compatibility.check(it, device)) }
            .sortedWith(compareBy({ !it.compatible }, { it.port.name.lowercase() }))
        return CatalogState.Ready(
            items,
            fromCache = loaded.source == CatalogSource.CACHE,
            feedbackUrls = feedbackUrls(),
            platformNames = loaded.index.platforms.associate { it.id to it.name },
            platformRomm = loaded.index.platforms.filter { it.romm.isNotEmpty() }.associate { it.id to it.romm },
            emulators = (sections.emulators?.emulators ?: loaded.index.emulators).map { it.localized(language) }
                .map { PortItem(it, Compatibility.check(it, device)) }
                .sortedWith(compareBy({ !it.compatible }, { it.port.name.lowercase() })),
            drivers = (sections.drivers?.drivers ?: loaded.index.drivers).sortedBy { (it.sortName ?: it.name).lowercase() },
            gpus = sections.drivers?.gpus ?: loaded.index.gpus,
        )
    }

    private companion object {
        const val TAG = "RecompaCatalog"
        /** How often the reports are downloaded again: the catalog itself is rebuilt every 6 hours. */
        const val REPORTS_EVERY = 6 * 60 * 60_000L
        /** After sending a report or a vote: the static copy has it within a quarter of an hour. */
        const val REPORTS_AFTER_SEND = 20 * 60_000L

        /** Votes left pending by an offline moment that one catalog load retries. */
        const val PENDING_PER_LOAD = 5
    }
}
