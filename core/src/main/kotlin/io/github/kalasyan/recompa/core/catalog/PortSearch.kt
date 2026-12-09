package io.github.kalasyan.recompa.core.catalog

import java.text.Normalizer

object PortSearch {
    /**
     * True when every word of [query] appears in the port's name, game or id (or the name of one
     * of a collection's games), ignoring case and accents, so "pokemon esmeralda" finds "Pokémon Esmeralda".
     */
    fun matches(port: Port, query: String): Boolean {
        val words = normalize(query).split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty()) return true
        val haystack = normalize("${port.name} ${port.game} ${port.id}")
        if (words.all { it in haystack }) return true
        // A collection is found by any one of its games (not by words spread over two of them).
        return port.games.any { game ->
            val named = normalize("${port.name} ${game.name}")
            words.all { it in named }
        }
    }

    private fun normalize(text: String): String =
        Normalizer.normalize(text, Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .lowercase()
            .replace(Regex("['’]"), "")
            .replace(Regex("[^a-z0-9]+"), " ")
}
