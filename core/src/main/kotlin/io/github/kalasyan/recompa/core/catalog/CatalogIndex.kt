package io.github.kalasyan.recompa.core.catalog

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.math.roundToInt

/** The catalog as published in `index.json` by `tools/catalog/build_index.py`. */
@Serializable
data class CatalogIndex(
    @SerialName("schema_version") val schemaVersion: Int,
    @SerialName("generated_at") val generatedAt: String,
    val ports: List<Port>,
    /** Where the app sends reports and suggestions without a GitHub account; the first of the feedback servers. */
    @SerialName("feedback_url") val feedbackUrl: String? = null,
    /** The original platforms with their names, so the app can show ones added after it was built. */
    val platforms: List<Platform> = emptyList(),
    /** Fallback hosts for the catalog, Recompa's files and feedback; see `core/net/Servers`. */
    val servers: Map<String, List<String>> = emptyMap(),
    /**
     * Emulator apps, installed like ports: each has the shape of a [Port] (`type` is
     * [Port.EMULATOR_APP]) plus [Port.systems]. Apps older than the field ignore it.
     */
    val emulators: List<Port> = emptyList(),
    /** GPU driver packages the app only downloads; see [Driver]. */
    val drivers: List<Driver> = emptyList(),
    /** The GPU families drivers are made for, with how to recognise the device's. */
    val gpus: List<Gpu> = emptyList(),
    /**
     * Pages of games that are only in a collection now (no version of their own): published
     * apart so apps older than collections never see a page with nothing to install.
     * [CatalogParser] adds them to [ports].
     */
    @SerialName("linked_pages") val linkedPages: List<Port> = emptyList(),
) {
    /** The collection (and its game) that absorbed the page [id] (`games[].formerly`), if any. */
    fun absorbedBy(id: String): Pair<Port, Game>? {
        for (port in ports) {
            val game = port.games.firstOrNull { it.formerly == id } ?: continue
            return port to game
        }
        return null
    }

    /** The port [id] names: its own, else the one that absorbed it (a merge or a collection's game). */
    fun portFor(id: String): Port? = ports.firstOrNull { it.id == id } ?: ports.firstOrNull { id in it.aliases }
}

@Serializable
data class Platform(
    val id: String,
    val name: String,
    /** The platform's slugs on RomM, in order of preference; empty when RomM has none. */
    val romm: List<String> = emptyList(),
)

