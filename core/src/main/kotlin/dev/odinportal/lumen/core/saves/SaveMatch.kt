package dev.odinportal.lumen.core.saves

import dev.odinportal.lumen.core.emulators.RetroArchSaves
import dev.odinportal.lumen.core.library.Emulation
import dev.odinportal.lumen.core.library.GameEntry

/**
 * LumenDo (user, 2027-01-01): whose the saves are that were there before the sync. Only what is certain: a file named as
 * the ROM (RetroArch, melonDS), or one under the code the game's disc carries (GameCube, Wii, PSP, PlayStation 2, Switch in Peanuts Native).
 */
class SaveMatch(
    /** Each game's files, by its id. */
    val files: Map<String, Set<String>>,
    /** Saves that are no one game's for sure. */
    val left: List<String>,
) {
    companion object {
        private val WITH_CODES = setOf("gc", "wii", "psp", "ps2", "switch")

        /** [games]: every platform's, as a name on two platforms says nothing by itself; [files] of [system]'s saves folder. */
        suspend fun of(system: String, games: List<GameEntry>, files: List<SaveBundle.SaveFile>, discOf: suspend (GameEntry) -> DiscId?): SaveMatch {
            val own = games.filter { it.launchExtras[Emulation.EXTRA_SYSTEM] == system }
            val found = mutableMapOf<String, Set<String>>()
            fun give(game: GameEntry, path: String) {
                found[game.id] = found[game.id].orEmpty() + path
            }
            val saves = files.map { it.path }.filter { isSave(system, it) }
            if (system in WITH_CODES) {
                if (saves.isEmpty()) return SaveMatch(emptyMap(), emptyList())
                val byCode = own.mapNotNull { game -> discOf(game)?.let { it to game } }.groupBy({ it.first.code }, { it })
                    // a game of two discs has one save: the first disc's
                    .mapNotNull { (code, discs) ->
                        val first = discs.minOf { it.first.disc }
                        discs.singleOrNull { it.first.disc == first }?.let { code to it.second }
                    }
                val left = saves.filter { path ->
                    val game = byCode.firstOrNull { (code, _) -> DiscId.owns(system, code, path) }?.second
                    if (game != null) give(game, path)
                    game == null
                }
                return SaveMatch(found, left)
            }
            val ids = games.mapNotNull { it.launchExtras[Emulation.EXTRA_DOCUMENT_ID] }
            val owners = RetroArchSaves.owners(ids)
            val byName = own.groupBy { nameOf(it) }
            val left = saves.filter { path ->
                val folder = path.substringBefore('/', "")
                val owner = RetroArchSaves.owner(path, owners)
                // another platform's file isn't left over, it just isn't for now
                if (folder.isNotEmpty() && RetroArchSaves.isOthers(folder, system)) return@filter false
                if (owner == null) return@filter true
                val game = (byName[owner] ?: return@filter false).singleOrNull() ?: return@filter true
                give(game, path)
                false
            }
            return SaveMatch(found, left)
        }

        /** A game's folder and its file's name without the type in lower case, as [RetroArchSaves.owners] has them. */
        private fun nameOf(game: GameEntry): Pair<String, String>? {
            val parts = game.launchExtras[Emulation.EXTRA_DOCUMENT_ID]?.substringAfter(':')?.split('/')?.takeIf { it.size >= 2 } ?: return null
            return parts[parts.size - 2] to parts.last().substringBeforeLast('.').lowercase()
        }

        /** Whether [path] is a game's save and not the console's own file (GameCube's SRAM, a memory card's index). */
        private fun isSave(system: String, path: String): Boolean = when (system) {
            "gc" -> '/' in path
            "wii" -> path.startsWith("0001000") && "/data/" in path
            "psp" -> '/' in path
            "ps2" -> !path.substringAfterLast('/').startsWith("_pcsx2_")
            else -> true
        }
    }
}
