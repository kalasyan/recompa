package io.github.kalasyan.recompa.sources

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.core.net.toUri
import io.github.kalasyan.recompa.core.catalog.Asset
import io.github.kalasyan.recompa.core.catalog.Port
import io.github.kalasyan.recompa.core.sources.AssetSource
import io.github.kalasyan.recompa.core.sources.GameNativeLayout
import io.github.kalasyan.recompa.core.sources.InstalledPcGame
import io.github.kalasyan.recompa.core.sources.PcEntry
import io.github.kalasyan.recompa.core.sources.PcStore
import io.github.kalasyan.recompa.core.sources.SourceMatch
import io.github.kalasyan.recompa.data.UserPrefs
import io.github.kalasyan.recompa.install.packageInfoOrNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The PC games GameNative downloaded with the player's own store accounts, as a source of files for
 * PC ports.
 *
 * GameNative keeps them in its private storage unless its "use external storage" setting is on;
 * then they are in `<volume>/GameNative` (see [GameNativeLayout]), and the player gives Recompa that
 * folder once with the system's folder picker. Recompa only reads it, and only the first levels:
 * the games' own folders are opened when a port needs their files.
 *
 * Nothing found here (folder names, the player's games) is logged or sent anywhere.
 */
class GameNativeSource(
    private val context: Context,
    private val prefs: UserPrefs,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) : AssetSource {
    override val id: String = ID

    sealed interface State {
        /** GameNative is not installed (and no folder was picked). */
        data object NotInstalled : State

        /** Installed, but Recompa has no folder of its yet. */
        data object NoFolder : State

        /** The folder Recompa had can't be read any more (moved, removed, permission gone). */
        data object FolderLost : State

        data object Scanning : State

        data class Connected(val games: List<InstalledPcGame>) : State
    }

    private val _state = MutableStateFlow<State>(State.NoFolder)
    val state: StateFlow<State> = _state.asStateFlow()

    private val mutex = Mutex()
    private var lastScan = 0L

    /** Whether GameNative (or its Gold build) is installed. */
    fun isInstalled(): Boolean = PACKAGES.any { context.packageManager.packageInfoOrNull(it) != null }

    /** GameNative's launch intent, to open it from Recompa; null when it is not installed. */
    fun launchIntent(): Intent? = PACKAGES.firstNotNullOfOrNull { context.packageManager.getLaunchIntentForPackage(it) }

    /** The system folder picker, opened at `Internal storage/GameNative`. */
    fun pickFolderIntent(): Intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
        putExtra(
            DocumentsContract.EXTRA_INITIAL_URI,
            DocumentsContract.buildDocumentUri(EXTERNAL_STORAGE, "primary:${GameNativeLayout.ROOT_NAME}"),
        )
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
    }

    /**
     * Keeps the folder the player picked when it is GameNative's (or a store folder inside it) and
     * scans it. False when it is not: then Recompa lets go of it.
     */
    suspend fun usePickedFolder(tree: Uri): Boolean = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
        runCatching { resolver.takePersistableUriPermission(tree, flags) }
        val stores = runCatching { storesOf(tree) }.getOrDefault(emptyMap())
        if (stores.isEmpty()) {
            if (tree.toString() != prefs.gameNativeTree.value) {
                runCatching { resolver.releasePersistableUriPermission(tree, flags) }
            }
            return@withContext false
        }
        prefs.gameNativeTree.value?.takeIf { it != tree.toString() }?.let { old ->
            runCatching { resolver.releasePersistableUriPermission(old.toUri(), flags) }
        }
        prefs.setGameNativeTree(tree.toString())
        rescan(force = true)
        true
    }

    /** Keeps GameNative's frontend sync folder (optional): its files say each game's store id. */
    suspend fun useSyncFolder(tree: Uri) = withContext(Dispatchers.IO) {
        runCatching { context.contentResolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        prefs.setGameNativeSync(tree.toString())
        rescan(force = true)
    }

    /** Forgets GameNative's folders and lets go of their permissions. */
    fun forget() {
        listOfNotNull(prefs.gameNativeTree.value, prefs.gameNativeSync.value).forEach {
            runCatching {
                context.contentResolver.releasePersistableUriPermission(it.toUri(), Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        prefs.setGameNativeTree(null)
        prefs.setGameNativeSync(null)
        lastScan = 0
        _state.value = if (isInstalled()) State.NoFolder else State.NotInstalled
    }

    /** Looks at the folders again; at most every [MIN_RESCAN_MS] unless [force]. */
    fun rescan(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastScan < MIN_RESCAN_MS) return
        lastScan = now
        scope.launch { mutex.withLock { _state.value = scan() } }
    }

    override suspend fun find(port: Port, asset: Asset): List<SourceMatch> {
        val games = (state.value as? State.Connected)?.games ?: return emptyList()
        return GameNativeLayout.match(port, games).map { (game, kind) ->
            SourceMatch(
                title = game.name,
                detail = game.store.label,
                sizeBytes = null,
                exact = kind.exact,
                ref = game.ref.orEmpty(),
            )
        }
    }

    private fun scan(): State {
        val tree = prefs.gameNativeTree.value?.toUri()
            ?: return if (isInstalled()) State.NoFolder else State.NotInstalled
        if (_state.value !is State.Connected) _state.value = State.Scanning
        val games = runCatching { scanTree(tree) }.getOrNull() ?: return State.FolderLost
        val synced = prefs.gameNativeSync.value?.let { sync -> runCatching { scanSync(sync.toUri()) }.getOrNull() }.orEmpty()
        return State.Connected(games + synced)
    }

    /** The store folders under the picked folder, as GameNativeLayout sees them. */
    private fun storesOf(tree: Uri): Map<PcStore, List<String>> {
        val docId = DocumentsContract.getTreeDocumentId(tree)
        val path = docId.substringAfter(':', "").split('/').filter { it.isNotEmpty() }
        val children = list(tree, docId).filter { it.isDir }.map { it.name }
        return GameNativeLayout.storePaths(path, children)
    }

    private fun scanTree(tree: Uri): List<InstalledPcGame> {
        val rootId = DocumentsContract.getTreeDocumentId(tree)
        val games = mutableListOf<InstalledPcGame>()
        for ((store, path) in storesOf(tree)) {
            // Down the store's path, one level at a time (names ignore case, like Windows paths).
            var docId: String? = rootId
            for (segment in path) {
                docId = docId?.let { id -> list(tree, id).firstOrNull { it.isDir && it.name.equals(segment, ignoreCase = true) }?.id }
            }
            val gamesDir = docId ?: continue
            val folders = list(tree, gamesDir).filter { it.isDir }.map { it.name to it.id }
            games += GameNativeLayout.installed(store, folders)
        }
        return games
    }

    private fun scanSync(tree: Uri): List<InstalledPcGame> {
        val rootId = DocumentsContract.getTreeDocumentId(tree)
        return list(tree, rootId).filter { !it.isDir && it.size in 1..MAX_SYNC_FILE }.mapNotNull { entry ->
            val text = context.contentResolver.openInputStream(DocumentsContract.buildDocumentUriUsingTree(tree, entry.id))
                ?.use { it.readBytes().decodeToString() } ?: return@mapNotNull null
            GameNativeLayout.parseSyncFile(entry.name, text)
        }
    }

    /** The folder Recompa has of GameNative's, or null. */
    fun treeUri(): Uri? = prefs.gameNativeTree.value?.toUri()

    /**
     * The folder picker for choosing a game's folder by hand, opened inside GameNative's folder when
     * Recompa has it.
     */
    fun pickGameFolderIntent(): Intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
        val start = treeUri()?.let { DocumentsContract.buildDocumentUriUsingTree(it, DocumentsContract.getTreeDocumentId(it)) }
            ?: DocumentsContract.buildDocumentUri(EXTERNAL_STORAGE, "primary:${GameNativeLayout.ROOT_NAME}")
        putExtra(DocumentsContract.EXTRA_INITIAL_URI, start)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
    }

    /** Keeps the read permission of a game folder the player chose by hand. */
    fun keepGameFolder(tree: Uri) {
        runCatching { context.contentResolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    }

    /**
     * Every file under a game's folder ([docId] in [tree]), with its path from that folder and its
     * document id. Only the game's own folder is walked, when a port needs its files.
     */
    suspend fun gameFiles(tree: Uri, docId: String): List<Pair<PcEntry, String>> = withContext(Dispatchers.IO) {
        val out = mutableListOf<Pair<PcEntry, String>>()
        val pending = ArrayDeque(listOf("" to docId))
        while (pending.isNotEmpty()) {
            val (prefix, id) = pending.removeFirst()
            for (entry in list(tree, id)) {
                val path = if (prefix.isEmpty()) entry.name else "$prefix/${entry.name}"
                if (entry.isDir) pending.add(path to entry.id) else out += PcEntry(path, entry.size) to entry.id
            }
        }
        out
    }

    private data class Entry(val id: String, val name: String, val isDir: Boolean, val size: Long)

    /** One folder's entries, with a single query (no recursive DocumentFile walk). */
    private fun list(tree: Uri, parentId: String): List<Entry> {
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
        val columns = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
        )
        val out = mutableListOf<Entry>()
        context.contentResolver.query(uri, columns, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val name = c.getString(1) ?: continue
                out += Entry(
                    id = c.getString(0),
                    name = name,
                    isDir = c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR,
                    size = if (c.isNull(3)) 0 else c.getLong(3),
                )
            }
        } ?: throw IllegalStateException("folder not readable")
        return out
    }

    companion object {
        const val ID = "gamenative"

        /** GameNative and its Gold build. */
        val PACKAGES = listOf("app.gamenative", "app.gamenative.gold")

        /** GameNative's own website. */
        const val WEBSITE = "https://gamenative.app"

        const val MIN_RESCAN_MS = 30_000L
        private const val MAX_SYNC_FILE = 1024L
        private const val EXTERNAL_STORAGE = "com.android.externalstorage.documents"
    }
}
