package io.github.kalasyan.recompa.core.epic

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.Base64
import java.util.Locale
import java.util.zip.CRC32
import java.util.zip.DataFormatException
import java.util.zip.Inflater
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** A chunk of an Epic build (about 1 MB unpacked), shared by the files that have bytes in it. */
class EpicChunk(
    /** 32 hex digits, uppercase. */
    val guid: String,
    val hash: Long,
    /** SHA-1 of the unpacked bytes, 40 hex digits; "" when the manifest doesn't say. */
    val sha1: String,
    val group: Int,
    /** Unpacked size; 0 when the manifest doesn't say. */
    val size: Int,
    /** The key it is encrypted with, or null when it isn't. */
    val secretGuid: String? = null,
)

/** Bytes of a file: [size] of them from [offset] in the chunk [guid]. */
data class EpicPart(val guid: String, val offset: Int, val size: Int)

data class EpicFile(val path: String, val sha1: String, val parts: List<EpicPart>, val tags: List<String> = emptyList(), val symlink: String = "") {
    val size: Long = parts.sumOf { it.size.toLong() }
}

class EpicFormatException(message: String) : Exception(message)

/**
 * An Epic build's manifest: its files, and the chunks they are cut from. Epic serves two forms, a
 * binary one and an older JSON one. The format was learned from Legendary (GPL-3.0,
 * github.com/legendary-gl/legendary); no code of Epic's is used.
 */
class EpicManifest(val version: Int, val buildVersion: String, val files: List<EpicFile>, chunks: List<EpicChunk>) {
    val chunks: Map<String, EpicChunk> = chunks.associateBy { it.guid }

    /** Where [chunk] is, from the build's base URL. */
    fun chunkPath(chunk: EpicChunk): String {
        val dir = when {
            version >= 22 -> "ChunksV5"
            version >= 15 -> "ChunksV4"
            version >= 6 -> "ChunksV3"
            version >= 3 -> "ChunksV2"
            else -> "Chunks"
        }
        val group = "%02d".format(Locale.ROOT, chunk.group)
        if (version < 22) return "$dir/$group/${"%016X".format(Locale.ROOT, chunk.hash)}_${chunk.guid}.chunk"
        val hash = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(chunk.hash).array()
        return "$dir/${chunk.secretGuid?.let { base64(guidBytes(it)) } ?: "plain"}/$group/${base64(hash)}_${base64(guidBytes(chunk.guid))}.chunk"
    }

