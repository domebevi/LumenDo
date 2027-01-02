package dev.odinportal.lumen.core.emulators

import android.net.Uri
import dev.odinportal.lumen.core.library.Emulation
import dev.odinportal.lumen.core.library.EmulatorLaunch
import dev.odinportal.lumen.core.retro.ConfigText
import dev.odinportal.lumen.core.retro.EmulatorProfile
import dev.odinportal.lumen.core.saves.SaveBundle
import dev.odinportal.lumen.core.saves.SavesFolder
import dev.odinportal.lumen.privileged.LeftoverEnd
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** How RetroArch's saves are kept, and what setting them by platform came to. */
sealed interface SavesByPlatform {
    data object On : SavesByPlatform

    /** By core, as RetroArch does on its own, or all together. */
    data object Off : SavesByPlatform

    /** Its saves or save states aren't in SYSTEMS, where Lumen can copy them. */
    data object NotInSystems : SavesByPlatform

    /** Just set, with [copied] files (the old ones stay); [left]: how many were no game's that Lumen could tell. */
    data class Set(val copied: Int, val left: Int) : SavesByPlatform

    data class Failed(val edit: EmulatorEdit) : SavesByPlatform
}

/**
 * LumenDo (user, 2027-01-01): RetroArch's saves and save states in a folder per platform, named as the games' own
 * (`saves/snes/Game.srm`), not per core (`saves/Snes9x/Game.srm`): another core then finds the same save. RetroArch never
 * moves old ones, so they are copied first and only then is it set; nothing is deleted or written over. Always so, with no
 * option (user, 2027-01-02): set from the Emulators page, or before a game starts.
 */
