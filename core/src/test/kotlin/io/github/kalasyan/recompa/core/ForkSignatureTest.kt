package io.github.kalasyan.recompa.core

import io.github.kalasyan.recompa.core.catalog.Fork
import io.github.kalasyan.recompa.core.catalog.FormerLine
import io.github.kalasyan.recompa.core.catalog.Release
import io.github.kalasyan.recompa.core.catalog.ReleaseAsset
import io.github.kalasyan.recompa.core.catalog.SignatureChange
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ForkSignatureTest {
    private fun release(tag: String, sha: String, notes: String? = null) = Release(
        tag = tag,
        name = tag,
        asset = ReleaseAsset("a.apk", "https://example.com/$tag", sha256 = sha),
        notesUrl = notes,
    )

    private val old = release("LuigiV2.0", "old")
    private val fork = Fork(
        repo = "JayElDragon/luigis-mansion-android",
        assetPattern = "\\.apk$",
        packageName = "com.personal.luigismansion",
        signerSha256 = "new",
        release = release("V3.2", "new"),
        history = listOf(release("V3.1", "new")),
        signature = SignatureChange("V3.0"),
        formerLines = listOf(
            FormerLine("old", "com.personal.luigismansion", "LuigiV2.0", "2026-10-25",
                old, listOf(release("LuigiV1.0", "old"))),
        ),
    )

    @Test
    fun findsTheLineOfAnInstalledBuild() {
        assertEquals("LuigiV2.0", fork.lineOf(listOf("OLD"), "com.personal.luigismansion")?.untilTag)
        assertNull(fork.lineOf(listOf("new"), "com.personal.luigismansion"))
        assertNull(fork.lineOf(listOf("old"), "com.other"))
    }

    @Test
    fun pinsBelongToTheReleaseLine() {
        assertEquals("com.personal.luigismansion" to "new", fork.pinsFor(fork.release))
        assertEquals("com.personal.luigismansion" to "new", fork.pinsFor(fork.history.single()))
        assertEquals("com.personal.luigismansion" to "old", fork.pinsFor(old))
        assertEquals("com.personal.luigismansion" to "new", fork.pinsFor(null))
    }

    @Test
    fun allReleasesIncludeTheFormerLines() {
        assertEquals(listOf("V3.2", "V3.1", "LuigiV2.0", "LuigiV1.0"), fork.allReleases.map { it.tag })
    }

    @Test
    fun notesUrlFallsBackToTheTag() {
        assertEquals("https://github.com/JayElDragon/luigis-mansion-android/releases/tag/LuigiV2.0",
            fork.notesUrl(old))
        assertEquals("https://example.com/notes", fork.notesUrl(release("v1", "x", notes = "https://example.com/notes")))
    }

    @Test
    fun packageChangedReadsTheKind() {
        assertEquals(false, SignatureChange("v1").packageChanged)
        assertEquals(true, SignatureChange("v1", kind = "package").packageChanged)
        assertEquals(true, SignatureChange("v1", kind = "signer+package").packageChanged)
    }
}
