package io.github.kalasyan.recompa.core

import io.github.kalasyan.recompa.core.net.DownloadHosts
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DownloadHostsTest {
    @Test
    fun readsTheHost() {
        assertEquals("github.com", DownloadHosts.host("https://github.com/a/b/releases/download/v1/x.apk"))
        assertEquals("files.recompa.app", DownloadHosts.host("https://files.recompa.app/recompa.apk"))
        assertNull(DownloadHosts.host("not a url"))
    }

    @Test
    fun recognisesGitHubsReleaseHosts() {
        assertTrue(DownloadHosts.isGitHub("https://github.com/a/b/releases/download/v1/x.apk"))
        assertTrue(DownloadHosts.isGitHub("https://www.github.com/a/b"))
        assertTrue(DownloadHosts.isGitHub("https://objects.githubusercontent.com/x?y=1"))
    }

    @Test
    fun otherHostsAreNotGitHub() {
        assertFalse(DownloadHosts.isGitHub("https://files.recompa.app/recompa.apk"))
        assertFalse(DownloadHosts.isGitHub("https://gitlab.com/a/b/-/releases/x.apk"))
        assertFalse(DownloadHosts.isGitHub("https://github.com.example/a/b"))
        assertFalse(DownloadHosts.isGitHub("not a url"))
    }
}
