package dev.odinportal.lumen.core.saves

import dev.odinportal.lumen.core.library.Emulation
import dev.odinportal.lumen.core.library.GameEntry

/**
 * LumenDo (user, 2027-01-01): Peanuts Native's saves folder (its Settings > Library > Add folder > Saves): a folder per game
 * named its title ID, its device save and its other users' beside it. What else is there are Peanuts' working files and are
 * never synced. A save it was stopped halfway through writing (its `.pend` and `.restore-set` marks) is neither read nor
 * written until the game's next start, when Peanuts finishes it.
 */
class PeanutsSaves(private val folder: SavesFolder) : SavesFolder {
    private var files: List<SaveBundle.SaveFile>? = null

    private suspend fun all() = files ?: folder.list().also { files = it }

    private suspend fun halfway(path: String): Boolean {
        val id = path.take(ID_LENGTH)
        return all().any { '/' !in it.path && it.path.startsWith(id, ignoreCase = true) && MARKS.any(it.path::endsWith) }
    }

    override suspend fun list(): List<SaveBundle.SaveFile> {
        val halfway = all().filter { '/' !in it.path && MARKS.any(it.path::endsWith) }.map { it.path.take(ID_LENGTH).uppercase() }.toSet()
        return all().filter { isSave(it.path) && it.path.take(ID_LENGTH).uppercase() !in halfway }
    }

    override suspend fun read(path: String): ByteArray? = if (isSave(path) && !halfway(path)) folder.read(path) else null

    override suspend fun write(path: String, bytes: ByteArray): Boolean = isSave(path) && !halfway(path) && folder.write(path, bytes)

    companion object {
        /** A Switch game's save: its folders inside it are its own. */
        const val MAX_DEPTH = 16
        private const val ID_LENGTH = 16
        private val SAVE = Regex("[0-9A-Fa-f]{16}(_device|_user_[0-9a-f]{32})?/.+")
        private val MARKS = listOf(".pend1", ".pend2", ".restore-set")

        private fun isSave(path: String) = SAVE.matches(path)

        /** Whether [game] plays in Peanuts alone: the other Switch games are Eden's, whose saves don't sync (user, 2027-01-01). */
        fun plays(game: GameEntry): Boolean =
            Emulation.fileNameOf(game.launchExtras[Emulation.EXTRA_DOCUMENT_ID].orEmpty()).orEmpty().substringAfterLast('.').lowercase() in setOf("nup", "nutshell")
    }
}
