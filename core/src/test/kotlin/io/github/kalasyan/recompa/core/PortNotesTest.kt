package io.github.kalasyan.recompa.core

import io.github.kalasyan.recompa.core.catalog.CatalogParser
import io.github.kalasyan.recompa.core.catalog.PortNotes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PortNotesTest {
    @Test
    fun `a notes file is read and looked up by repository and tag`() {
        val notes = PortNotes.parse(
            """{"port":"demo","forks":{"Owner/Demo":{"v2":{"body":"## New\n- a","truncated":true},"v1":{"body":"old"}}},"extra":1}""",
        )
        assertEquals("## New\n- a", notes.of("owner/demo", "v2")?.body)
        assertTrue(notes.of("Owner/Demo", "v2")!!.truncated)
        assertFalse(notes.of("Owner/Demo", "v1")!!.truncated)
        assertNull(notes.of("Owner/Demo", "v0"))
        assertNull(notes.of("other/repo", "v1"))
    }

    private val catalog = """
        {"schema_version":1,"generated_at":"2026-12-21T00:00:00Z","ports":[{"id":"demo","name":"Demo","game":"Demo",
         "original_platform":"n64","type":"recomp","requirements":{"abi":["arm64-v8a"],"min_sdk":24},
         "forks":[{"repo":"o/demo","asset_pattern":"apk",
           "release":{"tag":"v3","name":"v3","notes":true,"asset":{"name":"a.apk","url":"https://x/a.apk"}},
           "history":[{"tag":"v2","name":"v2","asset":{"name":"a.apk","url":"https://x/a.apk"}},
                      {"tag":"v1","name":"v1","notes":true,"asset":{"name":"a.apk","url":"https://x/a.apk"}}]}]}]}
    """.trimIndent()

    @Test
    fun `the index marks releases with notes and an update lists what came after the installed one`() {
        val fork = CatalogParser.parse(catalog).ports.single().forks.single()
        assertTrue(fork.release!!.notes)
        assertEquals(listOf(false, true), fork.history.map { it.notes })
        assertEquals(listOf("v3", "v2"), fork.releasesSince("v1").map { it.tag })
        assertEquals(listOf("v3"), fork.releasesSince("v2").map { it.tag })
        assertEquals(listOf("v3"), fork.releasesSince("unknown").map { it.tag })
        assertEquals(listOf("v3"), fork.releasesSince(null).map { it.tag })
        assertEquals(emptyList(), fork.releasesSince("v3").map { it.tag })
    }
}
