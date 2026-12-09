package io.github.kalasyan.recompa.core.catalog

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The compatibility reports as the feedback endpoint counts them right now (`GET /reports`):
 * by port id ([reports], all its versions together) and by port id and fork repository
 * ([forks]). Same rows as `reports` of each port and each fork in `index.json`, which only
 * change when the catalog is rebuilt. Endpoints from before versions had their own reports
 * answer without [forks].
 */
@Serializable
data class LiveReports(
    @SerialName("generated_at") val generatedAt: String? = null,
    val reports: Map<String, List<DeviceReport>> = emptyMap(),
    val forks: Map<String, Map<String, List<DeviceReport>>>? = null,
    /** The stars per fork, lowercase repository -> [n, sum, s1, s2, s3, s4, s5]; null in older answers. */
    val ratings: Map<String, List<Int>>? = null,
    /** The reports of each game of a collection: collection id -> game id -> rows; null in older answers. */
    val games: Map<String, Map<String, List<DeviceReport>>>? = null,
) {
    /** [game]'s reports in collection [port]: the live ones, else [fallback] (the catalog's). */
    fun gameReports(port: String, game: String, fallback: List<DeviceReport>): List<DeviceReport> {
        val live = games ?: return fallback // an endpoint from before collections
        return live[port]?.get(game) ?: if (port in reports) emptyList() else fallback
    }
    /** The live stars of [repo], or null when it has none (or its entry doesn't add up). */
    fun ratingOf(repo: String): Rating? {
        val entry = ratings?.get(repo.lowercase()) ?: return null
        if (entry.size != 7 || entry.any { it < 0 }) return null
        val n = entry[0]
        val sum = entry[1]
        val hist = entry.drop(2)
        if (n != hist.sum() || sum != (1..5).sumOf { it * hist[it - 1] }) return null
        return Rating(n = n, avg = if (n == 0) 0.0 else (sum * 100.0 / n).toInt() / 100.0, hist = hist)
    }

    /**
     * The stars with this phone's vote changed from [old] to [new] (0 means none), so it shows
     * at once. Does nothing when the answer has no ratings (an old endpoint) or they don't add up.
     */
    fun withVote(repo: String, old: Int, new: Int): LiveReports {
        val current = ratings ?: return this
        val key = repo.lowercase()
        val entry = current[key]?.toMutableList() ?: MutableList(7) { 0 }
        if (entry.size != 7) return this
        fun adjust(stars: Int, delta: Int) {
            if (stars in 1..5) entry[2 + stars - 1] = (entry[2 + stars - 1] + delta).coerceAtLeast(0)
        }
        adjust(old, -1)
        adjust(new, 1)
        entry[0] = (1..5).sumOf { entry[1 + it] }
        entry[1] = (1..5).sumOf { it * entry[1 + it] }
        val updated = if (entry[0] == 0) current - key else current + (key to entry)
        return copy(ratings = updated)
    }

    /**
     * [port]'s reports, and those of its version [fork], with one more from [device], until the
     * next answer of the endpoint counts it. The fallbacks are the catalog's rows.
     */
    fun withReport(
        port: String,
        fork: String?,
        device: String,
        result: String,
        tag: String?,
        fallback: List<DeviceReport>,
        forkFallback: List<DeviceReport> = emptyList(),
        game: String? = null,
        gameFallback: List<DeviceReport> = emptyList(),
    ): LiveReports {
        val all = add(reports[port] ?: fallback, device, result, tag) ?: return this
        var byGame = games
        if (game != null) {
            val mine = games?.get(port)
            val rows = add(mine?.get(game) ?: gameFallback, device, result, tag) ?: return this
            byGame = (games ?: emptyMap()) + (port to ((mine ?: emptyMap()) + (game to rows)))
        }
        var byFork = forks
        if (fork != null) {
            val mine = forks?.get(port)
            val rows = add(mine?.get(fork) ?: forkFallback, device, result, tag) ?: return this
            byFork = (forks ?: emptyMap()) + (port to ((mine ?: emptyMap()) + (fork to rows)))
        }
        return copy(reports = reports + (port to all), forks = byFork, games = byGame)
    }

    private fun add(rows: List<DeviceReport>, device: String, result: String, tag: String?): List<DeviceReport>? {
        val existing = rows.firstOrNull { it.device.equals(device, ignoreCase = true) } ?: DeviceReport(device)
        val updated = when (result) {
            "great" -> existing.copy(great = existing.great + 1)
            "playable" -> existing.copy(playable = existing.playable + 1)
            "broken" -> existing.copy(broken = existing.broken + 1)
            else -> return null
        }.copy(lastTag = tag)
        return (rows.filterNot { it === existing } + updated).sortedByDescending { it.total }
    }

    companion object {
        private val json = Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
        }

        fun parse(text: String): LiveReports = json.decodeFromString(serializer(), text)
    }
}
