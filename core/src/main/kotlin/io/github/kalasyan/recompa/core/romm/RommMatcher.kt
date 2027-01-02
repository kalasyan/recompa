package io.github.kalasyan.recompa.core.romm

import io.github.kalasyan.recompa.core.catalog.Asset
import java.util.Locale

/** What RommMatcher asks the player's RomM (the app caches [platforms] for 10 minutes). */
interface RommLookup {
    fun platforms(): RommResult<List<RommPlatform>>
    fun romByHash(sha1: String): RommResult<RommRom?>
    fun searchRoms(platformIds: List<Long>, term: String): RommResult<List<RommRom>>
}

/** A game on RomM and the file of it to fetch: [file] null means the whole game, as one .zip. */
data class RommPick(val rom: RommRom, val file: RommFile?) {
    /** The file's name; a game of several files comes as one .zip, a single-file one under its own name. */
    val fileName: String get() = file?.fileName ?: if (rom.hasMultipleFiles || rom.fsName.isEmpty()) {
        "${rom.fsName.substringBeforeLast('.').ifEmpty { "rom-${rom.id}" }}.zip"
    } else {
        rom.fsName
    }
    val sizeBytes: Long get() = file?.fileSizeBytes ?: rom.fsSizeBytes
}

sealed interface RommMatch {
    /** Surely the file: its SHA-1 is one the catalog accepts. */
    data class Exact(val pick: RommPick, val sha1: String) : RommMatch

    /** Games whose name looks like it, for the player to choose (never used without that). */
    data class Candidates(val picks: List<RommPick>, val term: String) : RommMatch

    /** The server has none of the port's platforms. */
    data class NoPlatform(val platformName: String) : RommMatch

    data class NotFound(val term: String, val platformName: String) : RommMatch
    data class Error(val result: RommResult<Nothing>) : RommMatch

    /** Not something RomM has (romm: false). */
    data object NotApplicable : RommMatch
}

/**
 * Finds a port's file on the player's RomM: first by the SHA-1s the catalog accepts (exact), then
 * by name on the port's RomM platforms (candidates to confirm). No code of RomM's is used.
 */
object RommMatcher {
    /** Hash lookups per search, at most. */
    const val MAX_HASH_CALLS = 20

    data class Input(
        val asset: Asset,
        /** The game's name in the catalog. */
        val game: String,
        /** RomM platform slugs of the port's platform (catalog platforms[].romm); empty: any platform. */
        val slugs: List<String>,
        /** The platform's name, for messages. */
        val platformName: String,
        /** Only the exact step (the after-install check). */
        val hashOnly: Boolean = false,
        /** A text the player typed instead of the game's name. */
        val term: String? = null,
    )

    /** A file set up by hand counts too: RomM brings it and the player takes it on to the port. */
    fun canUse(asset: Asset): Boolean = asset.romm