    companion object {
        private const val MAGIC = 0x44BEC00C
        private const val CHUNK_MAGIC = 0xB1FE3AA2.toInt()
        private const val COMPRESSED = 1
        private const val ENCRYPTED = 2
        private const val NO_GUID = "00000000000000000000000000000000"
        private val json = Json { ignoreUnknownKeys = true }

        /** Reads a manifest, in either form. [secrets] are the keys the store gave with it, by guid. */
        fun parse(bytes: ByteArray, secrets: Map<String, String> = emptyMap()): EpicManifest = try {
            if (bytes.size >= 4 && Reader(bytes).int() == MAGIC) binary(bytes, secrets) else fromJson(bytes.decodeToString())
        } catch (e: EpicFormatException) {
            throw e
        } catch (e: Exception) {
            // Cut short, or not a manifest: whatever the reader tripped on.
            throw EpicFormatException("manifest: ${e.javaClass.simpleName}")
        }

        private fun binary(bytes: ByteArray, secrets: Map<String, String>): EpicManifest {
            val head = Reader(bytes)
            head.int()
            val headerSize = head.int()
            val unpackedSize = head.int()
            head.int()
            val sha = head.hex(20)
            val storedAs = head.byte()
            val headVersion = head.int()
            val secretGuid = if (headVersion >= 22) head.guid() else NO_GUID
            val tag = if (headVersion >= 22) head.bytes(16) else ByteArray(0)
            var body = bytes.copyOfRange(headerSize, bytes.size)
            if (storedAs and COMPRESSED != 0) {
                body = inflate(body, unpackedSize)
                if (sha1(body) != sha) throw EpicFormatException("manifest sha1")
            }
            val r = Reader(body)

            // About the build.
            var end = r.position + r.int()
            r.byte()
            val version = r.int()
            if (r.byte() == 1) throw EpicFormatException("a build without chunks")
            r.int()
            r.string() // app name
            val buildVersion = r.string()
            r.position = end

            // The chunks, a column at a time.
            end = r.position + r.int()
            r.byte()
            var count = r.count()
            val guids = List(count) { r.guid() }
            val hashes = LongArray(count) { r.long() }
            val shas = List(count) { r.hex(20) }
            val groups = IntArray(count) { r.byte() }
            val sizes = IntArray(count) { r.int() }
            repeat(count) { r.long() }
            val keys = if (version >= 22) List(count) { r.guid() } else null
            val chunks = List(count) { i ->
                EpicChunk(guids[i], hashes[i], known(shas[i]), groups[i], sizes[i], keys?.get(i)?.takeIf { it != NO_GUID })
            }
            r.position = end

            // The files, a column at a time too.
            end = r.position + r.int()
            r.byte()
            count = r.count()
            var names = List(count) { r.string() }
            var links = List(count) { r.string() }
            val fileShas = List(count) { r.hex(20) }
            repeat(count) { r.byte() }
            val tags = List(count) { List(r.count()) { r.string() } }
            val parts = List(count) {
                List(r.count()) {
                    val partEnd = r.position + r.int()
                    EpicPart(r.guid(), r.int(), r.int()).also { r.position = partEnd }
                }
            }
            r.position = end

            if (storedAs and ENCRYPTED != 0) {
                r.position += r.peekInt() // custom fields
                val hidden = Reader(decryptNames(r, secrets[secretGuid] ?: throw EpicFormatException("no key"), tag))
                repeat(2) { hidden.string() }
                repeat(hidden.count()) { hidden.string() }
                repeat(5) { hidden.string() }
                val both = List(count) { hidden.string() to hidden.string() }
                names = both.map { it.first }
                links = both.map { it.second }
            }
            return EpicManifest(version, buildVersion, List(count) { EpicFile(clean(names[it]), known(fileShas[it]), parts[it], tags[it], links[it]) }, chunks)
        }

        /** Newer builds can hide the files' names: the block with them, opened. */
        private fun decryptNames(r: Reader, key: String, tag: ByteArray): ByteArray {
            r.int(); r.byte(); r.int()
            val headerEnd = r.position + r.int()
            r.int()
            val storedAs = r.byte()
            val unpackedSize = r.int()
            r.int()
            val iv = r.bytes(r.count())
            r.position = headerEnd
            val plain = decrypt(r.bytes(r.count()), key, iv, tag)
            return if (storedAs and COMPRESSED != 0) inflate(plain, unpackedSize) else plain
        }

        private fun fromJson(text: String): EpicManifest {
            val o = json.parseToJsonElement(text).jsonObject
            if (o.text("bIsFileData").toBoolean()) throw EpicFormatException("a build without chunks")
            val version = number(o.text("ManifestFileVersion") ?: "013000000000").toInt()
            val hashes = o.getValue("ChunkHashList").jsonObject
            val shas = o["ChunkShaList"]?.jsonObject
            val groups = o["DataGroupList"]?.jsonObject
            val chunks = hashes.keys.map { guid ->
                EpicChunk(guid.uppercase(Locale.ROOT), number(hashes.text(guid)!!), known(shas?.text(guid).orEmpty().lowercase(Locale.ROOT)),
                    groups?.text(guid)?.let { number(it).toInt() } ?: group(guid), 0)
            }
            val files = o.getValue("FileManifestList").jsonArray.map { it.jsonObject }.map { f ->
                EpicFile(
                    path = clean(f.text("Filename").orEmpty()),
                    sha1 = known(f.text("FileHash").orEmpty().chunked(3).joinToString("") { "%02x".format(it.toInt()) }),
                    parts = f.getValue("FileChunkParts").jsonArray.map { it.jsonObject }.map { p ->
                        EpicPart(p.text("Guid")!!.uppercase(Locale.ROOT), number(p.text("Offset")!!).toInt(), number(p.text("Size")!!).toInt())
                    },
                    tags = f["InstallTags"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty(),
                )
            }
            return EpicManifest(version, o.text("BuildVersionString").orEmpty(), files, chunks)
        }

        /** The JSON form's numbers: each byte as three decimal digits, the lowest first. */
        internal fun number(blob: String): Long =
            blob.chunked(3).foldIndexed(0L) { i, n, byte -> n or (byte.toLong() shl (8 * i)) }

        /** The folder a chunk is in, when the manifest doesn't say. */
        private fun group(guid: String): Int = (CRC32().apply { update(guidBytes(guid)) }.value % 100).toInt()

        /** A chunk as downloaded: decrypted and unpacked as it needs, and checked against [chunk]. */
        fun openChunk(body: ByteArray, chunk: EpicChunk, secrets: Map<String, String> = emptyMap()): ByteArray = try {
            val r = Reader(body)
            if (r.int() != CHUNK_MAGIC) throw EpicFormatException("chunk magic")
            val version = r.int()
            val headerSize = r.int()
            val storedSize = r.int()
            r.position += 16 + 8
            val storedAs = r.byte()
            val sha = if (version >= 2) r.bytes(20) else ByteArray(20)
            if (version >= 2) r.byte()
            val size = if (version >= 3) r.int() else chunk.size
            val secret = if (version >= 4) r.guid() else NO_GUID
            val tag = if (version >= 4) r.bytes(16) else ByteArray(0)
            r.position = headerSize
            var data = r.bytes(storedSize)
            if (storedAs and ENCRYPTED != 0) data = decrypt(data, secrets[secret] ?: throw EpicFormatException("no key"), sha.copyOf(12), tag)
            if (storedAs and COMPRESSED != 0) data = inflate(data, size)
            if (chunk.size > 0 && data.size != chunk.size) throw EpicFormatException("chunk size")
            if (chunk.sha1.isNotEmpty() && sha1(data) != chunk.sha1) throw EpicFormatException("chunk sha1")
            data
        } catch (e: EpicFormatException) {
            throw e
        } catch (e: Exception) {
            throw EpicFormatException("chunk: ${e.javaClass.simpleName}")
        }

        fun sha1(bytes: ByteArray): String = MessageDigest.getInstance("SHA-1").digest(bytes).hex()

        private fun known(sha1: String) = if (sha1.any { it != '0' }) sha1 else ""

        private fun clean(path: String) = path.replace('\\', '/').trimStart('/')

        private fun base64(bytes: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

        /** A guid's bytes as Epic stores them: four little-endian numbers. */
        private fun guidBytes(guid: String): ByteArray {
            val out = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
            guid.chunked(8).forEach { out.putInt(it.toLong(16).toInt()) }
            return out.array()
        }

        private fun decrypt(data: ByteArray, key: String, iv: ByteArray, tag: ByteArray): ByteArray {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            val keyBytes = key.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(128, iv))
            return cipher.doFinal(data + tag)
        }

        private fun inflate(data: ByteArray, sizeHint: Int): ByteArray {
            val inflater = Inflater()
            inflater.setInput(data)
            val out = ByteArrayOutputStream(sizeHint.coerceIn(64, 1 shl 26))
            val buffer = ByteArray(1 shl 16)
            try {
                while (!inflater.finished()) {
                    val n = inflater.inflate(buffer)
                    if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) throw EpicFormatException("cut short")
                    out.write(buffer, 0, n)
                }
            } catch (e: DataFormatException) {
                throw EpicFormatException("zlib")
            } finally {
                inflater.end()
            }
            return out.toByteArray()
        }

        private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

        private fun JsonObject.text(key: String): String? = this[key]?.jsonPrimitive?.contentOrNull
    }

