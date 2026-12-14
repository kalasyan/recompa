package io.github.kalasyan.recompa.core.gog

import io.github.kalasyan.recompa.core.catalog.PcFiles
import io.github.kalasyan.recompa.core.download.DownloadPlan
import io.github.kalasyan.recompa.core.download.PlannedFile
import io.github.kalasyan.recompa.core.sources.PcEntry
import io.github.kalasyan.recompa.core.sources.PcFilesPlan
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.Inflater

/** A build of a GOG game, from content-system's builds list. */
data class GogBuild(val id: String, val link: String, val generation: Int, val branch: String?)

/** A depot of a GOG build: its manifest (a hash), languages and bitness. */
data class GogDepot(val productId: String, val manifest: String, val languages: List<String>, val bitness: List<String>, val size: Long)

/** A build's manifest: where the game installs and its depots. */
data class GogBuildManifest(val baseProductId: String, val installDirectory: String, val depots: List<GogDepot>)

/** A chunk of a GOG file: zlib-compressed, with the MD5 of both forms. */
data class GogChunk(val md5: String, val size: Long, val compressedMd5: String, val compressedSize: Long)

data class GogFile(val path: String, val chunks: List<GogChunk>) {
    val size: Long get() = chunks.sumOf { it.size }
}

/** A secure link endpoint: a URL format and its `{name}` parameters. */
data class GogEndpoint(val urlFormat: String, val parameters: Map<String, String>)

sealed interface GogBuildChoice {
    data class Ok(val build: GogBuild) : GogBuildChoice
    /** Only pre-Galaxy (generation 1) builds: not downloadable from Recompa yet. */
    data object OnlyOld : GogBuildChoice
    data object None : GogBuildChoice
}

/**
 * GOG's content system (v2, "Galaxy" builds), as far as Recompa uses it: the games of the account,
 * a game's builds and depots, their files and chunks. No code of GOG Galaxy's or of other clients
 * is used; the JSON comes from content-system.gog.com and cdn.gog.com.
 */
object GogContent {
    private val json = Json { ignoreUnknownKeys = true }

    /** The product ids of `embed.gog.com/user/data/games`. */
    fun ownedGames(body: String): Set<String> =
        json.parseToJsonElement(body).jsonObject["owned"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }?.toSet().orEmpty()

    /** The catalog's fixed build, else the newest public generation 2 build. */
    fun chooseBuild(body: String, fixedBuild: String?): GogBuildChoice {
        val items = json.parseToJsonElement(body).jsonObject["items"]?.jsonArray.orEmpty().map { it.jsonObject }
        val builds = items.map {
            GogBuild(it.str("build_id") ?: "", it.str("link") ?: "", it["generation"]?.jsonPrimitive?.intOrNull ?: 1, it.str("branch"))
        }
        if (fixedBuild != null) return builds.firstOrNull { it.id == fixedBuild }?.let { GogBuildChoice.Ok(it) } ?: GogBuildChoice.None
        val galaxy = builds.filter { it.generation == 2 && it.branch == null }
        return when {
            galaxy.isNotEmpty() -> GogBuildChoice.Ok(galaxy.first())
            builds.isNotEmpty() -> GogBuildChoice.OnlyOld
            else -> GogBuildChoice.None
        }
    }

