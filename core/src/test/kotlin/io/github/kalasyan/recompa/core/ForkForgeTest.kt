package io.github.kalasyan.recompa.core

import io.github.kalasyan.recompa.core.catalog.Fork
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ForkForgeTest {
    private val github = Fork(repo = "someone/zelda", assetPattern = ".apk$")
    private val gitlab = Fork(repo = "gitlab.com/group/sub/zelda", repoUrl = "https://gitlab.com/group/sub/zelda",
        forge = "gitlab", assetPattern = ".apk$")
    private val forgejo = Fork(repo = "codeberg.org/someone/zelda", repoUrl = "https://codeberg.org/someone/zelda",
        forge = "forgejo", assetPattern = ".apk$")

    @Test
    fun `the repository page comes from repo_url outside GitHub`() {
        assertEquals("https://github.com/someone/zelda", github.webUrl)
        assertEquals("https://gitlab.com/group/sub/zelda", gitlab.webUrl)
        assertTrue(github.onGitHub)
        assertFalse(gitlab.onGitHub)
        assertEquals("zelda", gitlab.repoName)
        assertEquals("zelda", github.repoName)
    }

    @Test
    fun `a new issue is opened on each forge`() {
        assertEquals("https://github.com/someone/zelda/issues/new?title=Crash&body=a%20b", github.newIssueUrl("Crash", "a b"))
        assertEquals("https://codeberg.org/someone/zelda/issues/new?title=Crash&body=a%20b", forgejo.newIssueUrl("Crash", "a b"))
        assertEquals("https://gitlab.com/group/sub/zelda/-/issues/new?issue%5Btitle%5D=Crash&issue%5Bdescription%5D=a%20b",
            gitlab.newIssueUrl("Crash", "a b"))
        assertNull(Fork(repo = "x.example/a/b", repoUrl = "https://x.example/a/b", assetPattern = ".apk$").newIssueUrl("t", "b"))
    }
}
