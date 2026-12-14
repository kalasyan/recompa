package io.github.kalasyan.recompa.core.sources

import io.github.kalasyan.recompa.core.catalog.Asset
import io.github.kalasyan.recompa.core.catalog.Port

/**
 * Somewhere the player already keeps their own game files (a GameNative store download, a RomM
 * server...), where Recompa can look for the files a port asks for.
 *
 * What a source finds (paths, the names of the player's games) stays on the device: it never goes
 * into reports, suggestions, diagnostics or the version ping.
 */
interface AssetSource {
    /** Stable id: "gamenative", "romm". */
    val id: String

    /** The copies of [asset] of [port] this source has, exact matches first. */
    suspend fun find(port: Port, asset: Asset): List<SourceMatch>
}

/**
 * One copy a source found.
 *
 * @property title what the player sees (the game's folder or title in the source).
 * @property detail where it is, in a few words (the store: "Steam", "GOG"...).
 * @property sizeBytes its size, when the source knows it cheaply.
 * @property exact true when it is surely this game (a store id or Steam's own folder name matched),
 *   false when only the names look alike.
 * @property ref what the source needs to open it later (a document id, a server id). Opaque.
 */
data class SourceMatch(
    val title: String,
    val detail: String?,
    val sizeBytes: Long?,
    val exact: Boolean,
    val ref: String,
)
