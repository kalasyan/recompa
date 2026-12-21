package io.github.kalasyan.recompa.data

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.edit
import io.github.kalasyan.recompa.core.catalog.PortSort
import io.github.kalasyan.recompa.core.net.Servers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.LocalDate

/**
 * The user's choices: favourite ports, the library's order, the app's style, frontend mode, the
 * second screen, update notifications and where downloads go.
 */
class UserPrefs(private val context: Context) {
    private val prefs = context.getSharedPreferences("user_prefs", Context.MODE_PRIVATE)

    private val _favorites = MutableStateFlow(prefs.getStringSet(FAVORITES, emptySet()).orEmpty().toSet())
    val favorites: StateFlow<Set<String>> = _favorites.asStateFlow()

    private val _frontendMode = MutableStateFlow(prefs.getBoolean(FRONTEND, false))
    val frontendMode: StateFlow<Boolean> = _frontendMode.asStateFlow()

    private val _secondScreen = MutableStateFlow(prefs.getBoolean(SECOND_SCREEN, true))
    val secondScreen: StateFlow<Boolean> = _secondScreen.asStateFlow()

    private val _style = MutableStateFlow(AppStyle.fromId(prefs.getString(STYLE, null)))
    val style: StateFlow<AppStyle> = _style.asStateFlow()

    private val _startScreen = MutableStateFlow(prefs.getString(START_SCREEN, null) ?: "ports")
    /** Where the app opens: "ports" (the library, the default) or "hub" (the main menu). */
    val startScreen: StateFlow<String> = _startScreen.asStateFlow()

    fun setStartScreen(value: String) {
        prefs.edit().putString(START_SCREEN, value).apply()
        _startScreen.value = value
    }

    private val _sort = MutableStateFlow(PortSort.fromId(prefs.getString(SORT, null)))
    val sort: StateFlow<PortSort> = _sort.asStateFlow()

    private val _updateNotifications = MutableStateFlow(prefs.getBoolean(NOTIFY, true))
    val updateNotifications: StateFlow<Boolean> = _updateNotifications.asStateFlow()

    private val _newPortsNotifications = MutableStateFlow(prefs.getBoolean(NOTIFY_NEW, true))
    /** Whether the background check tells, at most once a day, that the catalog gained ports. */
    val newPortsNotifications: StateFlow<Boolean> = _newPortsNotifications.asStateFlow()

    private val _versionStats = MutableStateFlow(prefs.getBoolean(VERSION_STATS, true))
    /** Whether the anonymous version ping (and the version on update downloads) is sent. */
    val versionStats: StateFlow<Boolean> = _versionStats.asStateFlow()

    private val _downloadStorage = MutableStateFlow(StorageChoice.fromId(prefs.getString(STORAGE, null)) ?: StorageChoice.INTERNAL)

    /** Where downloads go unless a port has its own choice. */
    val downloadStorage: StateFlow<StorageChoice> = _downloadStorage.asStateFlow()

    private val _portStorage = MutableStateFlow(readPortStorage())

    /** Ports the user set to download somewhere else than [downloadStorage], from their page. */
    val portStorage: StateFlow<Map<String, StorageChoice>> = _portStorage.asStateFlow()

    fun toggleFavorite(portId: String) {
        val updated = _favorites.value.let { if (portId in it) it - portId else it + portId }
        prefs.edit().putStringSet(FAVORITES, updated).apply()
        _favorites.value = updated
    }

    /** Keeps the favorites of ports merged into another one ([aliases] -> id) as favorites of that one. */
    fun followMerges(aliases: Map<String, String>) {
        val current = _favorites.value
        val updated = current.map { aliases[it] ?: it }.toSet()
        if (updated == current) return
        prefs.edit().putStringSet(FAVORITES, updated).apply()
        _favorites.value = updated
    }

    /**
     * Frontend mode runs Recompa full screen and lets Android offer it as the home app,
     * through an activity alias that stays disabled otherwise.
     */
    fun setFrontendMode(enabled: Boolean) {
        prefs.edit().putBoolean(FRONTEND, enabled).apply()
        _frontendMode.value = enabled
        context.packageManager.setComponentEnabledSetting(
            ComponentName(context, "${context.packageName}.HomeActivity"),
            if (enabled) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            PackageManager.DONT_KILL_APP,
        )
    }