@Serializable
data class Port(
    val id: String,
    val name: String,
    val game: String,
    /** What to sort the game by when its name doesn't (say "Zelda" for "The Legend of Zelda"); null to use [game]. */
    @SerialName("sort_name") val sortName: String? = null,
    @SerialName("original_platform") val originalPlatform: String,
    val type: String,
    val upstream: String? = null,
    /** The game on Steam, so the player's own copy can be found in a store download (GameNative...). */
    val steam: SteamApp? = null,
    /** The game's GOG product id. */
    @SerialName("gog_id") val gogId: String? = null,
    /** A fixed GOG build to download, when not the latest. */
    @SerialName("gog_build") val gogBuild: String? = null,
    /** The game on the Epic Games Store: its title or app name. */
    val epic: String? = null,
    val license: String? = null,
    val description: String? = null,
    val forks: List<Fork>,
    val requirements: Requirements,
    val assets: List<Asset> = emptyList(),
    val media: Media? = null,
    val art: Art? = null,
    /** How the port runs on each device, from players' reports of all its versions. */
    val reports: List<DeviceReport> = emptyList(),
    /** The stars players gave its versions (summed), when any has votes. */
    val rating: Rating? = null,
    /** The texts in other languages, by language code. The fields above are in English. */
    val i18n: Map<String, PortTexts> = emptyMap(),
    /** When the catalog first published this port (UTC, ISO 8601); null in catalogs older than the field. */
    @SerialName("added_at") val addedAt: String? = null,
    /** Ids of ports merged into this one: what Recompa installed under them belongs here now. */
    val aliases: List<String> = emptyList(),
    /** The game's genres, ids from [Genres.ALL]; empty in catalogs older than the field. */
    val genres: List<String> = emptyList(),
    /** How many times the APKs of all its versions were downloaded from GitHub; null in older catalogs. */
    val downloads: Long? = null,
    /** Emulators only: the platforms it emulates (ids of [CatalogIndex.platforms]). */
    val systems: List<String> = emptyList(),
    /** Emulators only: who makes it. */
    val developer: String? = null,
    /** Emulators only: a warning for its page, in Markdown (say, that it needs your own firmware). */
    @SerialName("notes_md") val notesMd: String? = null,
    /**
     * Tools section only: [EMULATOR_KIND], [PORT_BUILDER] (an app that builds a game's APK on
     * the device from the player's copy) or [UTILITY] (a useful app that is neither, like a storage
     * widget or a frontend). Null in catalogs older than the field: an emulator.
     */
    @SerialName("kind") val toolKind: String? = null,
    /** A collection's games ([isCollection]): one APK that plays several games. */
    val games: List<Game> = emptyList(),
    /** The collections that have this game's page (`games[].port`), and which of their games it is. */
    val collections: List<CollectionLink> = emptyList(),
) {
    /** One APK that plays several games ([games]), shown as one page with one install. */
    val isCollection: Boolean get() = !isEmulator && toolKind == COLLECTION_KIND && games.isNotEmpty()

    /** The Steam game of [fork]: the version's own wins over the port's. */
    fun steamFor(fork: Fork? = null): SteamApp? = fork?.steam ?: steam

    /** The GOG product id of [fork]: the version's own wins over the port's. */
    fun gogIdFor(fork: Fork? = null): String? = fork?.gogId ?: gogId

    /** The fixed GOG build of [fork]: the version's own wins over the port's. */
    fun gogBuildFor(fork: Fork? = null): String? = fork?.gogBuild ?: gogBuild

    /** The Epic Games Store game of [fork]: the version's own wins over the port's. */
    fun epicFor(fork: Fork? = null): String? = fork?.epic ?: epic

    /** [game] of this collection, by id. */
    fun game(id: String?): Game? = games.firstOrNull { it.id == id }

    /**
     * The ids Recompa may have recorded an install of this port under: its own, those merged
     * into it, and for a collection the pages of its games (its APK was listed there before).
     */
    val recordIds: List<String> get() = (listOf(id) + aliases + games.mapNotNull { it.port }).distinct()

    /** The names a search finds this port by: its own and its games'. */
    val searchNames: List<String> get() = listOf(name, game) + games.map { it.name }
    /** An app the player added to the library from the device, not from the catalog (see [ExternalApp]). */
    val isExternal: Boolean get() = type == EXTERNAL_APP

    /** Whether this is an emulator app of the catalog's emulator section rather than a game port. */
    val isEmulator: Boolean get() = type == EMULATOR_APP

    /** A tool that builds the game's APK on the device rather than emulating it. */
    val isPortBuilder: Boolean get() = isEmulator && toolKind == PORT_BUILDER

    /** A useful app of the tools section that neither emulates nor builds games (it has no [systems]). */
    val isUtility: Boolean get() = isEmulator && toolKind == UTILITY

    /**
     * The versions of the game a player can install: each fork (or separate port of the same
     * game) with a published release.
     */
    val versions: List<Fork> get() = forks.filter { it.release != null }

    /** The version to suggest: the best rated by players, else the first one (see [ForkRanking]). */
    val recommendedFork: Fork? get() = ForkRanking.best(forks)

    /**
     * The version to suggest to a player who came from [platform]'s filter or shelf: the best
     * rated of that platform's versions, so a game with PS3 and PS4 versions suggests the PS4
     * one under PS4. With no platform, or none of its versions released, [recommendedFork].
     */
    fun recommendedFork(platform: String?): Fork? =
        platform?.let { p -> ForkRanking.best(forks.filter { platformOf(it) == p }) } ?: recommendedFork

    /** The files to ask the player for when they use [fork]: its own, else the port's. */
    fun assetsFor(fork: Fork): List<Asset> = fork.assets.ifEmpty { assets }

    fun fork(repo: String?): Fork? = forks.firstOrNull { it.repo == repo }

    /** The original platform of [fork]: its own, else the port's. */
    fun platformOf(fork: Fork): String = fork.originalPlatform ?: originalPlatform

    /**
     * Every original platform of the game's versions, the port's first: what the catalog
     * filters and shelves by. Versions without a release count too, so a port shows up
     * under its own platform as before.
     */
    val platforms: List<String> get() =
        (listOf(originalPlatform) + forks.map(::platformOf) + games.map { it.originalPlatform ?: originalPlatform }).distinct()

    /** Whether any version that can be installed uses a second screen on dual-screen handhelds. */
    val dualScreen: Boolean get() = forks.any { it.dualScreen && it.release != null } ||
        (isCollection && games.any { it.dualScreen == true } && versions.isNotEmpty())

    /** Whether any version that can be installed runs well on Mali GPUs (MediaTek...), according to its author. */
    val maliGood: Boolean get() = forks.any { it.mali == "good" && it.release != null }

    /** This port with its texts in [language] when the catalog has them, in English otherwise. */
    fun localized(language: String): Port {
        val texts = i18n[language] ?: return this
        return copy(
            description = texts.description ?: description,
            assets = assets.map { asset -> texts.assets[asset.id]?.let(asset::localized) ?: asset },
            games = games.map { game ->
                val known = texts.knownIssues[Game.issuesKey(game.id)].orEmpty()
                game.copy(
                    assets = game.assets.map { asset -> texts.assets["${game.id}/${asset.id}"]?.let(asset::localized) ?: asset },
                    knownIssues = game.knownIssues.map { issue -> known[issue.id]?.let { issue.copy(text = it) } ?: issue },
                )
            },
            forks = forks.map { fork ->
                val known = texts.knownIssues[fork.repo.lowercase()].orEmpty()
                val export = texts.saves[fork.repo] ?: texts.saves[fork.repo.lowercase()]
                var localized = fork
                if (known.isNotEmpty()) {
                    localized = localized.copy(knownIssues = fork.knownIssues.map { issue ->
                        known[issue.id]?.let { issue.copy(text = it) } ?: issue
                    })
                }
                if (export != null && localized.saves != null) {
                    localized = localized.copy(saves = localized.saves.copy(exportMd = export))
                }
                localized
            },
        )
    }

    companion object {
        /** The [type] of the catalog's emulators. */
        const val EMULATOR_APP = "emulator-app"

        /** The [toolKind]s of the tools section. */
        const val EMULATOR_KIND = "emulator"
        const val PORT_BUILDER = "port-builder"
        const val UTILITY = "utility"

        /** The `kind` of a collection (one APK, several games). */
        const val COLLECTION_KIND = "collection"

        /** The [type] of an app the player added to the library from the device (see [ExternalApp]). */
        const val EXTERNAL_APP = "external-app"
    }

    /** The stars of this port summed from its versions': null when none of them has votes. */
    fun ratingFrom(forks: List<Fork>): Rating? {
        val hist = (1..5).map { stars -> forks.sumOf { it.rating?.hist?.getOrNull(stars - 1) ?: 0 } }
        return if (hist.sum() == 0) null else Rating.of(hist)
    }
}

