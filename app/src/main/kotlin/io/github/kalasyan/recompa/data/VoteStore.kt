package io.github.kalasyan.recompa.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.security.SecureRandom
import java.util.Base64

/** This phone's vote on a version: the token the endpoint knows it by, its stars (0 none) and whether it is unsent. */
data class Vote(val token: String, val stars: Int, val pending: Boolean)

/** Where [VoteStore] keeps its entries; the app uses SharedPreferences, tests an in-memory map. */
interface VoteStorage {
    fun read(): Map<String, String>
    fun write(key: String, value: String?)
}

/**
 * The votes this phone sent, one entry per version (lowercase fork repository). Each has a random
 * token made here and kept here: it is **not** an identity, just the way that phone changes or
 * removes its own vote. A different token per version means votes on two versions can't be linked,
 * and the Worker only stores their SHA-256.
 *
 * Stars 0 with no vote means the phone only has the token; `pending` marks one not sent yet.
 */
class VoteStore internal constructor(private val storage: VoteStorage) {
    constructor(context: Context) : this(
        SharedPreferencesVotes(context.getSharedPreferences("votes", Context.MODE_PRIVATE)),
    )

    private val _votes = MutableStateFlow(read())
    val votes: StateFlow<Map<String, Vote>> = _votes.asStateFlow()

    /** The token for [repo], made and kept the first time it is needed. */
    fun tokenFor(repo: String): String {
        val key = repo.lowercase()
        _votes.value[key]?.let { return it.token }
        val token = VoteToken.new()
        write(key, Vote(token, stars = 0, pending = false))
        return token
    }

    /** The vote on [repo] (stars 0 removes it), kept until the endpoint takes it. */
    fun vote(repo: String, stars: Int) {
        val key = repo.lowercase()
        val token = _votes.value[key]?.token ?: VoteToken.new()
        write(key, Vote(token, stars.coerceIn(0, 5), pending = true))
    }

    /** The endpoint took the vote (or the removal): it is no longer pending. */
    fun markSent(repo: String) {
        val key = repo.lowercase()
        val vote = _votes.value[key] ?: return
        write(key, if (vote.stars == 0) null else vote.copy(pending = false))
    }

    /** The endpoint refused the vote: back to [previous] stars (0 or null, none), not pending. */
    fun markFailed(repo: String, previous: Int?) {
        val key = repo.lowercase()
        val token = _votes.value[key]?.token ?: return
        write(key, if (previous == null || previous == 0) null else Vote(token, previous, pending = false))
    }

    /** The votes the endpoint hasn't taken yet, to retry (at most a few per catalog load). */
    fun pending(): List<Pair<String, Vote>> = _votes.value.filterValues { it.pending }.toList()

    /** Forgets the tokens and votes of this phone (sent votes stay, but can't be changed any more). */
    fun forgetAll() {
        storage.read().keys.forEach { storage.write(it, null) }
        _votes.value = emptyMap()
    }

    private fun write(key: String, vote: Vote?) {
        storage.write(key, vote?.let { "${it.token}|${it.stars}|${it.pending}" })
        _votes.value = read()
    }

    private fun read(): Map<String, Vote> = storage.read().mapNotNull { (key, value) ->
        val parts = value.split('|')
        if (parts.size != 3) return@mapNotNull null
        val stars = parts[1].toIntOrNull()?.coerceIn(0, 5) ?: return@mapNotNull null
        key to Vote(parts[0], stars, parts[2].toBooleanStrictOrNull() ?: false)
    }.toMap()
}

private class SharedPreferencesVotes(private val prefs: android.content.SharedPreferences) : VoteStorage {
    override fun read(): Map<String, String> =
        prefs.all.mapNotNull { (key, value) -> (value as? String)?.let { key to it } }.toMap()

    override fun write(key: String, value: String?) {
        prefs.edit().apply { if (value == null) remove(key) else putString(key, value) }.apply()
    }
}

/** 32 random bytes in base64url without padding (43 characters), as the endpoint expects. */
object VoteToken {
    fun new(random: SecureRandom = SecureRandom()): String {
        val bytes = ByteArray(32)
        random.nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }
}