    /** Little-endian numbers and Unreal's strings. */
    private class Reader(bytes: ByteArray) {
        private val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        var position: Int
            get() = buffer.position()
            set(value) { buffer.position(value) }

        fun byte(): Int = buffer.get().toInt() and 0xff
        fun int(): Int = buffer.int
        fun peekInt(): Int = buffer.getInt(buffer.position())
        fun long(): Long = buffer.long

        /** How many of something follow: never more than the bytes left. */
        fun count(): Int = int().also { if (it < 0 || it > buffer.remaining()) throw EpicFormatException("count") }

        fun bytes(n: Int): ByteArray {
            if (n < 0 || n > buffer.remaining()) throw EpicFormatException("cut short")
            return ByteArray(n).also { buffer.get(it) }
        }

        fun hex(n: Int): String {
            val out = CharArray(n * 2)
            for (i in 0 until n) {
                val b = byte()
                out[2 * i] = DIGITS[b shr 4]
                out[2 * i + 1] = DIGITS[b and 15]
            }
            return String(out)
        }

        fun guid(): String {
            val out = CharArray(32)
            for (i in 0 until 4) {
                val n = int()
                for (j in 0 until 8) out[8 * i + j] = UPPER[(n ushr (28 - 4 * j)) and 15]
            }
            return String(out)
        }

        /** Its length counts the closing zero; a negative one says UTF-16. */
        fun string(): String {
            val n = int()
            return when {
                n == 0 -> ""
                n > 0 -> bytes(n).decodeToString(0, n - 1)
                else -> bytes(Math.multiplyExact(n, -2)).let { String(it, 0, it.size - 2, Charsets.UTF_16LE) }
            }
        }

        private companion object {
            const val DIGITS = "0123456789abcdef"
            const val UPPER = "0123456789ABCDEF"
        }
    }
}
