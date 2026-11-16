package io.github.kalasyan.recompa.data

import android.content.Context
import io.github.kalasyan.recompa.BuildConfig
import io.github.kalasyan.recompa.core.net.Servers
import io.github.kalasyan.recompa.core.notice.Notice
import io.github.kalasyan.recompa.core.notice.Notices
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.time.Instant
import java.util.concurrent.TimeUnit

/**
 * Recompa's notice.json: read from Recompa's servers when the app opens, at most every
 * [RECHECK_HOURS]. It shows once per id; a critical one also leaves a banner until its
 * link is opened. Network failures are ignored, and nothing about the user is sent.
 */
class NoticeCenter(
    private val context: Context,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build(),
) {
    private val prefs = context.getSharedPreferences("notices", Context.MODE_PRIVATE)
    private val servers = UserPrefs(context).servers(Servers.FILES)

    private val _notice = MutableStateFlow<Notice?>(null)

    /** The notice to show as a dialog, or null. */
    val notice: StateFlow<Notice?> = _notice.asStateFlow()

    private val _critical = MutableStateFlow(loadCritical())

    /** A critical notice whose link hasn't been opened yet. */
    val critical: StateFlow<Notice?> = _critical.asStateFlow()

    /** Reads notice.json unless it was read in the last [RECHECK_HOURS]. */
    suspend fun check(now: Instant = Instant.now()) = withContext(Dispatchers.IO) {
        val last = prefs.getLong(LAST_CHECK, 0)
        if (now.toEpochMilli() - last < TimeUnit.HOURS.toMillis(RECHECK_HOURS)) return@withContext
        prefs.edit().putLong(LAST_CHECK, now.toEpochMilli()).apply()

        val body = fetch() ?: return@withContext
        val found = Notices.parse(body) ?: return@withContext
        val seen = prefs.getStringSet(SEEN, emptySet()).orEmpty()
        if (!Notices.shouldShow(found, BuildConfig.VERSION_NAME, now, seen)) return@withContext

        if (found.isCritical && found.url != null && prefs.getString(OPENED, null) != found.id) {
            prefs.edit().putString(CRITICAL, Notices.encode(found)).apply()
            _critical.value = found
        }
        _notice.value = found
    }

    /** Marks [notice] as seen (its dialog won't come back). A critical banner still waits for its link. */
    fun seen(notice: Notice) {
        prefs.edit().putStringSet(SEEN, prefs.getStringSet(SEEN, emptySet()).orEmpty() + notice.id).apply()
        if (_notice.value?.id == notice.id) _notice.value = null
        // Without a link there is nothing to wait for, so the banner goes too.
        if (!notice.isCritical || notice.url == null) clearCritical(notice.id)
    }

    /** The link of [notice] was opened: it is seen and a critical banner goes away. */
    fun linkOpened(notice: Notice) {
        prefs.edit()
            .putStringSet(SEEN, prefs.getStringSet(SEEN, emptySet()).orEmpty() + notice.id)
            .putString(OPENED, notice.id)
            .apply()
        if (_notice.value?.id == notice.id) _notice.value = null
        clearCritical(notice.id)
    }

    private fun clearCritical(id: String) {
        if (_critical.value?.id != id) return
        _critical.value = null
        prefs.edit().remove(CRITICAL).apply()
    }

    private fun loadCritical(): Notice? {
        val saved = prefs.getString(CRITICAL, null) ?: return null
        val notice = Notices.parse(saved)
        if (notice == null) prefs.edit().remove(CRITICAL).apply()
        return notice
    }

    private fun fetch(): String? {
        for (url in servers.map { Servers.url(it, "notice.json") }) {
            val body = runCatching {
                client.newCall(Request.Builder().url(url).header("Accept", "application/json").build())
                    .execute().use { if (it.isSuccessful) it.body?.string() else null }
            }.getOrNull()
            if (body != null) return body
        }
        return null
    }

    private companion object {
        const val RECHECK_HOURS = 6L
        const val LAST_CHECK = "last_check"
        const val SEEN = "seen_ids"
        const val CRITICAL = "critical"
        const val OPENED = "opened_id"
    }
}
