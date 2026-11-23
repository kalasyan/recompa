package io.github.kalasyan.recompa.core

import io.github.kalasyan.recompa.core.catalog.Fork
import io.github.kalasyan.recompa.core.catalog.Port
import io.github.kalasyan.recompa.core.catalog.Release
import io.github.kalasyan.recompa.core.catalog.ReleaseAsset
import io.github.kalasyan.recompa.core.catalog.Requirements
import io.github.kalasyan.recompa.core.device.Compatibility
import io.github.kalasyan.recompa.core.device.CompatibilityIssue
import io.github.kalasyan.recompa.core.device.DeviceProfile
import kotlin.test.Test
import kotlin.test.assertEquals

class CompatibilityTest {
    private val modern = DeviceProfile(listOf("arm64-v8a", "armeabi-v7a"), sdkInt = 34, hasVulkan = true)

    private fun port(variants: List<ReleaseAsset>) = Port(
        id = "demo", name = "Demo", game = "Demo", originalPlatform = "n64", type = "decomp",
        forks = listOf(
            Fork(
                repo = "someone/demo",
                assetPattern = "\\.apk$",
                release = Release(
                    tag = "v1", name = "v1",
                    asset = ReleaseAsset(name = "demo-arm64-v8a.apk", url = "https://e/a"),
                    variants = variants,
                ),
            ),
        ),
        requirements = Requirements(listOf("arm64-v8a"), 24),
    )

    @Test
    fun compatibleDeviceHasNoIssues() {
        assertEquals(emptyList(), Compatibility.check(Requirements(listOf("arm64-v8a"), 24, vulkan = true), modern))
    }

    @Test
    fun reportsEveryMissingRequirement() {
        val old = DeviceProfile(listOf("armeabi-v7a"), sdkInt = 23, hasVulkan = false)
        val issues = Compatibility.check(Requirements(listOf("arm64-v8a"), 24, vulkan = true), old)
        assertEquals(
            listOf(
                CompatibilityIssue.UnsupportedAbi(listOf("arm64-v8a")),
                CompatibilityIssue.AndroidTooOld(24),
                CompatibilityIssue.NoVulkan,
            ),
            issues,
        )
    }

    @Test
    fun emptyAbiListRunsOnAnyDevice() {
        assertEquals(emptyList(), Compatibility.check(Requirements(emptyList(), 24), modern))
    }

    @Test
    fun aPublishedVariantMakesThePortCompatibleOnAnotherAbi() {
        val phone32 = DeviceProfile(listOf("armeabi-v7a", "armeabi"), sdkInt = 34, hasVulkan = true)
        val v7a = ReleaseAsset(name = "demo-armeabi-v7a.apk", url = "https://e/b")
        assertEquals(emptyList(), Compatibility.check(port(listOf(v7a)), phone32))
        // Without the variant it is not, as before.
        assertEquals(
            listOf(CompatibilityIssue.UnsupportedAbi(listOf("arm64-v8a"))),
            Compatibility.check(port(emptyList()), phone32),
        )
    }
}
