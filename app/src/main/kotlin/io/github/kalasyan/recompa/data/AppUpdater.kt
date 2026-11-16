package io.github.kalasyan.recompa.data

import android.content.Context
import io.github.kalasyan.recompa.BuildConfig
import io.github.kalasyan.recompa.core.catalog.Fork
import io.github.kalasyan.recompa.core.catalog.Port
import io.github.kalasyan.recompa.core.catalog.Release
import io.github.kalasyan.recompa.core.catalog.ReleaseAsset
import io.github.kalasyan.recompa.core.catalog.Requirements
import io.github.kalasyan.recompa.core.net.Servers
import io.github.kalasyan.recompa.core.update.AppRelease
import io.github.kalasyan.recompa.core.update.AppReleases
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * Looks for a newer version of Recompa. Stable builds read version.json on Recompa's
 * servers, trying each one in turn; nothing comes from GitHub. Debug builds (the
 * nightlies) are signed with another key and can only update to a newer nightly, which
 * Recompa serves from its own server: they look there, and only when the user saved the
 * nightly token (see [NightlyToken]).
 */
class AppUpdater(
    private val context: Context,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build(),
) {
    private val prefs = UserPrefs(context)
    private val files = prefs.servers(Servers.FILES)
    private val feedback = prefs.servers(Servers.FEEDBACK)

    /** The newer release, or null when there is none or it cannot be checked. */
    suspend fun check(): AppRelease? = withContext(Dispatchers.IO) {
        runCatching {
            if (BuildConfig.DEBUG) {
                val token = NightlyToken.get(context) ?: return@runCatching null
                latestNightly(token)
            } else {
                latestStable()?.takeIf { AppReleases.isNewer(it.version, BuildConfig.VERSION_NAME) }
            }
        }.getOrNull()
    }

    /** The first version.json that answers; blocked or broken servers are skipped. */
    private fun latestStable(): AppRelease? {
        for (base in files) {
            runCatching { fetch(Servers.url(base, "version.json"))?.let(AppReleases::parseVersionFile) }
                .getOrNull()?.let { return it }
        }
        return null
    }

    private fun latestNightly(token: String): AppRelease? {
        for (base in feedback) {
            val body = fetch(Servers.url(base, "nightly/latest.json"), token) ?: continue
            runCatching { AppReleases.parseNightly(body, base) }.getOrNull()
                ?.takeIf { (AppReleases.nightlyNumber(it.tag) ?: 0) > BuildConfig.VERSION_CODE }
                ?.let { return it }
        }
        return null
    }

    private fun fetch(url: String, token: String? = null): String? {
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .apply { token?.let { header("Authorization", "Bearer $it") } }
            .build()
        return client.newCall(request).execute().use { response ->
            if (response.isSuccessful) response.body?.string() else null
        }
    }

    companion object {
        const val UPDATE_ID = "recompa"

        /**
         * Recompa described as a port, so the install manager can download, verify and
         * install the update with the same checks as any port. The installed app's
         * signature must match, which ApkCheck enforces. [files] are the fallback hosts
         * for the same APK file name, tried when [release]'s own URL fails.
         */
        fun asPort(release: AppRelease, packageName: String, files: List<String>): Port {
            val name = release.apkUrl.substringAfterLast('/').ifEmpty { AppReleases.APK_NAME }
            val mirrors = files.map { Servers.url(it, name) }
                .filter { it.trimEnd('/') != release.apkUrl.trimEnd('/') }
            val fork = Fork(
                repo = "kalasyan/recompa",
                assetPattern = AppReleases.APK_NAME,
                packageName = packageName,
                release = Release(
                    tag = release.tag,
                    name = release.tag,
                    asset = ReleaseAsset(name, release.apkUrl, release.size, release.sha256, mirrors = mirrors),
                ),
            )
            return Port(
                id = UPDATE_ID,
                name = "Recompa",
                game = "Recompa",
                originalPlatform = "other",
                type = "source-port",
                forks = listOf(fork),
                requirements = Requirements(abi = emptyList(), minSdk = 26),
            )
        }
    }
}