    fun match(input: Input, lookup: RommLookup): RommMatch {
        val asset = input.asset
        if (!canUse(asset)) return RommMatch.NotApplicable
        val wanted = input.slugs.map { it.lowercase(Locale.ROOT) }.toSet()
        fun onPlatform(slug: String?) = wanted.isEmpty() || slug?.lowercase(Locale.ROOT) in wanted

        // 1. By hash: exact.
        for (sha1 in asset.accepted.map { it.sha1.lowercase(Locale.ROOT) }.distinct().take(MAX_HASH_CALLS)) {
            when (val r = lookup.romByHash(sha1)) {
                is RommResult.Ok -> {
                    val rom = r.value ?: continue
                    if (onPlatform(rom.platformSlug)) return RommMatch.Exact(RommPick(rom, pickFile(rom, asset, sha1)), sha1)
                }
                is RommResult.ServerError, RommResult.NotRomm -> continue   // an older RomM without by-hash
                else -> return RommMatch.Error(r.failure())
            }
        }
        if (input.hashOnly) return RommMatch.NotFound("", input.platformName)

        // 2. By name, on the port's platforms that the server has.
        val platforms = when (val r = lookup.platforms()) {
            is RommResult.Ok -> r.value
            else -> return RommMatch.Error(r.failure())
        }
        val ids = if (wanted.isEmpty()) emptyList() else platforms.filter { p ->
            p.slug.lowercase(Locale.ROOT) in wanted || p.fsSlug?.lowercase(Locale.ROOT) in wanted
        }.map { it.id }
        if (wanted.isNotEmpty() && ids.isEmpty()) return RommMatch.NoPlatform(input.platformName)
        var term = cleanTerm(input.term ?: asset.rommSearch ?: input.game)
        var found = when (val r = lookup.searchRoms(ids, term)) {
            is RommResult.Ok -> r.value
            else -> return RommMatch.Error(r.failure())
        }
        if (found.isEmpty() && input.term == null && asset.rommSearch == null && " - " in term) {
            term = term.substringBefore(" - ").trim()
            found = (lookup.searchRoms(ids, term) as? RommResult.Ok)?.value.orEmpty()
        }
        found = found.filter { onPlatform(it.platformSlug) }
        if (found.isEmpty()) return RommMatch.NotFound(term, input.platformName)
        // A search result can still be exact: RomM sends each file's hash.
        val accepted = asset.accepted.map { it.sha1.lowercase(Locale.ROOT) }.toSet()
        for (rom in found) {
            val sha1 = hashesOf(rom).firstOrNull { it in accepted } ?: continue
            return RommMatch.Exact(RommPick(rom, pickFile(rom, asset, sha1)), sha1)
        }
        return RommMatch.Candidates(found.take(10).map { RommPick(it, pickFile(it, asset, null)) }, term)
    }

    /**
     * The file of [rom] to fetch: the one with an accepted hash (itself or inside an archive), else
     * the biggest one present whose extension fits what the port takes, else (when the port takes a
     * .zip) the whole game, else the biggest one present.
     */
    fun pickFile(rom: RommRom, asset: Asset, sha1: String?): RommFile? {
        // Search results may come without their files: a single-file game is then fetched as it is.
        val present = rom.files.filter { !it.missingFromFs }
        if (present.isEmpty()) return null
        val accepted = (listOfNotNull(sha1) + asset.accepted.map { it.sha1 }).map { it.lowercase(Locale.ROOT) }.toSet()
        present.firstOrNull { f ->
            f.sha1Hash?.lowercase(Locale.ROOT) in accepted || f.archiveMembers.any { it.sha1Hash?.lowercase(Locale.ROOT) in accepted }
        }?.let { return it }
        if (present.size == 1) return present.single()
        val extensions = buildSet {
            asset.accepted.mapNotNullTo(this) { it.format?.lowercase(Locale.ROOT)?.trimStart('.') }
            asset.convertFrom.mapTo(this) { it.lowercase(Locale.ROOT) }
            asset.delivery.filename?.substringAfterLast('.', "")?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }?.let(::add)
        }
        present.filter { it.fileName.substringAfterLast('.', "").lowercase(Locale.ROOT) in extensions }
            .maxByOrNull { it.fileSizeBytes }?.let { return it }
        if (asset.zipOk && present.size > 1) return null
        return present.maxByOrNull { it.fileSizeBytes }
    }

    /** The game's name as a search: without ™ ® ©. */
    fun cleanTerm(text: String): String = text.replace(Regex("[™®©]"), "").replace(Regex("\\s+"), " ").trim()

    private fun hashesOf(rom: RommRom): List<String> =
        (listOfNotNull(rom.sha1Hash) + rom.files.filter { !it.missingFromFs }.flatMap { f ->
            listOfNotNull(f.sha1Hash) + f.archiveMembers.mapNotNull { it.sha1Hash }
        }).map { it.lowercase(Locale.ROOT) }

    @Suppress("UNCHECKED_CAST")
    private fun RommResult<*>.failure(): RommResult<Nothing> = this as RommResult<Nothing>
}
