package io.github.kalasyan.recompa.sources

import io.github.kalasyan.recompa.R
import io.github.kalasyan.recompa.RecompaApplication
import io.github.kalasyan.recompa.core.catalog.Asset
import io.github.kalasyan.recompa.core.catalog.DeliveryMode
import io.github.kalasyan.recompa.core.catalog.Port
import io.github.kalasyan.recompa.core.download.DownloadDiff
import io.github.kalasyan.recompa.core.download.DownloadPlan
import io.github.kalasyan.recompa.core.sources.FileSource
import io.github.kalasyan.recompa.core.sources.PortFolder
import android.provider.DocumentsContract
import androidx.core.net.toUri
import io.github.kalasyan.recompa.epic.EpicException
import io.github.kalasyan.recompa.gog.GogException
import io.github.kalasyan.recompa.steam.SteamException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

/**
 * Downloads from the player's Steam, GOG and Epic, the same way for all: the plan of a port's file
 * (made once, to tell its size), where it goes (the games folder under the store's own folder
 * name, the port's own folder for `shared_folder`, or a .zip for `pc_files.as: zip`), the
 * download itself, and a new build of it (only the changed files).
 */
class StorePlans(private val app: RecompaApplication) {
    data class Planned(val source: FileSource, val plan: DownloadPlan, val folderName: String, val record: () -> Unit)

    sealed interface State {
        data object Planning : State
        data class Ready(val planned: Planned) : State
        data class Error(val message: Int) : State
    }

    /** Where a download would go, or what is missing to start it. */
    sealed interface Where {
        data object NeedGamesFolder : Where
        data object NeedPortFolder : Where
        data class Ok(val target: GameDownloads.Target, val zip: File?, val spaceFactor: Int) : Where
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _states = MutableStateFlow<Map<String, State>>(emptyMap())
    val states: StateFlow<Map<String, State>> = _states.asStateFlow()
    /** The last plan asked for each key: an earlier one that ends later doesn't count. */
    private val asked = HashMap<String, Any>()

    fun key(source: FileSource, port: Port, asset: Asset) = "${source.id}:${port.id}/${asset.id}"

    /** Plans [asset] from [source] once ([again] to plan anew: a new build, or after an error). */
    fun request(source: FileSource, port: Port, asset: Asset, again: Boolean = false) {
        val k = key(source, port, asset)
        val mine = Any()
        synchronized(this) {
            val current = _states.value[k]
            if (!again && (current == State.Planning || current is State.Ready)) return
            asked[k] = mine
            _states.update { it + (k to State.Planning) }
        }
        scope.launch {
            val state = try {
                State.Ready(plan(source, port, asset))
            } catch (e: SteamException) {
                State.Error(steamMessage(e.reason))
            } catch (e: GogException) {
                State.Error(gogMessage(e.reason))
            } catch (e: EpicException) {
                State.Error(epicMessage(e.reason))
            } catch (e: Exception) {
                State.Error(when (source) {
                    FileSource.STEAM -> R.string.steam_err_failed
                    FileSource.EPIC -> R.string.epic_err_failed
                    else -> R.string.gog_err_failed
                })
            }
            synchronized(this@StorePlans) { if (asked[k] === mine) _states.update { it + (k to state) } }
        }
    }

    private suspend fun plan(source: FileSource, port: Port, asset: Asset): Planned {
        val language = Locale.getDefault().toLanguageTag()
        return when (source) {
            FileSource.STEAM -> app.steamDownloads.plan(port, null, asset, language).let { p ->
                Planned(source, p.plan, p.installdir) { port.steamFor(null)?.appid?.toInt()?.let { app.steam.recordInstall(it, p.buildId, p.manifests) } }
            }
            FileSource.GOG -> app.gogDownloads.plan(port, null, asset, language).let { p ->
                Planned(source, p.plan, p.installDirectory) { port.gogIdFor(null)?.let { app.gog.recordInstall(it, p.buildId) } }
            }
            FileSource.EPIC -> app.epicDownloads.plan(port, asset, language).let { p ->
                Planned(source, p.plan, p.folderName) {
                    app.epicDownloads.keep(p, app.gameDownloads.items.value.values.map { it.plan })
                    p.builds.forEach { app.epic.recordInstall(it.appName, it.version) }
                }
            }
            else -> error("not a store")
        }
    }