/** One game of a collection: its own page, files and reports, but no APK of its own. */
@Serializable
data class Game(
    /** Stable within the collection: reports say which game with it. */
    val id: String,
    val name: String,
    @SerialName("original_platform") val originalPlatform: String? = null,
    /** The id of the game's own page in the catalog, if it has one. */
    val port: String? = null,
    /** The id of a page this game absorbed: what Recompa knew by that id is this game now. */
    val formerly: String? = null,
    val cover: String? = null,
    val logo: String? = null,
    /** The files this game asks for, besides the collection's own. */
    val assets: List<Asset> = emptyList(),
    @SerialName("dual_screen") val dualScreen: Boolean? = null,
    @SerialName("known_issues") val knownIssues: List<KnownIssue> = emptyList(),
    /** How this game runs on each device, from players' reports that named it. */
    val reports: List<DeviceReport> = emptyList(),
) {
    /** The files that must be there for the game to play ([Asset.optional] ones aside). */
    val requiredAssets: List<Asset> get() = assets.filterNot { it.optional }

    /**
     * [assets] with the ids the collection uses for them (`<game id>-<asset id>`), so two games'
     * files never clash: the files wizard keeps them under these, and recompa-sdk asks for them so.
     */
    val collectionAssets: List<Asset> get() = assets.map { it.copy(id = "$id-${it.id}") }

    companion object {
        /** Where a game's known issues are among the translated ones (keyed by fork repository). */
        fun issuesKey(gameId: String) = "games/$gameId"
    }
}

