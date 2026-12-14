package io.github.kalasyan.recompa.core.romm

/** A RomM version ("5.5.2"); "development" builds count as the newest. */
data class RommVersion(val major: Int, val minor: Int, val patch: Int, val development: Boolean = false) : Comparable<RommVersion> {
    override fun compareTo(other: RommVersion): Int = when {
        development != other.development -> if (development) 1 else -1
        else -> compareValuesBy(this, other, { it.major }, { it.minor }, { it.patch })
    }

    override fun toString(): String = if (development) "development" else "$major.$minor.$patch"

    /** RomM supports Recompa at all (client tokens and pairing codes). */
    val supported: Boolean get() = this >= MIN

    /** RomM can pair by QR (the device flow). */
    val hasDeviceFlow: Boolean get() = this >= DEVICE_FLOW

    /** A client token can revoke itself. */
    val canSelfRevoke: Boolean get() = this >= SELF_REVOKE

    companion object {
        val MIN = RommVersion(5, 0, 0)
        val DEVICE_FLOW = RommVersion(5, 4, 0)
        val SELF_REVOKE = RommVersion(5, 5, 0)

        /** "5.5.2", "v5.4", "5.5.0-beta.1", "development"; null when it isn't a version. */
        fun parse(text: String?): RommVersion? {
            val t = text?.trim()?.removePrefix("v")?.removePrefix("V") ?: return null
            if (t.equals("development", ignoreCase = true) || t.equals("dev", ignoreCase = true)) {
                return RommVersion(Int.MAX_VALUE, 0, 0, development = true)
            }
            val m = Regex("""^(\d+)(?:\.(\d+))?(?:\.(\d+))?""").find(t) ?: return null
            return RommVersion(m.groupValues[1].toInt(), m.groupValues[2].toIntOrNull() ?: 0, m.groupValues[3].toIntOrNull() ?: 0)
        }
    }
}
