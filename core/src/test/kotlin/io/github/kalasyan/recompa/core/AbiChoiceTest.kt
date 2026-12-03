package io.github.kalasyan.recompa.core

import io.github.kalasyan.recompa.core.catalog.Release
import io.github.kalasyan.recompa.core.catalog.ReleaseAsset
import io.github.kalasyan.recompa.core.device.AbiChoice
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AbiChoiceTest {
    private fun asset(name: String, abis: List<String>? = null) =
        ReleaseAsset(name = name, url = "https://example.com/$name", abis = abis)

    private fun release(asset: ReleaseAsset, variants: List<ReleaseAsset> = emptyList()) =
        Release(tag = "v1", name = "v1", asset = asset, variants = variants)

    private val arm64Phone = listOf("arm64-v8a", "armeabi-v7a", "armeabi")
    private val phone32 = listOf("armeabi-v7a", "armeabi")

    @Test
    fun picksTheApkOfThePreferredAbi() {
        val arm64 = asset("game-arm64-v8a.apk")
        val v7a = asset("game-armeabi-v7a.apk")
        val release = release(arm64, listOf(v7a))
        assertEquals(arm64, AbiChoice.assetFor(release, arm64Phone))
        assertEquals(v7a, AbiChoice.assetFor(release, phone32))
    }

    @Test
    fun picksTheX86ApkOnAnX86Device() {
        val arm64 = asset("app-arm64-v8a.apk")
        val x64 = asset("app-x86_64.apk", abis = listOf("x86_64"))
        val release = release(arm64, listOf(x64))
        assertEquals(x64, AbiChoice.assetFor(release, listOf("x86_64", "x86")))
    }

    @Test
    fun aReleaseWithoutVariantsAlwaysUsesTheMainApk() {
        val release = release(asset("game-arm64-v8a.apk"))
        assertEquals(release.asset, AbiChoice.assetFor(release, phone32))
    }

    @Test
    fun guessesTheAbiFromTheNameWhenTheCatalogDoesNotSay() {
        val arm64 = asset("Nightjar-Native-Nightly-Android-arm64.apk")
        val arm32 = asset("Nightjar-Native-Nightly-Android-arm32.apk")
        assertEquals(arm32, AbiChoice.assetFor(release(arm64, listOf(arm32)), phone32))
    }

    @Test
    fun aPlainNameWinsOverA32BitApkOnA64BitDevice() {
        // tinsarfal/GDroid: the arm64 build has no architecture in its name.
        val plain = asset("GDroid-0.1.31.apk")
        val v7 = asset("GDroid-0.1.31-armv7.apk")
        assertEquals(plain, AbiChoice.assetFor(release(v7, listOf(plain)), arm64Phone))
        assertEquals(plain, AbiChoice.assetFor(release(plain, listOf(v7)), arm64Phone))
        assertEquals(v7, AbiChoice.assetFor(release(plain, listOf(v7)), phone32))
        val known = asset("GDroid-0.1.31.apk", abis = listOf("arm64-v8a"))
        assertEquals(known, AbiChoice.assetFor(release(known, listOf(v7)), arm64Phone))
        assertEquals(v7, AbiChoice.assetFor(release(known, listOf(v7)), phone32))
    }

    @Test
    fun fallsBackToAUniversalApk() {
        val arm64 = asset("game-arm64-v8a.apk")
        val universal = asset("game-universal.apk")
        assertEquals(universal, AbiChoice.assetFor(release(arm64, listOf(universal)), listOf("mips")))
    }

    @Test
    fun guessFromName() {
        assertEquals(listOf("arm64-v8a"), AbiChoice.guessFromName("opcarnage-0.2.0-arm64-v8a-release.apk"))
        assertEquals(listOf("armeabi-v7a"), AbiChoice.guessFromName("Nightjar-Native-Nightly-Android-arm32.apk"))
        assertEquals(listOf("x86_64"), AbiChoice.guessFromName("game-x86_64.apk"))
        assertEquals(listOf("x86"), AbiChoice.guessFromName("game-x86.apk"))
        assertEquals(emptyList(), AbiChoice.guessFromName("app-universal-release.apk"))
        assertNull(AbiChoice.guessFromName("game.apk"))
    }

    @Test
    fun supportedAbisJoinsEveryPublishedApk() {
        val release = release(asset("game-arm64-v8a.apk"), listOf(asset("game-armeabi-v7a.apk")))
        assertEquals(setOf("arm64-v8a", "armeabi-v7a"), AbiChoice.supportedAbis(release))
        assertEquals(emptySet<String>(), AbiChoice.supportedAbis(release(asset("game.apk", abis = emptyList()))))
        assertNull(AbiChoice.supportedAbis(release(asset("game.apk"))))
    }
}