    fun setSecondScreen(enabled: Boolean) {
        prefs.edit().putBoolean(SECOND_SCREEN, enabled).apply()
        _secondScreen.value = enabled
    }

    fun setStyle(style: AppStyle) {
        prefs.edit().putString(STYLE, style.id).apply()
        _style.value = style
    }

    fun setSort(sort: PortSort) {
        prefs.edit().putString(SORT, sort.id).apply()
        _sort.value = sort
    }

    fun setUpdateNotifications(enabled: Boolean) {
        prefs.edit().putBoolean(NOTIFY, enabled).apply()
        _updateNotifications.value = enabled
    }

    fun setNewPortsNotifications(enabled: Boolean) {
        // Turning it back on starts from now: the next check sets the mark and tells nothing old.
        prefs.edit().putBoolean(NOTIFY_NEW, enabled).remove(NEW_PORTS_MARK).apply()
        _newPortsNotifications.value = enabled
    }

    /** The newest `added_at` already told about or seen in the app; null before the first check. */
    var newPortsMark: String?
        get() = prefs.getString(NEW_PORTS_MARK, null)
        set(value) = prefs.edit().putString(NEW_PORTS_MARK, value).apply()

    /** When the last new-ports notification was shown, in ms; 0 if never. */
    var newPortsNotifiedAt: Long
        get() = prefs.getLong(NEW_PORTS_NOTIFIED_AT, 0)
        set(value) = prefs.edit().putLong(NEW_PORTS_NOTIFIED_AT, value).apply()

    fun setVersionStats(enabled: Boolean) {
        prefs.edit().putBoolean(VERSION_STATS, enabled).apply()
        _versionStats.value = enabled
    }

    /** When the catalog was last checked (successful or not), in epoch milliseconds. */
    fun lastCatalogCheck(): Long = prefs.getLong(LAST_CATALOG_CHECK, 0)

    fun recordCatalogCheck(now: Long = System.currentTimeMillis()) {
        prefs.edit().putLong(LAST_CATALOG_CHECK, now).apply()
    }

    /** The ETag of the last catalog downloaded, to ask for it conditionally. */
    var catalogEtag: String?
        get() = prefs.getString(CATALOG_ETAG, null)
        set(value) = prefs.edit().putString(CATALOG_ETAG, value).apply()

    /** When the version ping last succeeded, and when it was last attempted, in UTC. */
    fun lastVersionPingSuccess(): LocalDate? = prefs.getString(VERSION_PING_SUCCESS, null)?.let(LocalDate::parse)

    fun lastVersionPingAttempt(): LocalDate? = prefs.getString(VERSION_PING_ATTEMPT, null)?.let(LocalDate::parse)

    fun recordVersionPing(today: LocalDate, sent: Boolean) {
        prefs.edit().putString(VERSION_PING_ATTEMPT, today.toString()).apply {
            if (sent) putString(VERSION_PING_SUCCESS, today.toString())
        }.apply()
    }

    fun setDownloadStorage(choice: StorageChoice) {
        prefs.edit().putString(STORAGE, choice.id).apply()
        _downloadStorage.value = choice
    }

    /** Sets where [portId] downloads; the same as the general choice clears the port's own one. */
    fun setPortStorage(portId: String, choice: StorageChoice) {
        val updated = if (choice == _downloadStorage.value) _portStorage.value - portId else _portStorage.value + (portId to choice)
        prefs.edit().putStringSet(PORT_STORAGE, updated.map { (id, c) -> "$id=${c.id}" }.toSet()).apply()
        _portStorage.value = updated
    }

    /** Where [portId] downloads: its own choice, else the general one. */
    fun storageFor(portId: String): StorageChoice = _portStorage.value[portId] ?: _downloadStorage.value

    private fun readPortStorage(): Map<String, StorageChoice> =
        prefs.getStringSet(PORT_STORAGE, emptySet()).orEmpty().mapNotNull { entry ->
            val id = entry.substringBeforeLast('=', "")
            StorageChoice.fromId(entry.substringAfterLast('=')).takeIf { id.isNotEmpty() }?.let { id to it }
        }.toMap()

    /** The servers of [kind] to ask, from the last good catalog and then the factory ones. */
    fun servers(kind: String): List<String> =
        Servers.merged(
            prefs.getString("servers_$kind", null)?.lines()?.filter { it.isNotBlank() },
            Servers.factory(kind),
        )

