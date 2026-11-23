package io.github.kalasyan.recompa.core

import io.github.kalasyan.recompa.core.catalog.Fork
import io.github.kalasyan.recompa.core.catalog.FormerLine
import io.github.kalasyan.recompa.core.catalog.Release
import io.github.kalasyan.recompa.core.catalog.ReleaseAsset
import io.github.kalasyan.recompa.core.catalog.SignatureChange
import io.github.kalasyan.recompa.core.install.InstalledPackage
import io.github.kalasyan.recompa.core.install.PortStatus
import io.github.kalasyan.recompa.core.install.PortStatusResolver
import kotlin.test.Test
import kotlin.test.assertEquals

class PortStatusTest {
    private fun fork(repo: String, signer: String?, tag: String = "v2") = Fork(
        repo = repo,
        assetPattern = "\\.apk$",
        packageName = "com.example.port",
        signerSha256 = signer,
        release = Release(tag, tag, asset = ReleaseAsset("p.apk", "https://example.com/p.apk")),
    )

    private fun release(tag: String) = Release(tag, tag, asset = ReleaseAsset("p.apk", "https://example.com/p.apk"))

    private fun changedFork(
        currentSigner: String = "bb",
        currentPackage: String = "com.example.port",
        formerSigner: String = "aa",
        formerPackage: String = "com.example.port",
        kind: String = "signer",
    ) = Fork(
        repo = "main/port",
        assetPattern = "\\.apk$",
        packageName = currentPackage,
        signerSha256 = currentSigner,
        release = release("V3.2"),
        history = listOf(release("V3.1"), release("V3.0")),
        signature = SignatureChange("V3.0", kind = kind),
        formerLines = listOf(
            FormerLine(formerSigner, formerPackage, "LuigiV2.0", "2026-10-25", release("LuigiV2.0"),
                listOf(release("LuigiV1.0"))),
        ),
    )

    private val main = fork("main/port", "aa")
    private val alt = fork("alt/port", "bb")
    private fun installed(signer: String) = InstalledPackage("com.example.port", "1.0", listOf(signer))

    @Test
    fun notInstalled() {
        assertEquals(PortStatus.NotInstalled, PortStatusResolver.resolve(main, listOf(main, alt), null, null))
    }

    @Test
    fun upToDateAndUpdateAvailable() {
        assertEquals(PortStatus.UpToDate, PortStatusResolver.resolve(main, listOf(main), installed("aa"), "v2"))
        assertEquals(PortStatus.UpdateAvailable("v2"), PortStatusResolver.resolve(main, listOf(main), installed("aa"), "v1"))
    }

    @Test
    fun detectsOtherForkAndUnknownSigner() {
        assertEquals(PortStatus.OtherFork(alt), PortStatusResolver.resolve(main, listOf(main, alt), installed("bb"), null))
        assertEquals(PortStatus.UnknownSigner, PortStatusResolver.resolve(main, listOf(main, alt), installed("cc"), null))
    }

    @Test
    fun eachVersionHasItsOwnStatus() {
        // The other version installed in the same package: up to date there, taken here.
        assertEquals(PortStatus.UpToDate, PortStatusResolver.resolve(alt, listOf(main, alt), installed("bb"), "v2"))
        assertEquals(PortStatus.OtherFork(alt), PortStatusResolver.resolve(main, listOf(main, alt), installed("bb"), null))
    }

    @Test
    fun anOldSigningLineNeedsAnUninstall() {
        val changed = changedFork()
        val status = PortStatusResolver.resolve(changed, listOf(changed), installed("aa"), null)
        assertEquals(PortStatus.SignatureChanged("V3.2", changed.formerLines.single(), changed.signature), status)
    }

    @Test
    fun anOldPackageInstallsSideBySide() {
        val changed = changedFork(formerPackage = "com.old.port", kind = "signer+package")
        val old = InstalledPackage("com.old.port", "2.0", listOf("aa"))
        assertEquals(
            PortStatus.PackageChanged("V3.2", changed.formerLines.single(), changed.signature),
            PortStatusResolver.resolve(changed, listOf(changed), old, null),
        )
    }

    @Test
    fun theCurrentLineStillUpdatesNormally() {
        val changed = changedFork()
        assertEquals(PortStatus.UpToDate, PortStatusResolver.resolve(changed, listOf(changed), installed("bb"), "V3.2"))
        assertEquals(PortStatus.UpdateAvailable("V3.2"),
            PortStatusResolver.resolve(changed, listOf(changed), installed("bb"), "V3.1"))
        assertEquals(PortStatus.UnknownSigner,
            PortStatusResolver.resolve(changed, listOf(changed), installed("cc"), null))
    }

    @Test
    fun goingBackToAFormerLineIsAlsoASignatureChange() {
        val changed = changedFork(currentSigner = "aa", formerSigner = "bb")
        val status = PortStatusResolver.resolve(changed, listOf(changed), installed("bb"), null)
        assertEquals(PortStatus.SignatureChanged("V3.2", changed.formerLines.single(), changed.signature), status)
    }

    @Test
    fun anOlderCatalogBehavesAsBefore() {
        val plain = fork("main/port", "aa")
        assertEquals(PortStatus.UpdateAvailable("v2"), PortStatusResolver.resolve(plain, listOf(plain), installed("aa"), "v1"))
        assertEquals(PortStatus.UpToDate, PortStatusResolver.resolve(plain, listOf(plain), installed("aa"), "v2"))
        assertEquals(PortStatus.UnknownSigner, PortStatusResolver.resolve(plain, listOf(plain), installed("bb"), null))
    }

    @Test
    fun aVersionWithoutAPinnedSignerTrustsWhatRecompaInstalled() {
        val unpinned = fork("new/port", null)
        assertEquals(PortStatus.UpToDate, PortStatusResolver.resolve(unpinned, listOf(main, unpinned), installed("dd"), "v2"))
        assertEquals(PortStatus.UnknownSigner, PortStatusResolver.resolve(unpinned, listOf(main, unpinned), installed("dd"), null))
        assertEquals(
            PortStatus.OtherFork(main),
            PortStatusResolver.resolve(unpinned, listOf(main, unpinned), installed("dd"), null, claimedBy = main),
        )
    }
}
