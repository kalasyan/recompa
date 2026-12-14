package io.github.kalasyan.recompa.sources

import android.content.Context
import androidx.core.content.edit
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.kalasyan.recompa.RecompaApplication
import io.github.kalasyan.recompa.core.romm.RommSweep
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/**
 * Once a day, with a network and only while connected to RomM: the catalog's ports looked up on the
 * player's RomM by hash ([RommSweep]: 300 calls at most, a pause between them). What it finds
 * shows as "You have it on RomM" and as Bring from RomM on the file's card. Nothing is logged.
 */
class RommSweepWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val app = applicationContext as RecompaApplication
        if (app.romm.connection.value == null) return@withContext Result.success()
        val index = cachedCatalog(app) ?: return@withContext Result.success()
        val lookup = app.rommSource.lookup() ?: return@withContext Result.success()
        val prefs = app.getSharedPreferences("romm_sweep", Context.MODE_PRIVATE)
        val slugs = index.platforms.associate { it.id to it.romm }
        val result = RommSweep.run(index.ports, prefs.getString(CURSOR, null), lookup,
            pause = { Thread.sleep(RommSweep.PAUSE_MS) }, slugs = { slugs[it.originalPlatform].orEmpty() })
        prefs.edit { putString(CURSOR, result.cursor) }
        val choices = app.rommChoices
        for ((portId, found) in result.found) {
            app.sourceMatches.markRomm(portId, true)
            if (choices.isDismissed(portId)) continue
            for (f in found) {
                if (choices.get(portId, f.asset.id) != null) continue
                val pick = f.match.pick
                choices.set(portId, f.asset.id, RommChoices.Choice(pick.rom.id, pick.file?.id, pick.rom.title, pick.fileName, pick.sizeBytes,
                    sha1 = f.match.sha1, suggested = true, acceptedLabel = f.acceptedLabel))
            }
        }
        // No longer on RomM by hash: unless the player chose a game there by name.
        for (portId in result.missing) {
            val chosen = choices.choices.value.any { (k, c) -> k.startsWith("$portId/") && !c.suggested && c.sha1 == null }
            if (!chosen) app.sourceMatches.markRomm(portId, false)
        }
        Result.success()
    }

    companion object {
        private const val NAME = "romm-sweep"
        private const val CURSOR = "cursor"

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<RommSweepWorker>(1, TimeUnit.DAYS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        }

        fun cancel(context: Context) = WorkManager.getInstance(context).cancelUniqueWork(NAME)
    }
}
