package io.github.kalasyan.recompa.core.epic

import io.github.kalasyan.recompa.core.catalog.Fork
import io.github.kalasyan.recompa.core.catalog.PcFiles
import io.github.kalasyan.recompa.core.catalog.Port
import io.github.kalasyan.recompa.core.download.DownloadPlan
import io.github.kalasyan.recompa.core.download.PlannedFile
import io.github.kalasyan.recompa.core.sources.GameNativeLayout
import io.github.kalasyan.recompa.core.sources.PcEntry
import io.github.kalasyan.recompa.core.sources.PcFilesPlan
import io.github.kalasyan.recompa.core.sources.PcSourceRules
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import java.util.Locale

/** A game of the player's Epic account that has files to download. */
@Serializable
data class EpicGame(
    val appName: String,
    val namespace: String,
    val itemId: String,
    /** Epic's current build of it. */
    val build: String,
    /** "" until Epic's catalog was asked. */
    val title: String = "",
    /** A DLC, not a game of its own. */
    val dlc: Boolean = false,
)

/** An owned game for a port: [sure] when the catalog names it, not when only the names look the same. */
data class EpicMatch(val game: EpicGame, val sure: Boolean)

/** Where a build's manifest is, as the launcher service says. */
data class EpicBuild(
    val version: String,
    /** The manifest's SHA-1. */
    val hash: String,
    /** The manifest at each CDN, with its access parameters. */
    val manifestUrls: List<String>,
    /** The folder the chunks hang from, at each CDN. */
    val baseUrls: List<String>,
    val secrets: Map<String, String>,
)

/** What Epic's page says once the player signed in. */
sealed interface EpicSignIn {
    data class Code(val code: String) : EpicSignIn
    /** The account has something to accept with Epic first (its terms, say). */
    data object ActionNeeded : EpicSignIn
}

/**
 * The Epic Games Store, as far as Recompa uses it: the account's games, which one a port takes, and
 * a build's files. How the services answer was learned from Legendary and GameNative (both GPL-3.0).
 */
object EpicContent {
    const val SOURCE = "epic"
    private val json = Json { ignoreUnknownKeys = true }

    /** Reads the text of the page the sign-in ends on; null when it is some other page. */
    fun signIn(pageText: String): EpicSignIn? {
        val o = runCatching { json.parseToJsonElement(pageText.trim()).jsonObject }.getOrNull() ?: return null
        o.str("authorizationCode")?.takeIf { it.isNotEmpty() }?.let { return EpicSignIn.Code(it) }
        return if (o.str("errorCode").orEmpty().endsWith("corrective_action_required")) EpicSignIn.ActionNeeded else null
    }

    /** The account's downloads (launcher service, `assets/Windows`), without Unreal Engine's. */
    fun assets(body: String): List<EpicGame> = json.parseToJsonElement(body).jsonArray.map { it.jsonObject }.mapNotNull { a ->
        val namespace = a.str("namespace") ?: return@mapNotNull null
        if (namespace == "ue") return@mapNotNull null
        EpicGame(a.str("appName") ?: return@mapNotNull null, namespace, a.str("catalogItemId") ?: return@mapNotNull null, a.str("buildVersion").orEmpty())
    }

    /** [game] with its title and kind from Epic's catalog (`bulk/items`); as it was when it isn't there. */
    fun withDetails(game: EpicGame, body: String): EpicGame {
        val item = json.parseToJsonElement(body).jsonObject[game.itemId] as? JsonObject ?: return game
        return game.copy(title = item.str("title").orEmpty(), dlc = item["mainGameItem"].let { it != null && it != JsonNull })
    }

    fun encodeLibrary(games: List<EpicGame>): String = json.encodeToString(ListSerializer(EpicGame.serializer()), games)

    fun decodeLibrary(text: String?): List<EpicGame> =
        text?.let { runCatching { json.decodeFromString(ListSerializer(EpicGame.serializer()), it) }.getOrNull() }.orEmpty()

    /**
     * The owned game [port] takes: the one the catalog names (app name or title) or, for a PC port
     * whose catalog entry says nothing of Epic, one called the same.
     */
    fun match(port: Port, games: List<EpicGame>, fork: Fork? = null): EpicMatch? {
        val mine = games.filter { !it.dlc }
        fun titled(name: String): EpicGame? {
            val wanted = GameNativeLayout.normalize(name).ifEmpty { return null }
            return mine.firstOrNull { GameNativeLayout.normalize(it.title) == wanted }
        }
        port.epicFor(fork)?.let { epic ->
            return (mine.firstOrNull { it.appName.equals(epic, ignoreCase = true) } ?: titled(epic))?.let { EpicMatch(it, sure = true) }
        }
        if (!PcSourceRules.isPcPort(port)) return null
        return titled(port.game)?.let { EpicMatch(it, sure = false) }
    }

