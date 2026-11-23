package io.github.kalasyan.recompa.core

import io.github.kalasyan.recompa.core.catalog.DeviceReport
import io.github.kalasyan.recompa.core.catalog.LiveReports
import io.github.kalasyan.recompa.core.catalog.Rating
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LiveReportsTest {
    @Test
    fun parsesTheEndpointAnswer() {
        val live = LiveReports.parse(
            """{"generated_at":"2026-10-30T21:40:00Z","reports":{"demo":[
               {"device":"AYN Thor","great":2,"playable":0,"broken":1,"last_tag":"v1.1","last_at":"2026-10-30T21:00:00Z"}]}}""",
        )
        assertEquals(listOf(DeviceReport("AYN Thor", great = 2, broken = 1, lastTag = "v1.1", lastAt = "2026-10-30T21:00:00Z")), live.reports["demo"])
    }

    @Test
    fun addsASentReportToTheSameDevice() {
        val catalog = listOf(DeviceReport("Retroid Pocket 5", great = 3), DeviceReport("AYN Thor", playable = 1))
        val live = LiveReports().withReport("demo", null, "ayn thor", "great", "v2", fallback = catalog)
        assertEquals(
            listOf(DeviceReport("Retroid Pocket 5", great = 3), DeviceReport("AYN Thor", great = 1, playable = 1, lastTag = "v2")),
            live.reports["demo"],
        )
        val other = live.withReport("demo", null, "Odin 3", "broken", null, fallback = emptyList())
        assertEquals(DeviceReport("Odin 3", broken = 1), other.reports.getValue("demo").last())
    }

    @Test
    fun readsAndUpdatesTheReportsOfEachVersion() {
        val live = LiveReports.parse(
            """{"reports":{"demo":[{"device":"AYN Thor","great":1}]},
               "forks":{"demo":{"a/port":[{"device":"AYN Thor","great":1}]}}}""",
        )
        assertEquals(listOf(DeviceReport("AYN Thor", great = 1)), live.forks?.get("demo")?.get("a/port"))
        val sent = live.withReport("demo", "b/port", "Odin 2", "broken", "r1", fallback = emptyList())
        assertEquals(listOf(DeviceReport("Odin 2", broken = 1, lastTag = "r1")), sent.forks?.get("demo")?.get("b/port"))
        assertEquals(2, sent.reports.getValue("demo").size)
        assertEquals(null, LiveReports.parse("""{"reports":{}}""").forks)
    }

    @Test
    fun readsTheLiveStarsAndRejectsEntriesThatDoNotAddUp() {
        val live = LiveReports.parse(
            """{"reports":{},"ratings":{
               "a/port":[3,12,0,0,0,3,0],
               "bad/x":[2,9,1,1,0,0,0],
               "short":[1,5,1]}}""",
        )
        assertEquals(Rating(n = 3, avg = 4.0, hist = listOf(0, 0, 0, 3, 0)), live.ratingOf("a/port"))
        assertNull(live.ratingOf("bad/x"))
        assertNull(live.ratingOf("short"))
        assertNull(live.ratingOf("none"))
        assertNull(LiveReports.parse("""{"reports":{}}""").ratingOf("a/port"))
    }

    @Test
    fun withVoteAddsChangesAndRemovesTheVote() {
        val live = LiveReports.parse("""{"reports":{},"ratings":{"a/port":[3,12,0,0,0,3,0]}}""")
        assertEquals(Rating(4, 4.25, listOf(0, 0, 0, 3, 1)), live.withVote("a/port", 0, 5).ratingOf("a/port"))
        val changed = live.withVote("a/port", 4, 5)
        assertEquals(listOf(3, 13, 0, 0, 0, 2, 1), changed.ratings?.get("a/port"))
        val removed = changed.withVote("a/port", 5, 0)
        assertEquals(listOf(2, 8, 0, 0, 0, 2, 0), removed.ratings?.get("a/port"))
        // The last vote gone: the fork no longer appears, so it keeps the catalog's (none).
        assertNull(LiveReports.parse("""{"reports":{},"ratings":{"a/port":[1,5,0,0,0,0,1]}}""")
            .withVote("a/port", 5, 0).ratingOf("a/port"))
    }
}