/** A collection that has a game's page: [id] of the collection and [game] of its games. */
@Serializable
data class CollectionLink(val id: String, val game: String)

/**
 * Players' stars for a version (1-5) or a port (its versions summed), as the catalog and the
 * feedback endpoint publish them.
 */
@Serializable
data class Rating(
    val n: Int = 0,
    val avg: Double = 0.0,
    val hist: List<Int> = emptyList(),
) {
    /** Whether there are enough votes to show an average instead of just the count. */
    val shown: Boolean get() = n >= MIN_VOTES

    companion object {
        const val MIN_VOTES = 3

        /** A rating from the five per-star counts (1 to 5 stars). */
        fun of(hist: List<Int>): Rating {
            val counts = (0 until 5).map { hist.getOrNull(it) ?: 0 }
            val n = counts.sum()
            val stars = (1..5).sumOf { it * counts[it - 1] }
            val avg = if (n == 0) 0.0 else (stars * 100.0 / n).roundToInt() / 100.0
            return Rating(n = n, avg = avg, hist = counts)
        }
    }
}

/** A problem players should know before installing a version, written by the panel. */
@Serializable
data class KnownIssue(
    val id: String,
    val text: String,
    @SerialName("added_at") val addedAt: String? = null,
)

/** The smoothed average used to rank rated ports (`bayesian`), so few votes don't top the list. */
fun bayesian(rating: Rating, globalMean: Double, c: Int = 5): Double {
    if (rating.n <= 0) return globalMean
    val stars = (1..5).sumOf { it * (rating.hist.getOrNull(it - 1) ?: 0) }
    return (c * globalMean + stars) / (c + rating.n)
}

@Serializable
data class PortTexts(
    val description: String? = null,
    val assets: Map<String, AssetTexts> = emptyMap(),
    /** Translated known issues: lowercase fork repository -> issue id -> text. */
    @SerialName("known_issues") val knownIssues: Map<String, Map<String, String>> = emptyMap(),
    /** Translated saves instructions: fork repository -> text. */
    @SerialName("saves") val saves: Map<String, String> = emptyMap(),
)

@Serializable
data class AssetTexts(
    val label: String? = null,
    @SerialName("instructions_md") val instructionsMd: String? = null,
    /** Labels of the accepted files that have one, in the same order. */
    val accepted: List<String> = emptyList(),
)

/**
 * The catalog's summary of a fork whose author changed signing keys: where the current line
 * started and how many changes it has seen.
 */
@Serializable
data class SignatureChange(
    @SerialName("since_tag") val sinceTag: String,
    @SerialName("since_at") val sinceAt: String? = null,
    /** `signer`, `package` or `signer+package`. */
    val kind: String = "signer",
    @SerialName("notes_url") val notesUrl: String? = null,
    val changes: Int = 1,
    val unstable: Boolean = false,
) {
    /** Whether the package changed too, so the new build installs as another app. */
    val packageChanged: Boolean get() = kind.contains("package")
}

