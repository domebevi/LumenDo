package dev.odinportal.lumen.core.library

/**
 * The player's emulator choices: a default per system ([systems], system id to emulator) and an override per game
 * ([games], game id to emulator); an emulator is its [EmulatorLaunch.id] (a package, `package/core` for a RetroArch core).
 * Neither is there by default: the first installed emulator plays it. [runners] is a PC game's runner (game id to runner
 * package, [PcRunners]): Play starts its shortcut in that runner without asking. LumenDo: no player-added emulators.
 */
data class EmulatorChoices(
    val systems: Map<String, String> = emptyMap(),
    val games: Map<String, String> = emptyMap(),
    val runners: Map<String, String> = emptyMap(),
) {
    /** [packageName] null: Play asks where again. */
    fun withRunner(gameId: String, packageName: String?): EmulatorChoices =
        copy(runners = if (packageName == null) runners - gameId else runners + (gameId to packageName))

    /** [packageName] null: back to the first installed. */
    fun withSystem(systemId: String, packageName: String?): EmulatorChoices =
        copy(systems = if (packageName == null) systems - systemId else systems + (systemId to packageName))

    /** [packageName] null: back to the system's default. */
    fun withGame(gameId: String, packageName: String?): EmulatorChoices =
        copy(games = if (packageName == null) games - gameId else games + (gameId to packageName))

    /** [packageName] the default for every game of [systemId], [gameId]'s own pick dropped so it follows the default. */
    fun withSystemFromGame(gameId: String, systemId: String, packageName: String): EmulatorChoices =
        withSystem(systemId, packageName).withGame(gameId, null)

    companion object {
        /** A map as preference strings, `key=package` (an emulator id has no `=`; a key may). */
        fun encode(map: Map<String, String>): Set<String> = map.map { (key, pkg) -> "$key=$pkg" }.toSet()

        fun decode(entries: Set<String>?): Map<String, String> = entries.orEmpty().mapNotNull { entry ->
            val split = entry.lastIndexOf('=')
            if (split <= 0 || split == entry.lastIndex) null else entry.substring(0, split) to entry.substring(split + 1)
        }.toMap()
    }
}
