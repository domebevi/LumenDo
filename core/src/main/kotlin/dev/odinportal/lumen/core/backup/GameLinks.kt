package dev.odinportal.lumen.core.backup

import dev.odinportal.lumen.core.library.Emulation
import dev.odinportal.lumen.core.romm.RomMMatch

/**
 * LumenDo (user, 2027-01-01): which game of this device each game of a backup is. An app, a PC game or a stream keeps its id
 * on every device; a ROM's id holds where the file is (`rom:psx:1234-ABCD:ROMs/psx/Crash.chd`), and another card, another
 * folder or another file type changes it.
 */
object GameLinks {
    private class Rom(val id: String, val system: String, val path: String) {
        val file = path.substringAfterLast('/')
    }

    /** Whether [id] is a ROM's, which may be another one on another device. */
    fun isRom(id: String): Boolean = romOf(id) != null

    private fun romOf(id: String): Rom? {
        if (!id.startsWith(PREFIX)) return null
        val system = id.removePrefix(PREFIX).substringBefore(':')
        val document = id.removePrefix(PREFIX).substringAfter(':', "")
        if (system.isEmpty() || document.isEmpty()) return null
        val parts = document.substringAfter(':').split('/')
        // from the console's own folder on: what is above it is the device's
        val top = parts.dropLast(1).indexOfFirst { Emulation.systemForFolder(it)?.id == system }
        return Rom(id, system, parts.drop(top + 1).joinToString("/").lowercase())
    }

    /**
     * Each of [saved] that is on this device, with its id here. [device] is the ids of the games that are here now; [taken]
     * the ones another saved game already is. A ROM is found by its place in the console's folder, then by its file's name,
     * then by the name without type or tags; a name that fits more than one game on either side is left alone.
     */
    fun find(saved: Collection<String>, device: Set<String>, taken: Set<String> = emptySet()): Map<String, String> {
        val found = HashMap<String, String>()
        saved.forEach { if (it in device) found[it] = it }
        val used = found.values.toHashSet().apply { addAll(taken) }
        val savedRoms = saved.distinct().filter { it !in found }.mapNotNull(::romOf).groupBy { it.system }
        if (savedRoms.isEmpty()) return found
        val deviceRoms = device.filter { it !in used }.mapNotNull(::romOf).groupBy { it.system }
        for ((system, here) in savedRoms) {
            val there = deviceRoms[system] ?: continue
            for (key in KEYS) {
                val savedBy = here.filter { it.id !in found }.groupBy(key)
                val deviceBy = there.filter { it.id !in used }.groupBy(key)
                for ((name, games) in savedBy) {
                    val match = deviceBy[name]?.singleOrNull() ?: continue
                    if (name.isEmpty() || games.size != 1) continue
                    found[games[0].id] = match.id
                    used += match.id
                }
            }
        }
        return found
    }

    private const val PREFIX = "rom:"

    private val KEYS: List<(Rom) -> String> = listOf(
        { it.path },
        { it.file },
        { it.file.substringBeforeLast('.') },
        { rom -> RomMMatch.loose(rom.file).let { if (it.isEmpty()) "" else "$it#${RomMMatch.disc(rom.file)}" } },
    )
}
