package io.github.kalasyan.recompa.core.catalog

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

object CatalogParser {
    /** Highest `schema_version` this build understands. */
    const val SUPPORTED_SCHEMA_VERSION = 1

    /**
     * Ids of catalog entries this build never shows. `recompa-app` is Recompa itself, listed
     * only so that apps up to 0.4.2 (which find updates on GitHub alone) see it as an installed
     * port with an update; newer builds update themselves from recompa.app's version.json.
     */
    val HIDDEN_PORT_IDS = setOf("recompa-app")

    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }

    /**
     * Parses `index.json`. Throws [UnsupportedCatalogException] when the catalog was
     * written for a newer app, so the UI can ask the user to update Recompa.
     */
    fun parse(text: String): CatalogIndex {
        val index = try {
            json.decodeFromString(CatalogIndex.serializer(), text)
        } catch (e: SerializationException) {
            throw IllegalArgumentException("Malformed catalog: ${e.message}", e)
        }
        if (index.schemaVersion > SUPPORTED_SCHEMA_VERSION) {
            throw UnsupportedCatalogException(index.schemaVersion)
        }
        // Pages whose game is only in a collection come apart for older apps: they are pages too.
        val ports = index.ports + index.linkedPages.filter { page -> index.ports.none { it.id == page.id } }
        return index.copy(ports = ports.filterNot { it.id in HIDDEN_PORT_IDS }, linkedPages = emptyList())
    }

    /** Parses `emulators.json`, published apart from `index.json`. */
    fun parseEmulators(text: String): EmulatorsFile = decode(EmulatorsFile.serializer(), text).also { check(it.schemaVersion) }

    /** Parses `drivers.json`, published apart from `index.json`. */
    fun parseDrivers(text: String): DriversFile = decode(DriversFile.serializer(), text).also { check(it.schemaVersion) }

    private fun <T> decode(serializer: kotlinx.serialization.KSerializer<T>, text: String): T = try {
        json.decodeFromString(serializer, text)
    } catch (e: SerializationException) {
        throw IllegalArgumentException("Malformed catalog: ${e.message}", e)
    }

    private fun check(schemaVersion: Int) {
        if (schemaVersion > SUPPORTED_SCHEMA_VERSION) throw UnsupportedCatalogException(schemaVersion)
    }
}

class UnsupportedCatalogException(val schemaVersion: Int) :
    Exception("Catalog schema $schemaVersion is newer than ${CatalogParser.SUPPORTED_SCHEMA_VERSION}")
