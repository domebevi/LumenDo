package dev.odinportal.lumen.core.library

/**
 * LumenDo: a Switch game's updates and DLC, files of the same type as the game that no emulator starts: Eden closes at once
 * when given one (`GameHelper.getGame` finds nothing to boot), and by its title it looks like the game (Zelda and Mario
 * Kart, user, 2026-12-30). The emulator reads them from its own settings, so they aren't shown.
 */
internal object SwitchExtras {
    /** [files] without the updates and DLC; [id] is a file's document id, its path. */
    fun <T> removed(files: List<T>, id: (T) -> String): List<T> {
        val kinds = files.associateWith { kindOf(id(it)) }
        val games = files.filter { kinds[it] == Kind.GAME }.map { plain(nameOf(id(it))) }.filter { it.isNotEmpty() }
        return files.filter { file ->
            when (kinds.getValue(file)) {
                Kind.GAME -> true
                Kind.EXTRA -> false
                // the name alone may mean a game packed with its update: gone only when the game itself is there too
                Kind.MAYBE_EXTRA -> plain(nameOf(id(file))).let { title -> games.none(title::startsWith) }
            }
        }
    }

    private enum class Kind { GAME, EXTRA, MAYBE_EXTRA }

    private fun kindOf(id: String): Kind {
        val name = nameOf(id)
        // a native port's file is always a game, also one of a collection's, whose title ID ends in its number (001, 003)
        if (name.substringAfterLast('.').lowercase() in setOf("nup", "nutshell")) return Kind.GAME
        val titleIds = TITLE_ID.findAll(name).map { it.groupValues[1] }.toList()
        // a game's title ID ends in an even digit and 000; its update's in 800, its DLC's has the next digit up (odd)
        if (titleIds.isNotEmpty()) return if (titleIds.any(::isGame)) Kind.GAME else Kind.EXTRA
        // updates and DLC come as .nsp or .nsz; a cartridge's dump is always a game
        if (name.substringAfterLast('.').lowercase() !in setOf("nsp", "nsz")) return Kind.GAME
        val folder = id.substringBeforeLast('/', "").substringAfterLast('/')
        return if (MARK.containsMatchIn(name) || EXTRAS_FOLDER.matches(folder)) Kind.MAYBE_EXTRA else Kind.GAME
    }

    /** The game's title ID in [fileName] (not its update's or DLC's), upper case, or null. */
    fun gameTitleId(fileName: String): String? =
        TITLE_ID.findAll(fileName).map { it.groupValues[1] }.firstOrNull(::isGame)?.uppercase()

    private fun isGame(titleId: String) = titleId.endsWith("000") && titleId[titleId.length - 4].digitToInt(16) % 2 == 0

    private fun nameOf(id: String) = Emulation.fileNameOf(id).orEmpty()

    private fun plain(name: String) = Emulation.titleOf(name).lowercase().filter { it.isLetterOrDigit() }

    private val TITLE_ID = Regex("(?<![0-9A-Za-z])(01[0-9A-Fa-f]{14})(?![0-9A-Za-z])")
    private val MARK = Regex("""\[v[1-9]\d*]|(?<![a-z])(updates?|upd|dlcs?|v\d+\.\d+(\.\d+)*)(?![a-z])""", RegexOption.IGNORE_CASE)
    private val EXTRAS_FOLDER = Regex("updates?|dlcs?|updates? *(and|&|\\+|,)? *dlcs?", RegexOption.IGNORE_CASE)
}
