package io.github.kalasyan.recompa.core.catalog

/**
 * When to tell, with a notification, that the catalog gained ports. The phone keeps a mark: the
 * newest `added_at` it already told about (or that the player saw in the app). Ports added after
 * it are told together, at most once every [MIN_GAP_MS], so a busy day is one notification.
 */
object NewPortsNotice {
    /** At most one notification a day; a bit under 24 h so the 12-hourly check doesn't skip a day. */
    const val MIN_GAP_MS = 20L * 60 * 60 * 1000

    /** The newest stamp in [ports], or null when the catalog has no `added_at`. */
    fun newestStamp(ports: List<Port>): String? = ports.mapNotNull { it.addedAt }.maxOrNull()

    /**
     * Ports added after [mark], newest first. Nothing without a mark: a first check (a new
     * install, or the option just turned on) only sets the mark and never tells about the past.
     * Stamps are ISO 8601 in UTC, so text order is time order.
     */
    fun pending(ports: List<Port>, mark: String?): List<Port> {
        if (mark == null) return emptyList()
        return ports.filter { (it.addedAt ?: return@filter false) > mark }
            .sortedByDescending { it.addedAt }
    }

    /** Whether enough time passed since the last notification of new ports. */
    fun due(lastNotifiedMs: Long, nowMs: Long): Boolean = lastNotifiedMs <= 0 || nowMs - lastNotifiedMs >= MIN_GAP_MS

    /** The mark to keep after looking at [ports]: never moves back. */
    fun advance(mark: String?, ports: List<Port>): String? {
        val newest = newestStamp(ports) ?: return mark
        return if (mark == null || newest > mark) newest else mark
    }
}