    fun parseBuildManifest(body: String): GogBuildManifest {
        val o = json.parseToJsonElement(body).jsonObject
        val depots = o["depots"]?.jsonArray.orEmpty().map { it.jsonObject }.map { d ->
            GogDepot(
                productId = d.str("productId") ?: "",
                manifest = d.str("manifest") ?: "",
                languages = d["languages"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull?.lowercase(Locale.ROOT) }.orEmpty(),
                bitness = d["osBitness"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty(),
                size = d["size"]?.jsonPrimitive?.longOrNull ?: 0,
            )
        }
        return GogBuildManifest(o.str("baseProductId") ?: "", o.str("installDirectory") ?: "", depots)
    }

    /**
     * The depots to download: the game's own (or a DLC the player owns), for every language ("*")
     * or the system's (else English), and 64-bit when a depot says its bitness.
     */
    fun chooseDepots(manifest: GogBuildManifest, language: String, owned: Set<String>): List<GogDepot> {
        val mine = manifest.depots.filter { it.productId == manifest.baseProductId || it.productId in owned }
            .filter { it.bitness.isEmpty() || "64" in it.bitness }
        val lang = gogLanguage(language)
        val wanted = if (mine.any { speaks(it, lang) }) lang else "en"
        return mine.filter { d -> d.languages.isEmpty() || "*" in d.languages || speaks(d, wanted) }
    }

    /** Whether a depot is in [code] ("es"), whatever form its languages take ("es-ES", "spanish"). */
    private fun speaks(d: GogDepot, code: String): Boolean =
        d.languages.any { it.substringBefore('-') == code || NAMES[it] == code }

    private val NAMES = mapOf("english" to "en", "spanish" to "es", "french" to "fr", "german" to "de", "portuguese" to "pt",
        "brazilian" to "pt", "italian" to "it", "russian" to "ru", "polish" to "pl", "japanese" to "ja")

    /** GOG's language code for an Android/Java one ("es-ES" → "es"). */
    fun gogLanguage(code: String): String =
        code.lowercase(Locale.ROOT).substringBefore('-').substringBefore('_').ifEmpty { "en" }

    fun parseDepotManifest(body: String): List<GogFile> {
        val items = json.parseToJsonElement(body).jsonObject["depot"]?.jsonObject?.get("items")?.jsonArray.orEmpty()
        return items.map { it.jsonObject }.filter { it.str("type") == "DepotFile" }.map { f ->
            GogFile(
                path = (f.str("path") ?: "").replace('\\', '/'),
                chunks = f["chunks"]?.jsonArray.orEmpty().map { it.jsonObject }.map { c ->
                    GogChunk(c.str("md5") ?: "", c["size"]?.jsonPrimitive?.longOrNull ?: 0, c.str("compressedMd5") ?: "",
                        c["compressedSize"]?.jsonPrimitive?.longOrNull ?: 0)
                },
            )
        }
    }

    /** Where a manifest or chunk is, from its hash: `ab/cd/abcd…`. */
    fun galaxyPath(hash: String): String = "${hash.take(2)}/${hash.drop(2).take(2)}/$hash"

    /** A chunk as downloaded: checked (compressed MD5), inflated, checked again; its bytes. */
    fun openChunk(compressed: ByteArray, chunk: GogChunk): ByteArray {
        if (md5(compressed) != chunk.compressedMd5.lowercase(Locale.ROOT)) throw ChunkException("compressed md5")
        val bytes = inflate(compressed, chunk.size.toInt())
        if (chunk.md5.isNotEmpty() && md5(bytes) != chunk.md5.lowercase(Locale.ROOT)) throw ChunkException("md5")
        return bytes
    }

    class ChunkException(message: String) : Exception(message)

    /** zlib, as GOG's manifests and chunks are. */
    fun inflate(data: ByteArray, sizeHint: Int = data.size * 4): ByteArray {
        val inflater = Inflater()
        inflater.setInput(data)
        val out = ByteArrayOutputStream(maxOf(sizeHint, 64))
        val buffer = ByteArray(1 shl 16)
        try {
            while (!inflater.finished()) {
                val n = inflater.inflate(buffer)
                if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) break
                out.write(buffer, 0, n)
            }
        } finally {
            inflater.end()
        }
        return out.toByteArray()
    }

    /** A manifest body: zlib when it is, plain JSON otherwise. */
    fun manifestText(bytes: ByteArray): String =
        if (bytes.isNotEmpty() && bytes[0] == 0x78.toByte()) inflate(bytes).decodeToString() else bytes.decodeToString()

    fun md5(bytes: ByteArray): String = MessageDigest.getInstance("MD5").digest(bytes).joinToString("") { "%02x".format(it) }

    /** The plan for a port's file from the player's GOG: the depots' files pc_files takes. */
    fun plan(key: String, label: String, productId: String, depotFiles: Map<String, List<GogFile>>, pc: PcFiles?): DownloadPlan {
        val byPath = LinkedHashMap<String, Pair<String, GogFile>>()
        depotFiles.forEach { (depotManifest, files) -> files.forEach { byPath[it.path] = depotManifest to it } }
        val copy = PcFilesPlan.plan(byPath.values.map { PcEntry(it.second.path, it.second.size) }, pc)
        val planned = copy.items.map { item ->
            val (depotManifest, f) = byPath.getValue(item.source)
            PlannedFile(item.target, f.size, null, ref(productId, depotManifest, f.path), version = md5(f.chunks.joinToString("") { it.md5 }.toByteArray()))
        }
        return DownloadPlan(key, SOURCE, label, planned)
    }

    const val SOURCE = "gog"

    fun ref(productId: String, depotManifest: String, path: String) = "$productId:$depotManifest:$path"

    data class Ref(val productId: String, val depotManifest: String, val path: String)

    fun parseRef(ref: String): Ref? {
        val parts = ref.split(':', limit = 3)
        return if (parts.size == 3) Ref(parts[0], parts[1], parts[2]) else null
    }

    /** The URL of a chunk from a secure link endpoint (`url_format` with `{name}` parameters). */
    fun chunkUrl(endpoint: GogEndpoint, compressedMd5: String): String {
        val params = endpoint.parameters.toMutableMap()
        params["path"] = (params["path"] ?: "") + "/" + galaxyPath(compressedMd5)
        var url = endpoint.urlFormat
        params.forEach { (k, v) -> url = url.replace("{$k}", v) }
        return url
    }

    /** The endpoints of a secure link answer, best first. */
    fun secureEndpoints(body: String): List<GogEndpoint> =
        (json.parseToJsonElement(body).jsonObject["urls"] as? JsonArray).orEmpty().map { it.jsonObject }
            .sortedBy { (it["priority"]?.jsonPrimitive?.intOrNull ?: 0) }
            .map { e ->
                GogEndpoint(e.str("url_format") ?: "",
                    e["parameters"]?.jsonObject.orEmpty().mapValues { (_, v) -> runCatching { v.jsonPrimitive.contentOrNull }.getOrNull() ?: v.toString() })
            }

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonElement)?.let { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }
}