/**
 * A signing line the fork published before the current one: the same game, but a build Android
 * only replaces by uninstalling the old one (or installing it side by side, when the package changed).
 */
@Serializable
data class FormerLine(
    @SerialName("signer_sha256") val signerSha256: String,
    @SerialName("package") val packageName: String? = null,
    @SerialName("until_tag") val untilTag: String? = null,
    @SerialName("until_at") val untilAt: String? = null,
    val release: Release? = null,
    val history: List<Release> = emptyList(),
)

/** Where a version keeps its saves, to warn players before uninstalling it. */
@Serializable
data class Saves(
    /** `app` (gone with the uninstall), `shared` (survives) or `unknown`. */
    val location: String = "unknown",
    val path: String? = null,
    /** How to export them, in English (translations in the port's i18n). */
    @SerialName("export_md") val exportMd: String? = null,
)

/**
 * One version of a port's game: a build from one repository. Several forks of the same project,
 * and separate ports of the same game, are all versions of one port; they share everything but
 * their releases and their players' reports.
 */
@Serializable
data class Fork(
    /** `owner/name` on GitHub; `host/path` on another forge (`codeberg.org/owner/name`, `gitlab.com/group/project`). */
    val repo: String,
    /** The repository's page when it is not on GitHub; null for GitHub and in older catalogs. */
    @SerialName("repo_url") val repoUrl: String? = null,
    /** The forge [repoUrl] is on: `forgejo` (also Gitea, Codeberg) or `gitlab`; null on GitHub. */
    val forge: String? = null,
    /** This version's own name, when it is not the port's. */
    val name: String? = null,
    /** This version's type (recomp, decomp...), when it is not the port's. */
    val type: String? = null,
    /** This version's original platform, when it is not the port's (say, a PC port of an N64 game). */
    @SerialName("original_platform") val originalPlatform: String? = null,
    /** This version's Steam game, when it is not the port's (see [Port.steamFor]). */
    val steam: SteamApp? = null,
    /** This version's GOG product id, when it is not the port's. */
    @SerialName("gog_id") val gogId: String? = null,
    /** This version's fixed GOG build, when it is not the port's. */
    @SerialName("gog_build") val gogBuild: String? = null,
    /** This version's Epic Games Store game, when it is not the port's. */
    val epic: String? = null,
    /** The id of the port this version was in before it was merged into this one. */
    val formerly: String? = null,
    val official: Boolean = false,
    val channel: String = "stable",
    @SerialName("asset_pattern") val assetPattern: String,
    @SerialName("package") val packageName: String? = null,
    @SerialName("signer_sha256") val signerSha256: String? = null,
    val verified: Boolean = false,
    @SerialName("tested_on") val testedOn: List<String> = emptyList(),
    /** True when this version uses a second screen on dual-screen handhelds (AYN Thor...): a map, an inventory or a menu there. */
    @SerialName("dual_screen") val dualScreen: Boolean = false,
    /**
     * How this version does on Mali GPUs (MediaTek, Google Tensor, older Exynos, Unisoc),
     * according to its author: "good", "partial", "untested" or "unsupported"; null when nobody checked.
     */
    val mali: String? = null,
    val release: Release? = null,
    /** Earlier releases that can still be installed, newest first. */
    val history: List<Release> = emptyList(),
    /** Releases the catalog warns against, for example because they break saves. */
    val blocked: List<BlockedRelease> = emptyList(),
    /** How this version runs on each device, from players' reports. */
    val reports: List<DeviceReport> = emptyList(),
    /** The stars players gave this version; null without votes or in older catalogs. */
    val rating: Rating? = null,
    /** Problems players should know before installing it, in English (translations in the port's i18n). */
    @SerialName("known_issues") val knownIssues: List<KnownIssue> = emptyList(),
    /** How many times this version's APKs were downloaded from GitHub; null in older catalogs. */
    val downloads: Long? = null,
    /** The files this version asks for when they differ from the port's own (a launcher that takes the game another way). */
    val assets: List<Asset> = emptyList(),
    /** Where this version's current signing line started; null in older catalogs or when it never changed. */
    val signature: SignatureChange? = null,
    /** Earlier signing lines, newest first (at most two). */
    @SerialName("former_lines") val formerLines: List<FormerLine> = emptyList(),
    /** Where this version keeps its saves, when the catalog says. */
    val saves: Saves? = null,
) {
    fun blockedReason(tag: String?): BlockedRelease? = blocked.firstOrNull { it.tag == tag }

    /** The repository's name without its owner (or host and group), to tell versions apart when they have no name. */
    val repoName: String get() = repo.substringAfterLast('/')

    /** The repository's page: [repoUrl], or GitHub's for `owner/name`. */
    val webUrl: String get() = repoUrl?.takeIf { it.startsWith("https://") } ?: "https://github.com/$repo"

    /** True when the repository is on GitHub. */
    val onGitHub: Boolean get() = repoUrl == null && repo.count { it == '/' } == 1

    /**
     * The page to open a new issue on the repository with [title] and [body] filled in, or null
     * when the forge is not one Recompa knows how to fill in.
     */
    fun newIssueUrl(title: String, body: String): String? {
        fun enc(value: String) = java.net.URLEncoder.encode(value, "UTF-8").replace("+", "%20")
        val base = webUrl.trimEnd('/')
        return when {
            onGitHub || forge == "forgejo" -> "$base/issues/new?title=${enc(title)}&body=${enc(body)}"
            forge == "gitlab" -> "$base/-/issues/new?issue%5Btitle%5D=${enc(title)}&issue%5Bdescription%5D=${enc(body)}"
            else -> null
        }
    }

    /** The release page on GitHub for [tag]. */
    fun notesUrl(tag: String): String =
        "https://github.com/$repo/releases/tag/${java.net.URLEncoder.encode(tag, "UTF-8").replace("+", "%20")}"

    /** The release page on GitHub: the catalog's link, else the one for its tag. */
    fun notesUrl(release: Release): String = release.notesUrl ?: notesUrl(release.tag)

    /**
     * The earlier signing line an installed build belongs to, from its signers and its package,
     * or null when it is the current line or the catalog does not know it.
     */
    fun lineOf(signers: List<String>, packageName: String): FormerLine? = formerLines.firstOrNull { line ->
        line.packageName == packageName &&
            signers.any { signer -> signer.equals(line.signerSha256, ignoreCase = true) }
    }

    /**
     * The package and signer of the signing line a release belongs to: the current one, or the
     * former line that published it (to install it over its own line, not over the new one).
     */
    fun pinsFor(release: Release?): Pair<String?, String?> {
        if (release == null) return packageName to signerSha256
        if (release.tag == this.release?.tag || history.any { it.tag == release.tag }) {
            return packageName to signerSha256
        }
        val line = formerLines.firstOrNull { it.release?.tag == release.tag || it.history.any { h -> h.tag == release.tag } }
        return if (line != null) line.packageName to line.signerSha256 else packageName to signerSha256
    }

    /**
     * What an update from [installedTag] brings: the current release and the history newer
     * than it, newest first. Only the current release when the installed one is not listed.
     */
    fun releasesSince(installedTag: String?): List<Release> {
        val current = release ?: return emptyList()
        val listed = listOf(current) + history
        val at = listed.indexOfFirst { it.tag == installedTag }
        return if (at < 0) listOf(current) else listed.take(at)
    }

    /** The current release and the history, plus everything the earlier signing lines published. */
    val allReleases: List<Release>
        get() = listOfNotNull(release) + history +
            formerLines.flatMap { listOfNotNull(it.release) + it.history }
}

