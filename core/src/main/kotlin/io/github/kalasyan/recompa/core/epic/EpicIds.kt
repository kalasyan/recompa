package io.github.kalasyan.recompa.core.epic

import io.github.kalasyan.recompa.core.catalog.Asset
import io.github.kalasyan.recompa.core.catalog.Port

/**
 * What Recompa knows of Epic's games for ports whose catalog entry doesn't say (`epic`, which always
 * wins). By port id or, for a game of a collection, "<port id>/<asset id>" ([key]).
 */
object EpicIds {
    /** Epic's app name, for ports that take the game's data from any store. */
    val GAMES: Map<String, String> = mapOf(
        "doukutsu-rs" to "1dea8a6ddb544842a58e4b5c8675ff58",
        "fallout1-ce" to "f8ef168f3522419caad27d82878e0329",
        "fallout2-ce" to "74034e8449f2470d9f45115f3a49f9aa",
        "sonic-mania" to "818447bb519b46d48d365d5753362796",
    )

    /** The same game, but nobody has said that the port takes Epic's build of it: offered, and said. */
    val UNTESTED: Map<String, String> = mapOf(
        "darkest-dungeon-porter" to "36cbf259e631478eaac6ea244e55a709",
        "dishonored-android" to "d2da64bd4c4e422da4b1a88041492a3a",
        "fallout-android/fo3-game" to "adeae8bbfc94427db57c7dfecce3f1d4",
        // Epic's exe (1.4.0.1338) only once patched on a PC.
        "fallout-android/fnv-game" to "5daeb974a22a435988892319b3a4f476",
        "opennevada" to "5daeb974a22a435988892319b3a4f476",
        "hiigara" to "dcfccf8d965a4f2281dddf9fead042de",
        "pc-decomp-bs1" to "bc2c95c6ff564a16b26644f1d3ac3c55",
        "pc-decomp-frstp" to "b2e00fc16632475782a7730d1bd7cb60",
        "pc-decomp-pr-2k17" to "52d88e9a6df248da913c8e99f1e4c526",
        "rottr-android" to "f7cc1c999ac146f39b356f53e3489514",
        "sottr-android" to "890d9cf396d04922a1559333df419fed",
    )

    /** Ports that say they don't take Epic's files, though Epic has a game called the same. */
    val NOT_EPIC: Set<String> = setOf(
        "barony", // an archive made on a PC from the Steam or GOG version
        "pridroid", // GOG's Linux version only
        "thor-raider-1-3", // one exact Steam build
        "thor-raider-4-6", // one exact Steam build
    )

    /** What a port's Epic game goes by: the port or, in a collection, the file of one of its games. */
    fun key(port: Port, asset: Asset?): String = if (port.isCollection && asset != null) "${port.id}/${asset.id}" else port.id

    private val ports: Set<String> = (GAMES.keys + UNTESTED.keys).mapTo(HashSet()) { it.substringBefore('/') }

    /** Whether some game of Epic's is known for [port]. */
    fun knows(port: Port): Boolean = port.id in ports
}
