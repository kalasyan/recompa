package io.github.kalasyan.recompa.core

import io.github.kalasyan.recompa.core.catalog.CatalogIndex
import io.github.kalasyan.recompa.core.catalog.Fork
import io.github.kalasyan.recompa.core.catalog.KnownIssue
import io.github.kalasyan.recompa.core.catalog.Port
import io.github.kalasyan.recompa.core.catalog.PortTexts
import io.github.kalasyan.recompa.core.catalog.Rating
import io.github.kalasyan.recompa.core.catalog.Requirements
import io.github.kalasyan.recompa.core.catalog.bayesian
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RatingTest {
    private val json = Json { ignoreUnknownKeys = true }

    private fun fork(repo: String = "A/Port", rating: Rating? = null, issues: List<KnownIssue> = emptyList()) =
        Fork(repo = repo, assetPattern = "*.apk", rating = rating, knownIssues = issues)

    private fun port(vararg forks: Fork, rating: Rating? = null) = Port(
        id = "demo", name = "Demo", game = "Demo", originalPlatform = "n64", type = "decomp",
        forks = forks.toList(), requirements = Requirements(abi = listOf("arm64-v8a"), minSdk = 24),
        rating = rating,
    )

    @Test
    fun ratingFromHistogramComputesTheCountAndAverage() {
        assertEquals(Rating(5, 4.4, listOf(0, 0, 1, 1, 3)), Rating.of(listOf(0, 0, 1, 1, 3)))
        assertEquals(Rating(0, 0.0, listOf(0, 0, 0, 0, 0)), Rating.of(emptyList()))
        assertTrue(Rating(3, 4.0, listOf(0, 0, 0, 3, 0)).shown)
        assertTrue(!Rating(2, 5.0, listOf(0, 0, 0, 0, 2)).shown)
    }

    @Test
    fun thePortSumsItsVersionsStars() {
        val forks = listOf(
            fork("a/one", Rating(2, 4.0, listOf(0, 0, 0, 2, 0))),
            fork("b/two", Rating(1, 5.0, listOf(0, 0, 0, 0, 1))),
        )
        assertEquals(Rating(3, 4.33, listOf(0, 0, 0, 2, 1)), port().ratingFrom(forks))
        assertNull(port().ratingFrom(listOf(fork("a/one"))))
    }

    @Test
    fun localizeTranslatesTheKnownIssuesOfEachFork() {
        val data = port(fork(issues = listOf(KnownIssue("k-1", "El audio se corta."), KnownIssue("k-2", "Sin traducir."))))
            .copy(i18n = mapOf("es" to PortTexts(knownIssues = mapOf("a/port" to mapOf("k-1" to "The audio cuts out.")))))
        val issues = data.localized("es").forks.single().knownIssues
        assertEquals("The audio cuts out.", issues.first { it.id == "k-1" }.text)
        assertEquals("Sin traducir.", issues.first { it.id == "k-2" }.text)
    }

    @Test
    fun anOldCatalogWithoutRatingsOrKnownIssuesStillParses() {
        val index = json.decodeFromString<CatalogIndex>(
            """{"schema_version":1,"generated_at":"2026-01-01T00:00:00Z","ports":[
               {"id":"demo","name":"Demo","game":"Demo","original_platform":"n64","type":"decomp",
                "forks":[{"repo":"a/port","asset_pattern":"*.apk"}],
                "requirements":{"abi":["arm64-v8a"],"min_sdk":24}}]}""",
        )
        val port = index.ports.single()
        assertNull(port.rating)
        assertNull(port.forks.single().rating)
        assertTrue(port.forks.single().knownIssues.isEmpty())
    }

    @Test
    fun aNewCatalogPublishesRatingsAndKnownIssues() {
        val index = json.decodeFromString<CatalogIndex>(
            """{"schema_version":1,"generated_at":"2026-01-01T00:00:00Z","ports":[
               {"id":"demo","name":"Demo","game":"Demo","original_platform":"n64","type":"decomp",
                "rating":{"n":3,"avg":4.0,"hist":[0,0,0,3,0]},
                "forks":[{"repo":"a/port","asset_pattern":"*.apk",
                          "rating":{"n":3,"avg":4.0,"hist":[0,0,0,3,0]},
                          "known_issues":[{"id":"k-1","text":"El audio se corta.","added_at":"2026-11-23"}]}],
                "requirements":{"abi":["arm64-v8a"],"min_sdk":24}}]}""",
        )
        val port = index.ports.single()
        assertEquals(4.0, port.rating?.avg)
        assertEquals("k-1", port.forks.single().knownIssues.single().id)
    }

    @Test
    fun bayesianSmoothsFewVotesTowardsTheMean() {
        assertEquals(3.5, bayesian(Rating(1, 1.0, listOf(1, 0, 0, 0, 0)), globalMean = 4.0))
        assertEquals(4.0, bayesian(Rating(0), globalMean = 4.0))
    }
}