/** How players rate the versions of a port, to recommend one. */
object ForkRanking {
    /** Positive reports (perfect or playable) minus broken ones, on every device. */
    fun score(reports: List<DeviceReport>): Int = reports.sumOf { it.great + it.playable - it.broken }

    /**
     * The best rated fork with a release. Ties (and forks nobody reported on yet) go to the
     * most "perfect" reports, then to the catalog's order, which already puts the best rated
     * first when it was built and otherwise follows the order the curator chose.
     */
    fun best(forks: List<Fork>): Fork? = forks.withIndex()
        .filter { it.value.release != null }
        .maxWithOrNull(
            compareBy<IndexedValue<Fork>>({ score(it.value.reports) }, { r -> r.value.reports.sumOf { it.great } })
                .thenByDescending { it.index },
        )?.value
}

@Serializable
data class BlockedRelease(
    val tag: String,
    val reason: String? = null,
)

/** Players' reports for one device model. */
@Serializable
data class DeviceReport(
    val device: String,
    val great: Int = 0,
    val playable: Int = 0,
    val broken: Int = 0,
    /** The release tag of the newest report, when the player gave one. */
    @SerialName("last_tag") val lastTag: String? = null,
    @SerialName("last_at") val lastAt: String? = null,
) {
    val total: Int get() = great + playable + broken
}

