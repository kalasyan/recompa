package io.github.kalasyan.recompa.core.epic

/**
 * What Recompa knows of Epic's games for ports whose catalog entry doesn't say (`epic`, which always
 * wins). Only ports that take the game's data from any store: one tied to a store's exact build
 * stays a match by title, for the player to check.
 */
object EpicIds {
    /** Epic's app name by port id. */
    val GAMES: Map<String, String> = mapOf(
        "fallout1-ce" to "f8ef168f3522419caad27d82878e0329",
        "fallout2-ce" to "74034e8449f2470d9f45115f3a49f9aa",
        "opennevada" to "5daeb974a22a435988892319b3a4f476",
        "sonic-mania" to "818447bb519b46d48d365d5753362796",
    )

    /** Ports that say they don't take Epic's files, though Epic has a game called the same. */
    val NOT_EPIC: Set<String> = setOf(
        "barony", // an archive made on a PC from the Steam or GOG version
        "pridroid", // GOG's Linux version only
        "thor-raider-4-6", // one exact Steam build
    )
}
