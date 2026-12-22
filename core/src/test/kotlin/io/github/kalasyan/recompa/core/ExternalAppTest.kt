package io.github.kalasyan.recompa.core

import io.github.kalasyan.recompa.core.catalog.ExternalApp
import io.github.kalasyan.recompa.core.catalog.Port
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ExternalAppTest {
    @Test
    fun becomesAPortWithItsPackageAndArt() {
        val app = ExternalApp("com.example.game", "Example", cover = "/data/x/cover.jpg", icon = "/data/x/icon.png")
        val port = app.toPort()
        assertEquals("app:com.example.game", port.id)
        assertEquals(Port.EXTERNAL_APP, port.type)
        assertTrue(port.isExternal)
        assertEquals("android", port.originalPlatform)
        assertEquals("com.example.game", port.forks.single().packageName)
        assertNull(port.recommendedFork?.release)
        assertEquals(listOf("file:///data/x/cover.jpg"), port.art?.covers)
        assertEquals("file:///data/x/icon.png", port.art?.icon)
        assertTrue(port.versions.isEmpty())
    }

    @Test
    fun packageOfReadsOnlyExternalIds() {
        assertEquals("com.example.game", ExternalApp.packageOf("app:com.example.game"))
        assertNull(ExternalApp.packageOf("sm64"))
    }

    @Test
    fun listRoundTripsAndToleratesJunk() {
        val apps = listOf(ExternalApp("a.b", "A", addedAt = 5), ExternalApp("c.d", "C", platform = "pc", hero = "/h"))
        assertEquals(apps, ExternalApp.decodeList(ExternalApp.encodeList(apps)))
        assertEquals(emptyList(), ExternalApp.decodeList("not json"))
    }
}