@Serializable
data class Release(
    val tag: String,
    val name: String,
    @SerialName("published_at") val publishedAt: String? = null,
    val prerelease: Boolean = false,
    val asset: ReleaseAsset,
    /**
     * The release's other APKs, one per architecture, when it publishes more than one.
     * They share the main asset's package and signer; the catalog guarantees it.
     */
    val variants: List<ReleaseAsset> = emptyList(),
    /** The release page on GitHub, when the catalog says it (see [Fork.notesUrl]). */
    @SerialName("notes_url") val notesUrl: String? = null,
    /**
     * The recompa-sdk protocol version the release's APK declares; null when it doesn't use
     * the library (or the catalog did not look yet). See `core.sdk.SdkRules`.
     */
    val sdk: Int? = null,
    /** Whether the catalog publishes this release's notes (`notes/<port id>.json`, see [PortNotes]). */
    val notes: Boolean = false,
) {
    /** The main APK and the variants. */
    val allAssets: List<ReleaseAsset> get() = listOf(asset) + variants
}

@Serializable
data class ReleaseAsset(
    val name: String,
    val url: String,
    val size: Long? = null,
    val sha256: String? = null,
    /** Set when the asset is a ZIP: the APK inside it that Recompa installs. */
    val entry: ArchiveEntry? = null,
    /** The same file on Recompa's other servers, tried when [url] fails (the app's own update). */
    val mirrors: List<String> = emptyList(),
    /**
     * The APK's architectures, read from its native libraries. `[]` means it has none and
     * runs anywhere; null, that the catalog did not say (see `AbiChoice`).
     */
    val abis: List<String>? = null,
    /** The APK's versionCode, when the catalog read it: a build installed by hand may be newer. */
    @SerialName("version_code") val versionCode: Long? = null,
)

@Serializable
data class ArchiveEntry(
    val path: String,
    val size: Long? = null,
    val sha256: String,
)

@Serializable
data class Requirements(
    val abi: List<String>,
    @SerialName("min_sdk") val minSdk: Int,
    val vulkan: Boolean = false,
)

