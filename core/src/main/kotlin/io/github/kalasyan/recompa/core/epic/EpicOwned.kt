package io.github.kalasyan.recompa.core.epic

import io.github.kalasyan.recompa.core.sources.GameNativeLayout
import java.util.Locale

/**
 * The games of an Epic library, ready to look up: their names are made comparable once, not once per
 * port (the catalog has over a thousand and a library may have as many).
 */
class EpicOwned(val all: List<EpicGame>) {
    /** Without the DLC, by title, each with its comparable title. */
    val games: List<Pair<EpicGame, String>> = all.filter { !it.dlc }.map { it to GameNativeLayout.normalize(it.title) }.sortedBy { it.second }

    private val byApp = HashMap<String, EpicGame>()
    private val byTitle = HashMap<String, EpicGame>()

    init {
        for (game in all) if (!game.dlc) {
            byApp.putIfAbsent(game.appName.lowercase(Locale.ROOT), game)
        }
        for ((game, title) in games) if (title.isNotEmpty()) byTitle.putIfAbsent(title, game)
    }

    fun app(appName: String): EpicGame? = byApp[appName.lowercase(Locale.ROOT)]

    fun titled(name: String): EpicGame? = byTitle[GameNativeLayout.normalize(name)]
}
