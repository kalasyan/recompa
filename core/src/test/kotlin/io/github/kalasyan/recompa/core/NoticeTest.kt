package io.github.kalasyan.recompa.core

import io.github.kalasyan.recompa.core.notice.Notice
import io.github.kalasyan.recompa.core.notice.Notices
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NoticeTest {
    private val now = Instant.parse("2026-11-14T12:00:00Z")

    private fun notice(
        min: String? = null,
        max: String? = null,
        expires: String? = "2026-12-31T00:00:00Z",
    ) = Notice(id = "n1", message = "Hello", minVersion = min, maxVersion = max, expiresAt = expires)

    @Test
    fun anEmptyOrMissingFileIsNoNotice() {
        assertNull(Notices.parse(null))
        assertNull(Notices.parse(""))
        assertNull(Notices.parse("   \n "))
        assertNull(Notices.parse("{}"))
        assertNull(Notices.parse("""{"id": "n1"}"""))
        assertNull(Notices.parse("""{"message": "No id"}"""))
        assertNull(Notices.parse("not json"))
    }

    @Test
    fun parsesEveryField() {
        val body = """
            {"id": " maintenance ", "title": "Mantenimiento", "message": "Back soon",
             "message_es": "Volvemos pronto", "url": "https://recompa.app/status",
             "level": "warning", "min_version": "0.4.0", "max_version": "v0.6.0",
             "expires_at": "2026-12-01T00:00:00Z", "extra": 1}
        """
        val parsed = assertNotNull(Notices.parse(body))
        assertEquals("maintenance", parsed.id)
        assertEquals("Mantenimiento", parsed.title)
        assertEquals("Back soon", parsed.message)
        assertEquals("Volvemos pronto", parsed.messageEs)
        assertEquals("https://recompa.app/status", parsed.url)
        assertEquals(Notices.WARNING, parsed.level)
        assertEquals("0.4.0", parsed.minVersion)
        assertEquals("0.6.0", parsed.maxVersion)
        assertEquals("2026-12-01T00:00:00Z", parsed.expiresAt)
    }

    @Test
    fun defaultsTheLevelToInfoAndDropsAnUnsafeLink() {
        val parsed = assertNotNull(Notices.parse("""{"id": "n1", "message": "Hi", "url": "http://x/y"}"""))
        assertEquals(Notices.INFO, parsed.level)
        assertNull(parsed.url)
        val unknown = assertNotNull(Notices.parse("""{"id": "n1", "message": "Hi", "level": "loud"}"""))
        assertEquals(Notices.INFO, unknown.level)
    }

    @Test
    fun onlyShowsWithinTheVersionBounds() {
        val bounded = notice(min = "0.4.0", max = "0.6.0")
        assertFalse(Notices.appliesTo(bounded, "0.3.9"))
        assertTrue(Notices.appliesTo(bounded, "0.4.0"))
        assertTrue(Notices.appliesTo(bounded, "0.5.2"))
        assertTrue(Notices.appliesTo(bounded, "0.6.0"))
        assertFalse(Notices.appliesTo(bounded, "0.6.1"))
        assertTrue(Notices.appliesTo(notice(), "0.1.0"))
        assertTrue(Notices.appliesTo(notice(min = "0.10.0"), "0.9.9").not())
        assertTrue(Notices.appliesTo(notice(min = "0.10.0"), "0.10.0"))
        assertTrue(Notices.appliesTo(bounded, "0.5.0-nightly.123"))
        assertTrue(Notices.appliesTo(notice(min = "0.5.0", max = "0.5.0"), "0.5.0-rc1"))
    }

    @Test
    fun expires() {
        assertFalse(Notices.isExpired(notice(expires = "2026-11-14T12:00:01Z"), now))
        assertTrue(Notices.isExpired(notice(expires = "2026-11-14T12:00:00Z"), now))
        assertTrue(Notices.isExpired(notice(expires = "2026-11-14T11:59:59Z"), now))
        assertFalse(Notices.isExpired(notice(expires = null), now))
        val broken = assertNotNull(Notices.parse("""{"id": "n1", "message": "Hi", "expires_at": "soon"}"""))
        assertNull(broken.expiresAt)
        assertFalse(Notices.isExpired(broken, now))
    }

    @Test
    fun showsOnlyOnceAndOnlyWhenItApplies() {
        val due = notice(min = "0.4.0", max = "0.6.0")
        assertTrue(Notices.shouldShow(due, "0.5.0", now, emptySet()))
        assertFalse(Notices.shouldShow(due, "0.5.0", now, setOf("n1")))
        assertFalse(Notices.shouldShow(due, "0.7.0", now, emptySet()))
        assertFalse(Notices.shouldShow(notice(expires = "2026-01-01T00:00:00Z"), "0.5.0", now, emptySet()))
        assertFalse(Notices.shouldShow(null, "0.5.0", now, emptySet()))
    }

    @Test
    fun keepsTheSpanishMessageWhenThereIsOne() {
        val parsed = assertNotNull(Notices.parse(
            """{"id": "n1", "message": "Hello", "message_es": "Hola"}"""))
        assertEquals("Hola", parsed.message("es"))
        assertEquals("Hola", parsed.message("ES"))
        assertEquals("Hello", parsed.message("en"))
        assertEquals("Hello", parsed.message("de"))
        val onlyEnglish = assertNotNull(Notices.parse("""{"id": "n1", "message": "Hello"}"""))
        assertEquals("Hello", onlyEnglish.message("es"))
    }

    @Test
    fun encodesAndParsesBack() {
        val original = notice(min = "0.4.0")
        val copy = assertNotNull(Notices.parse(Notices.encode(original)))
        assertEquals(original, copy)
    }
}
