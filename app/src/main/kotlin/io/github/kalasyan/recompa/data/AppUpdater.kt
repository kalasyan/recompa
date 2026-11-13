package io.github.kalasyan.recompa.data

import android.content.Context
import io.github.kalasyan.recompa.BuildConfig
import io.github.kalasyan.recompa.core.catalog.Fork
import io.github.kalasyan.recompa.core.catalog.Port
import io.github.kalasyan.recompa.core.catalog.Release
import io.github.kalasyan.recompa.core.catalog.ReleaseAsset
import io.github.kalasyan.recompa.core.catalog.Requirements
import io.github.kalasyan.recompa.core.update.AppRelease
import io.github.kalasyan.recompa.core.update.AppReleases
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * Looks for a newer version of Recompa. Stable builds read version.json on recompa.app's
 * servers first and GitHub's latest release in the public repo when none of those answer. Debug builds (the nightlies) are signed with another key and can only
 * update to a newer nightly, which lives in a private repo: they look there, and only when
 * the user saved a token for it (see [NightlyToken]).
 */
class AppUpdater(
    private val context: Context,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build(),
) {
    /** The newer release, or null when there is none or it cannot be checked. */
    suspend fun check(): AppRelease? = withContext(Dispatchers.IO) {
        runCatching {
            if (BuildConfig.DEBUG) {
                val token = NightlyToken.get(context) ?: return@runCatching null
                fetch(AppReleases.NIGHTLY_RELEASES_URL, token)?.let(AppReleases::parseNewestNightly)
                    ?.takeIf { (AppReleases.nightlyNumber(it.tag) ?: 0) > BuildConfig.VERSION_CODE }
            } else {
                latestStable()?.takeIf { AppReleases.isNewer(it.version, BuildConfig.VERSION_NAME) }
            }
        }.getOrNull()
    }

    /**
     * The newest stable version: the first of recompa.app's version files that answers, else
     * GitHub. Blocked (Spanish ISPs block Cloudflare during matches) or broken sources are skipped.
     */
    private fun latestStable(): AppRelease? {
        for (url in AppReleases.VERSION_URLS) {
            runCatching { fetch(url)?.let(AppReleases::parseVersionFile) }.getOrNull()?.let { return it }
        }
        return runCatching { fetch(AppReleases.LATEST_URL)?.let(AppReleases::parse) }.getOrNull()
    }

    private fun fetch(url: String, token: String? = null): String? {
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/vnd.github+json")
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
         * signature must match, which ApkCheck enforces.
         */
        fun asPort(release: AppRelease, packageName: String): Port {
            val fork = Fork(
                repo = "kalasyan/recompa",
                assetPattern = AppReleases.APK_NAME,
                packageName = packageName,
                release = Release(
                    tag = release.tag,
                    name = release.tag,
                    asset = ReleaseAsset(AppReleases.APK_NAME, release.apkUrl, release.size, release.sha256),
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
