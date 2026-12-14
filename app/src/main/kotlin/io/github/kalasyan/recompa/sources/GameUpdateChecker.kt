package io.github.kalasyan.recompa.sources

import io.github.kalasyan.recompa.RecompaApplication
import io.github.kalasyan.recompa.core.gog.GogContent
import io.github.kalasyan.recompa.core.sources.GameUpdates
import io.github.kalasyan.recompa.core.steam.SteamPlanner

/**
 * After the daily look at a Steam or GOG library: for each game downloaded from it, whether the
 * store has a newer build. It only marks the port's file ("There's a new version of the game"),
 * it never downloads anything by itself.
 */
class GameUpdateChecker(private val app: RecompaApplication) {
    private fun done(source: String) = app.gameDownloads.items.value.values
        .filter { it.plan.source == source && it.status == GameDownloads.Status.Done }

    suspend fun checkSteam() {
        val ports = cachedCatalog(app)?.ports.orEmpty().associateBy { it.id }
        for (item in done(SteamPlanner.SOURCE)) {
            val appId = item.plan.files.firstNotNullOfOrNull { SteamPlanner.parseRef(it.ref) }?.appId ?: continue
            val saved = app.steam.installRecord(appId) ?: continue
            val branch = ports[item.key.substringBefore('/')]?.steamFor(null)?.branch ?: "public"
            val current = runCatching { app.steamDownloads.currentRecord(appId, branch, saved.manifests.keys) }.getOrNull() ?: continue
            if (GameUpdates.steamChanged(saved, current)) app.updateFlags.mark(item.key, SteamPlanner.SOURCE, current.encode())
        }
    }

    suspend fun checkGog() {
        val ports = cachedCatalog(app)?.ports.orEmpty().associateBy { it.id }
        for (item in done(GogContent.SOURCE)) {
            val productId = item.plan.files.firstNotNullOfOrNull { GogContent.parseRef(it.ref) }?.productId ?: continue
            val port = ports[item.key.substringBefore('/')]
            val asset = port?.assets?.firstOrNull { it.id == item.key.substringAfter('/') }
            val os = if (asset?.pcFiles?.build == "linux") "linux" else "windows"
            val current = runCatching { app.gogDownloads.latestBuild(productId, os) }.getOrNull()
            if (GameUpdates.gogChanged(app.gog.installedBuild(productId), current, port?.gogBuildFor(null) != null)) {
                app.updateFlags.mark(item.key, GogContent.SOURCE, current!!)
            }
        }
    }
}