    /** The launcher service's answer about a game's manifest; null when it has no build. */
    fun build(body: String): EpicBuild? {
        val e = json.parseToJsonElement(body).jsonObject["elements"]?.jsonArray?.firstOrNull()?.jsonObject ?: return null
        val manifests = e["manifests"]?.jsonArray.orEmpty().map { it.jsonObject }.filter { it.str("uri") != null }
        if (manifests.isEmpty()) return null
        return EpicBuild(
            version = e.str("buildVersion").orEmpty(),
            hash = e.str("hash").orEmpty().lowercase(Locale.ROOT),
            manifestUrls = manifests.map { m ->
                val params = (m["queryParams"].takeIf { it != JsonNull })?.jsonArray.orEmpty().map { it.jsonObject }
                m.str("uri") + if (params.isEmpty()) "" else params.joinToString("&", "?") { "${it.str("name")}=${it.str("value")}" }
            },
            baseUrls = manifests.map { it.str("uri")!!.substringBeforeLast('/') }.distinct(),
            secrets = (e["secrets"] as? JsonObject).orEmpty().mapNotNull { (k, v) ->
                (v as? JsonPrimitive)?.contentOrNull?.let { k.uppercase(Locale.ROOT) to it }
            }.toMap(),
        )
    }

    /**
     * The files to download in [language]: all but those tagged only for other languages. Without
     * any in that language, English ones. Tags that name no language (a texture pack...) stay in.
     */
    fun chooseFiles(files: List<EpicFile>, language: String): List<EpicFile> {
        val spoken = files.map { f -> f.tags.map(::languageOf) }
        val own = language.lowercase(Locale.ROOT).substringBefore('-').substringBefore('_')
        val wanted = if (spoken.any { own in it }) own else "en"
        return files.filterIndexed { i, f -> f.symlink.isEmpty() && (spoken[i].isEmpty() || spoken[i].any { it == null || it == wanted }) }
    }

    private val LANGUAGES = mapOf(
        "arabic" to "ar", "bulgarian" to "bg", "chinese" to "zh", "chinesesimplified" to "zh", "chinesetraditional" to "zh",
        "czech" to "cs", "danish" to "da", "dutch" to "nl", "english" to "en", "finnish" to "fi", "french" to "fr", "german" to "de",
        "greek" to "el", "hungarian" to "hu", "italian" to "it", "japanese" to "ja", "korean" to "ko", "norwegian" to "no",
        "polish" to "pl", "portuguese" to "pt", "brazilian" to "pt", "romanian" to "ro", "russian" to "ru", "spanish" to "es",
        "swedish" to "sv", "thai" to "th", "turkish" to "tr", "ukrainian" to "uk", "vietnamese" to "vi",
    )
    private val LANGUAGE_CODE = Regex("([a-z]{2})([-_][a-z]{2,4})?")

    /** The language an install tag names ("German", "de-DE" → "de"), or null when it names none. */
    private fun languageOf(tag: String): String? {
        val t = tag.lowercase(Locale.ROOT)
        return LANGUAGES[t.filter { it in 'a'..'z' }] ?: LANGUAGE_CODE.matchEntire(t)?.groupValues?.get(1)?.takeIf { it in LANGUAGES.values }
    }

    sealed interface Planned {
        data class Ok(val plan: DownloadPlan) : Planned
        /** The build lacks files the catalog says are always there: it is another game or edition. */
        data class WrongGame(val missing: List<String>) : Planned
    }

    /** The plan for a port's file from [game]'s build: the files pc_files takes. */
    fun plan(key: String, label: String, game: EpicGame, hash: String, files: List<EpicFile>, pc: PcFiles?): Planned {
        val byPath = files.filter { f -> f.path.isNotEmpty() && f.path.split('/').none { it == ".." } }.associateBy { it.path }
        val copy = PcFilesPlan.plan(byPath.values.map { PcEntry(it.path, it.size) }, pc)
        if (copy.missingRequired.isNotEmpty() || copy.items.isEmpty()) return Planned.WrongGame(copy.missingRequired)
        return Planned.Ok(DownloadPlan(key, SOURCE, label, copy.items.map { item ->
            val f = byPath.getValue(item.source)
            PlannedFile(item.target, f.size, f.sha1.ifEmpty { null }, Ref(game.appName, game.namespace, game.itemId, hash, f.path).encode())
        }))
    }

    /** A planned file: the game, the manifest it was planned from and the file's path in it. */
    data class Ref(val appName: String, val namespace: String, val itemId: String, val hash: String, val path: String) {
        fun encode() = "$appName:$namespace:$itemId:$hash:$path"
    }

    fun parseRef(ref: String): Ref? {
        val p = ref.split(':', limit = 5)
        return if (p.size == 5) Ref(p[0], p[1], p[2], p[3], p[4]) else null
    }

    /** A game's folder name from its title, without what file systems refuse. */
    fun folderName(title: String): String =
        title.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}™®©]"), " ").replace(Regex("\\s+"), " ").trim().trimEnd('.')

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
}