@Serializable
data class Asset(
    val id: String,
    val label: String,
    val accepted: List<AcceptedFile> = emptyList(),
    @SerialName("convert_from") val convertFrom: List<String> = emptyList(),
    @SerialName("zip_ok") val zipOk: Boolean = true,
    /** SNES ROMs: a 512-byte copier header is dropped before the hash is checked. */
    @SerialName("strip_copier_header") val stripCopierHeader: Boolean = false,
    /** The player sets this up by hand (a whole folder, a download in the port): there is no file to pick. */
    val manual: Boolean = false,
    /** Extras (a DLC, videos): shown, but the game is ready without them. */
    val optional: Boolean = false,
    val delivery: Delivery,
    @SerialName("instructions_md") val instructionsMd: String? = null,
    /** PC games: which files of a store install (Steam, GOG, Epic) this is; null when the catalog doesn't say. */
    @SerialName("pc_files") val pcFiles: PcFiles? = null,
    /** What to search for on the player's RomM when the game's name finds the wrong one. */
    @SerialName("romm_search") val rommSearch: String? = null,
    /** False when this isn't something a RomM server has (a title update, a phone's data folder...). */
    val romm: Boolean = true,
) {
    fun localized(texts: AssetTexts): Asset {
        val labels = texts.accepted.iterator()
        return copy(
            label = texts.label ?: label,
            instructionsMd = texts.instructionsMd ?: instructionsMd,
            accepted = accepted.map { file ->
                if (file.label != null && labels.hasNext()) file.copy(label = labels.next()) else file
            },
        )
    }
}

/** A game on Steam: its app id and the folder Steam installs it in (`steamapps/common/<installdir>`). */
@Serializable
data class SteamApp(
    val appid: Long,
    val installdir: String? = null,
    /** The branch the port takes, when not the default one. */
    val branch: String? = null,
    /** The depots to download, when not all of the build's. */
    val depots: List<Long>? = null,
)

/**
 * The files of a PC game's install that an asset is. Paths are relative to the install folder, use `/`
 * and ignore case; in [include], `**` is any path and `*` one path segment.
 */
@Serializable
data class PcFiles(
    /** The build of the game the port takes: windows, linux or any. */
    val build: String = "windows",
    /** Globs of the files the port needs; empty for the whole install. */
    val include: List<String> = emptyList(),
    /** Paths that must be there for the copy to be usable. */
    val required: List<String> = emptyList(),
    /** A path that marks the game's root folder, when it is not the install folder itself. */
    @SerialName("root_marker") val rootMarker: String? = null,
    /** How the port takes the files: folder or zip. */
    @SerialName("as") val delivery: String = "folder",
)

@Serializable
data class AcceptedFile(
    val sha1: String,
    val label: String? = null,
    val format: String? = null,
)

@Serializable
data class Delivery(
    val mode: DeliveryMode,
    val path: String? = null,
    val filename: String? = null,
)

@Serializable
enum class DeliveryMode {
    @SerialName("shared_folder") SHARED_FOLDER,
    @SerialName("in_app_picker") IN_APP_PICKER,
    @SerialName("intent") INTENT,
}

@Serializable
data class Media(
    val icon: String? = null,
    val screenshots: List<String> = emptyList(),
)

/** Art resolved by the catalog build: SteamGridDB cover, hero and logo, and IGDB screenshots. */
@Serializable
data class Art(
    val cover: String? = null,
    val hero: String? = null,
    val logo: String? = null,
    val screenshots: List<String> = emptyList(),
    @SerialName("igdb_cover") val igdbCover: String? = null,
    /** Square icon; emulators and drivers only. */
    val icon: String? = null,
) {
    /** Covers to try in order: SteamGridDB's, then IGDB's. */
    val covers: List<String> get() = listOfNotNull(cover, igdbCover)

    /** Wide backgrounds to try in order: the hero, then the first screenshot. */
    val backdrops: List<String> get() = listOfNotNull(hero, screenshots.firstOrNull())
}

/** The genres a port can have, in the order the library lists them (the catalog's build uses the same ids). */
object Genres {
    val ALL = listOf(
        "action", "adventure", "platform", "shooter", "rpg", "fighting", "racing", "sports",
        "strategy", "simulation", "puzzle", "horror", "arcade", "music",
    )

    /** The genres of [ports] with how many ports each has, in the order of [ALL]; unknown ids last. */
    fun counts(ports: List<Port>): List<Pair<String, Int>> = ports.flatMap { it.genres.distinct() }
        .groupingBy { it }.eachCount().entries
        .sortedBy { ALL.indexOf(it.key).takeIf { i -> i >= 0 } ?: Int.MAX_VALUE }
        .map { it.key to it.value }
}