    /** Where [asset]'s files from a store go. */
    fun where(port: Port, asset: Asset, folderName: String): Where {
        if (asset.pcFiles?.delivery == "zip") {
            val dir = File(app.storage.baseDir(app.prefs.storageFor(port.id)), "assets/${port.id}")
            return Where.Ok(GameDownloads.Target.Dir(File(dir, "${asset.id}-files").path), File(dir, "${asset.id}.zip"), 2)
        }
        if (asset.delivery.mode == DeliveryMode.SHARED_FOLDER) {
            // Only the folder the catalog names (a wrong one granted earlier doesn't count).
            val folder = app.portFolders.folders.value[port.id]
                ?.takeIf { runCatching { PortFolder.matches(DocumentsContract.getTreeDocumentId(it.toUri()), asset.delivery.path) }.getOrDefault(false) }
                ?: return Where.NeedPortFolder
            return Where.Ok(GameDownloads.Target.Tree(folder, ""), null, 1)
        }
        val games = app.prefs.gamesFolder.value ?: return Where.NeedGamesFolder
        return Where.Ok(GameDownloads.Target.Tree(games, folderName), null, 1)
    }

    /** Starts the download of [planned]; what is missing first when it can't. */
    fun download(port: Port, asset: Asset, planned: Planned): Where {
        val where = where(port, asset, planned.folderName)
        if (where is Where.Ok) {
            planned.record()
            app.updateFlags.clear("${port.id}/${asset.id}")
            app.gameDownloads.start(planned.plan, where.target, where.spaceFactor, where.zip)
        }
        return where
    }

    /**
     * "Update": the new build is planned, and only its files that changed are fetched into the same
     * place (a .zip is made again whole). Returns false when the plan couldn't be made.
     */
    suspend fun update(source: FileSource, port: Port, asset: Asset): Boolean {
        val key = "${port.id}/${asset.id}"
        val old = app.gameDownloads.items.value[key] ?: return false
        val planned = runCatching { plan(source, port, asset) }.getOrNull() ?: return false
        _states.update { it + (key(source, port, asset) to State.Ready(planned)) }
        val changed = if (old.zip != null) planned.plan else DownloadDiff.changed(old.plan, planned.plan)
        val unchanged = planned.plan.files.map { it.path }.toSet() - changed.files.map { it.path }.toSet()
        planned.record()
        app.updateFlags.clear(key)
        app.gameDownloads.startUpdate(planned.plan, old.target, unchanged, old.zipFile, old.spaceFactor)
        return true
    }

    private fun steamMessage(r: SteamException.Reason): Int = when (r) {
        SteamException.Reason.UNREACHABLE -> R.string.steam_err_unreachable
        SteamException.Reason.SIGNED_OUT -> R.string.steam_expired
        SteamException.Reason.NOT_OWNED -> R.string.steam_err_not_owned
        SteamException.Reason.PASSWORD_BRANCH -> R.string.steam_err_branch
        SteamException.Reason.NO_DEPOTS -> R.string.steam_err_depots
        SteamException.Reason.MISSING_DLC -> R.string.steam_err_dlc
        SteamException.Reason.RATE_LIMITED -> R.string.steam_err_limit
        SteamException.Reason.FAILED -> R.string.steam_err_failed
    }

    private fun epicMessage(r: EpicException.Reason): Int = when (r) {
        EpicException.Reason.UNREACHABLE -> R.string.epic_err_unreachable
        EpicException.Reason.SIGNED_OUT -> R.string.epic_expired
        EpicException.Reason.NOT_OWNED -> R.string.epic_err_not_owned
        EpicException.Reason.NO_BUILD -> R.string.epic_err_no_build
        EpicException.Reason.WRONG_GAME -> R.string.epic_err_wrong_game
        EpicException.Reason.FAILED -> R.string.epic_err_failed
    }

    private fun gogMessage(r: GogException.Reason): Int = when (r) {
        GogException.Reason.UNREACHABLE -> R.string.gog_err_unreachable
        GogException.Reason.SIGNED_OUT -> R.string.gog_expired
        GogException.Reason.NOT_OWNED -> R.string.gog_err_not_owned
        GogException.Reason.OLD_BUILD -> R.string.gog_err_old_build
        GogException.Reason.NO_BUILD -> R.string.gog_err_no_build
        GogException.Reason.FAILED -> R.string.gog_err_failed
    }
}
