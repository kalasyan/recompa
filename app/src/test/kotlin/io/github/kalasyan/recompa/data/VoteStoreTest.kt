package io.github.kalasyan.recompa.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoteStoreTest {
    private class MemoryStorage : VoteStorage {
        val entries = mutableMapOf<String, String>()
        override fun read(): Map<String, String> = entries.toMap()
        override fun write(key: String, value: String?) {
            if (value == null) entries.remove(key) else entries[key] = value
        }
    }

    @Test
    fun theTokenIs43Base64UrlCharactersAndStaysForThatFork() {
        val store = VoteStore(MemoryStorage())
        val token = store.tokenFor("A/Port")
        assertEquals(43, token.length)
        assertTrue(token.matches(Regex("[A-Za-z0-9_-]{43}")))
        assertEquals(token, store.tokenFor("a/port"))
        assertNotEquals(token, store.tokenFor("b/other"))
    }

    @Test
    fun aVoteIsPendingUntilSentAndRemovingItForgetsTheFork() {
        val store = VoteStore(MemoryStorage())
        store.vote("a/port", 4)
        assertEquals(Vote(store.tokenFor("a/port"), 4, pending = true), store.votes.value["a/port"])
        assertEquals(1, store.pending().size)
        store.markSent("a/port")
        assertEquals(Vote(store.tokenFor("a/port"), 4, pending = false), store.votes.value["a/port"])
        assertTrue(store.pending().isEmpty())
        store.vote("a/port", 0)
        store.markSent("a/port")
        assertNull(store.votes.value["a/port"])
    }

    @Test
    fun aRejectedVoteGoesBackToThePreviousOneOrAway() {
        val storage = MemoryStorage()
        val store = VoteStore(storage)
        store.vote("a/port", 5)
        store.markFailed("a/port", 4)
        assertEquals(Vote(store.tokenFor("a/port"), 4, pending = false), store.votes.value["a/port"])
        store.vote("b/port", 5)
        store.markFailed("b/port", null)
        assertNull(store.votes.value["b/port"])
    }
}