class RetroArchSaves(
    private val editor: EmulatorFileEditor,
    private val endLeftover: suspend (String) -> LeftoverEnd,
    /** The SYSTEMS folder, as a location. */
    private val systems: suspend () -> String?,
    private val folderAt: (Uri) -> SavesFolder,
    /** The games' document ids (`primary:ROMS/snes/Game.sfc`). */
    private val games: suspend () -> List<String>,
) {
    /** The page and a game's start may both ask for it. */
    private val oneAtATime = Mutex()

    suspend fun state(packageName: String): SavesByPlatform {
        val cfg = read(packageName) ?: return SavesByPlatform.Failed(EmulatorEdit.NOT_SET_UP)
        return when {
            isSet(cfg) -> SavesByPlatform.On
            folders(cfg) == null -> SavesByPlatform.NotInSystems
            else -> SavesByPlatform.Off
        }
    }

    suspend fun set(packageName: String): SavesByPlatform = withContext(NonCancellable) { oneAtATime.withLock { copyAndSet(packageName) } }

    private suspend fun copyAndSet(packageName: String): SavesByPlatform {
        val cfg = read(packageName) ?: return SavesByPlatform.Failed(EmulatorEdit.NOT_SET_UP)
        if (isSet(cfg)) return SavesByPlatform.On
        val folders = folders(cfg) ?: return SavesByPlatform.NotInSystems
        // whose each save is comes from the games: without them all would stay behind
        val games = games().ifEmpty { return SavesByPlatform.Failed(EmulatorEdit.NOT_SET_UP) }
        // a game being played would go on saving in the old place
        when (endLeftover(packageName)) {
            LeftoverEnd.ENDED -> Unit
            LeftoverEnd.OPEN -> return SavesByPlatform.Failed(EmulatorEdit.OPEN)
            LeftoverEnd.UNKNOWN -> return SavesByPlatform.Failed(EmulatorEdit.FAILED)
        }
        val owners = owners(games)
        var copied = 0
        var left = 0
        for (folder in folders) {
            val done = copy(folder, owners) ?: return SavesByPlatform.Failed(EmulatorEdit.FAILED)
            copied += done.copied
            left += done.left
        }
        val path = path(packageName)
        val edit = editor.edit(packageName, listOf(path)) { texts -> mapOf(path to ConfigText.set(texts[path].orEmpty(), null, WANTED, quoted = true)) }
        return if (edit == EmulatorEdit.DONE) SavesByPlatform.Set(copied, left) else SavesByPlatform.Failed(edit)
    }

    /** Copies each game's files to its platform's folder; null when one couldn't be. */
    private suspend fun copy(folder: SavesFolder, owners: Map<String, Set<String>>): SavesByPlatform.Set? {
        val files = try {
            folder.list()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // not there, or a card that was taken out
            return null
        }
        val there = files.map { it.path.lowercase() }.toMutableSet()
        val times = files.associate { it.path.lowercase() to it.modifiedMillis }
        var copied = 0
        var left = 0
        // where two cores have a save of the same game, the last one played goes
        for (file in files.sortedByDescending { it.modifiedMillis }) {
            val target = target(file.path, owners)
            if (target == null) {
                left++
                continue
            }
            // in its place already; a newer one that isn't is never put over the one there, only told about
            if (!there.add(target.lowercase())) {
                if (file.modifiedMillis > (times[target.lowercase()] ?: Long.MAX_VALUE)) left++
                continue
            }
            val bytes = folder.read(file.path) ?: return null
            // one at the limit may be only the start of a longer file
            if (bytes.size >= SaveBundle.MAX_BYTES) {
                left++
                continue
            }
            if (!folder.write(target, bytes) || folder.read(target)?.contentEquals(bytes) != true) return null
            copied++
        }
        return SavesByPlatform.Set(copied, left)
    }

    private suspend fun folders(cfg: String): List<SavesFolder>? {
        val tree = systems()?.let(Uri::parse) ?: return null
        if (STATES_BESIDE_GAMES.any { ConfigText.isOn(ConfigText.get(cfg, null, it)) }) return null
        val saves = RetroArchOptions.savesIn(cfg) ?: return null
        val states = RetroArchOptions.folderIn(cfg, "savestate_directory") ?: "${EmulatorProfile.INTERNAL}/RetroArch/states"
        val found = listOf(saves, states).distinct().map { path -> EmulatorSettings.folderInside(tree, path) ?: return null }
        return found.map(folderAt)
    }

    private suspend fun read(packageName: String): String? = editor.read(listOf(path(packageName)))?.single()?.let(::utf8)

    private fun path(packageName: String) = "${EmulatorProfile.appFolder(packageName)}/retroarch.cfg"

    companion object {
        private val WANTED = mapOf(
            "sort_savefiles_by_content_enable" to "true",
            "sort_savefiles_enable" to "false",
            "sort_savestates_by_content_enable" to "true",
            "sort_savestates_enable" to "false",
        )
        private val STATES_BESIDE_GAMES = listOf("savefiles_in_content_dir", "savestates_in_content_dir")

        internal fun isSet(cfg: String) = WANTED.all { (key, value) -> ConfigText.get(cfg, null, key) == value }

        /** Each game's name without its type, in lower case, to the folders it is in, RetroArch's names for its saves'. */
        internal fun owners(documentIds: List<String>): Map<String, Set<String>> = documentIds
            .mapNotNull { id ->
                val parts = id.substringAfter(':').split('/')
                if (parts.size < 2) null else parts.last().substringBeforeLast('.').lowercase() to parts[parts.size - 2]
            }
            .groupBy({ it.first }, { it.second })
            .mapValues { it.value.toSet() }

        /**
         * Where [path] (`Snes9x/Game.srm`, `Game.state1`) goes; itself when it is in its place, null for a file that is no
         * game's Lumen can tell. The longest name that fits is the game's: `Game.Two.srm` is `Game.Two`'s before it is `Game`'s.
         */
        internal fun target(path: String, owners: Map<String, Set<String>>): String? {
            val (folder, _) = owner(path, owners) ?: return null
            val parts = path.split('/')
            return if (parts.size == 2 && folder.equals(parts.first(), ignoreCase = true)) path else "$folder/${parts.last()}"
        }

        /** The game [path] belongs to: its games folder, and its file's name without the type in lower case. */
        internal fun owner(path: String, owners: Map<String, Set<String>>): Pair<String, String>? {
            val parts = path.split('/')
            if (parts.size > 2) return null
            val now = parts.first().takeIf { parts.size == 2 }
            var name = parts.last()
            while ('.' in name) {
                name = name.substringBeforeLast('.')
                val folders = owners[name.lowercase()] ?: continue
                // a game on two platforms: the one its core plays
                val folder = folders.firstOrNull { it.equals(now, ignoreCase = true) }
                    ?: folders.singleOrNull() ?: folders.filter { now != null && plays(now, it) }.singleOrNull()
                return folder?.let { it to name.lowercase() }
            }
            return null
        }

        /** Whether the folder [name] is a platform's or a core's that isn't [system]'s: its saves are of other games. */
        internal fun isOthers(name: String, system: String): Boolean {
            Emulation.systemForFolder(name)?.let { return it.id != system }
            val played = Emulation.systems.filter { s -> s.emulators.any { it is EmulatorLaunch.RetroArch && coreName(it) == name.lowercase() } }
            return played.isNotEmpty() && played.none { it.id == system }
        }

        private fun coreName(launch: EmulatorLaunch.RetroArch) = Emulation.emulatorName(launch.id).substringAfter("· ").lowercase()

        /** Whether the core RetroArch calls [core] is one Lumen knows for the platform whose games are in [folder]. */
        private fun plays(core: String, folder: String): Boolean = Emulation.systemForFolder(folder)?.emulators.orEmpty()
            .any { it is EmulatorLaunch.RetroArch && Emulation.emulatorName(it.id).substringAfter("· ").equals(core, ignoreCase = true) }
    }
}
