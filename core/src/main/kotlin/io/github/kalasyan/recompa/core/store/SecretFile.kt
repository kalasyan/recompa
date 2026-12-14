package io.github.kalasyan.recompa.core.store

import io.github.kalasyan.recompa.core.romm.TokenCipher
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.File
import javax.crypto.SecretKey

/**
 * One source's secrets (RomM, Steam, GOG) in one file, sealed whole with AES-GCM ([TokenCipher]).
 * The key comes from [key] (Android's Keystore in the app); when the file can't be opened with it
 * (a new device, a restored backup) [read] gives null and the caller starts again.
 */
class SecretFile(private val file: File, private val key: () -> SecretKey) {
    private val serializer = MapSerializer(String.serializer(), String.serializer())

    fun read(): Map<String, String>? {
        if (!file.exists()) return null
        val sealed = runCatching { file.readText() }.getOrNull() ?: return null
        val plain = runCatching { TokenCipher.open(key(), sealed.trim()) }.getOrNull() ?: return null
        return runCatching { Json.decodeFromString(serializer, plain) }.getOrNull()
    }

    fun write(values: Map<String, String>) {
        file.parentFile?.mkdirs()
        val tmp = File(file.path + ".tmp")
        tmp.writeText(TokenCipher.seal(key(), Json.encodeToString(serializer, values)))
        if (!tmp.renameTo(file)) {
            file.delete()
            tmp.renameTo(file)
        }
    }

    fun delete() {
        file.delete()
    }

    val exists: Boolean get() = file.exists()
}