    /** Keeps the server lists a catalog published (its feedback_url first), for when its host is down. */
    fun saveServers(servers: Map<String, List<String>>, feedbackUrl: String? = null) {
        val lists = servers.toMutableMap()
        if (!feedbackUrl.isNullOrBlank()) {
            lists[Servers.FEEDBACK] = listOf(feedbackUrl) + lists[Servers.FEEDBACK].orEmpty()
        }
        val edit = prefs.edit()
        for (kind in Servers.KINDS) {
            val urls = lists[kind].orEmpty()
            if (urls.isNotEmpty()) edit.putString("servers_$kind", urls.joinToString("\n"))
        }
        edit.apply()
    }

    /** Signature changes already notified, as `port@repo@tag`, so each is told once. */
    fun signatureNotificationKeys(): Set<String> = prefs.getStringSet(SIG_NOTIFIED, emptySet()).orEmpty()

    fun setSignatureNotificationKeys(keys: Set<String>) {
        prefs.edit().putStringSet(SIG_NOTIFIED, keys).apply()
    }

    private val _gameNativeTree = MutableStateFlow(prefs.getString(GAMENATIVE_TREE, null))

    /** The GameNative folder the player picked (a SAF tree URI), or null. Never sent anywhere. */
    val gameNativeTree: StateFlow<String?> = _gameNativeTree.asStateFlow()

    fun setGameNativeTree(uri: String?) {
        prefs.edit().apply { if (uri == null) remove(GAMENATIVE_TREE) else putString(GAMENATIVE_TREE, uri) }.apply()
        _gameNativeTree.value = uri
    }

    private val _gameNativeSync = MutableStateFlow(prefs.getString(GAMENATIVE_SYNC, null))

    /** GameNative's optional "frontend sync" folder (a SAF tree URI), or null. Never sent anywhere. */
    val gameNativeSync: StateFlow<String?> = _gameNativeSync.asStateFlow()

    fun setGameNativeSync(uri: String?) {
        prefs.edit().apply { if (uri == null) remove(GAMENATIVE_SYNC) else putString(GAMENATIVE_SYNC, uri) }.apply()
        _gameNativeSync.value = uri
    }

    private val _gamesFolder = MutableStateFlow(prefs.getString(GAMES_FOLDER, null))

    /** Where game files from Steam, GOG or RomM go (a SAF tree URI), one subfolder per game; null until chosen. */
    val gamesFolder: StateFlow<String?> = _gamesFolder.asStateFlow()

    fun setGamesFolder(uri: String?) {
        prefs.edit { if (uri == null) remove(GAMES_FOLDER) else putString(GAMES_FOLDER, uri) }
        _gamesFolder.value = uri
    }

    /** Whether Recompa already asked for the notification permission, so it asks only once. */
    var askedNotificationPermission: Boolean
        get() = prefs.getBoolean(ASKED_NOTIFY, false)
        set(value) = prefs.edit().putBoolean(ASKED_NOTIFY, value).apply()

    private companion object {
        const val FAVORITES = "favorites"
        const val FRONTEND = "frontend_mode"
        const val NOTIFY = "update_notifications"
        const val NOTIFY_NEW = "new_ports_notifications"
        const val NEW_PORTS_MARK = "new_ports_mark"
        const val NEW_PORTS_NOTIFIED_AT = "new_ports_notified_at"
        const val SECOND_SCREEN = "second_screen"
        const val STYLE = "style"
        const val START_SCREEN = "start_screen"
        const val SORT = "library_sort"
        const val STORAGE = "download_storage"
        const val PORT_STORAGE = "port_download_storage"
        const val ASKED_NOTIFY = "asked_notification_permission"
        const val VERSION_STATS = "version_stats"
        const val SIG_NOTIFIED = "signature_notified"
        const val LAST_CATALOG_CHECK = "last_catalog_check"
        const val CATALOG_ETAG = "catalog_etag"
        const val VERSION_PING_SUCCESS = "version_ping_success"
        const val VERSION_PING_ATTEMPT = "version_ping_attempt"
        const val GAMENATIVE_TREE = "source_gamenative_tree"
        const val GAMENATIVE_SYNC = "source_gamenative_sync"
        const val GAMES_FOLDER = "games_folder_tree"
    }
}
