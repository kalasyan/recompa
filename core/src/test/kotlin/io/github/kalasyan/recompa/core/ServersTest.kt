package io.github.kalasyan.recompa.core

import io.github.kalasyan.recompa.core.net.Servers
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ServersTest {
    @Test
    fun factoryListsAreHttpsAndNotEmpty() {
        for (kind in Servers.KINDS) {
            val urls = Servers.factory(kind)
            assertTrue(urls.isNotEmpty(), kind)
            assertTrue(urls.all { it.startsWith("https://") }, kind)
        }
    }

    @Test
    fun storedServersComeFirstWithoutDuplicatesOrTrailingSlashes() {
        val merged = Servers.merged(
            stored = listOf("https://a.example/", "https://files.recompa.app/"),
            factory = listOf("https://files.recompa.app/", "https://b.example"),
        )
        assertEquals(listOf("https://a.example", "https://files.recompa.app", "https://b.example"), merged)
    }

    @Test
    fun onlyHttpsUrlsAreKept() {
        val merged = Servers.merged(
            stored = listOf("http://plain.example", "not a url", " https://ok.example "),
            factory = emptyList(),
        )
        assertEquals(listOf("https://ok.example"), merged)
    }

    @Test
    fun joinsNamesWithOneSlash() {
        assertEquals("https://x.example/files/version.json", Servers.url("https://x.example/files/", "/version.json"))
        assertEquals("https://x.example/version.json", Servers.url("https://x.example", "version.json"))
    }
}
