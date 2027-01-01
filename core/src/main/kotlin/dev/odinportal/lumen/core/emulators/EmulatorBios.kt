package dev.odinportal.lumen.core.emulators

import dev.odinportal.lumen.core.library.Emulation
import dev.odinportal.lumen.core.library.FolderEntry
import dev.odinportal.lumen.core.retro.EmulatorFiles
import dev.odinportal.lumen.core.retro.EmulatorProfile
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipInputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** LumenDo: files a console's emulator can't do without, or does better with. Any one of [names] will do. */
class BiosFile(
    /** The system in [Emulation] it is for. */
    val system: String,
    val label: String,
    /** Its folder in BIOS. */
    val folder: String,
    /** What to look for, for the player to read. */
    val what: String,
    val names: Regex,
    val required: Boolean,
    /** The core itself looks for [folder] in the folder it is given. */
    val inCoresOwnFolder: Boolean = false,
    /** Its names say what it is by themselves: loose in BIOS it counts too. */
    val looseToo: Boolean = true,
)

data class BiosState(val file: BiosFile, val found: Boolean)

/** LumenDo: what BIOS holds for Eden that it doesn't have yet. */
enum class BiosGift { KEYS, FIRMWARE }

/**
 * LumenDo (user, 2027-01-01): BIOS has a folder per system, as ROMS does. What is missing is only ever said: nothing here is
 * downloaded, the files are the player's own. RetroArch is pointed at the system's folder as its game starts; Eden, which
 * reads only its own folder, is given a copy. A file loose in BIOS still counts. Names as in libretro's core info files and
 * in Eden's code, checked on 2027-01-01.
 */
class EmulatorBios(
    /** The BIOS folder, as a location; null when it isn't chosen. */
    private val bios: suspend () -> String?,
    private val list: suspend (String) -> List<FolderEntry>?,
    private val make: suspend (String, String) -> String?,
    private val open: suspend (String) -> InputStream?,
    private val files: EmulatorFiles,
    /** Eden's firmware files, each name to its size; null before Eden was first opened, or when it can't be read. */
    private val firmware: suspend () -> Map<String, Long>?,
    /** A folder of Lumen's own for one file at a time. */
    private val scratch: () -> File,
) {
    /** What is there of [FILES]; null when BIOS can't be read. */
    suspend fun scan(): List<BiosState>? {
        val top = bios()?.let { list(it) } ?: return null
        val inside = FILES.map { it.folder }.distinct().associateWith { folder -> folderIn(top, folder)?.let { list(it.location) }.orEmpty() }
        return FILES.map { file -> BiosState(file, (inside.getValue(file.folder) + if (file.looseToo) top else emptyList()).any { !it.isDirectory && file.names.matches(it.name) }) }
    }

    /** Makes the folders that aren't there. */
    suspend fun makeFolders() {
        val root = bios() ?: return
        val top = list(root) ?: return
        FILES.map { it.folder }.distinct().filter { folderIn(top, it) == null }.forEach { make(root, it) }
    }

    /**
     * The folder RetroArch should look in for a game of [system], as a path: its own in BIOS once something is in it, else
     * BIOS itself. Null without a BIOS folder.
     */
    suspend fun folderFor(system: String): String? {
        val root = bios() ?: return null
        val path = EmulatorSettings.pathOf(root) ?: return null
        if (FILES.any { it.system == system && it.inCoresOwnFolder }) return path
        val names = setOf(system) + FILES.filter { it.system == system }.map { it.folder } + Emulation.system(system)?.folders.orEmpty()
        val own = list(root).orEmpty().firstOrNull { it.isDirectory && it.name.lowercase() in names } ?: return path
        return if (list(own.location).isNullOrEmpty()) path else EmulatorSettings.pathOf(own.location) ?: path
    }

    /** Whether [folder], a path, is BIOS or in it. */
    suspend fun isInBios(folder: String): Boolean {
        val path = bios()?.let(EmulatorSettings::pathOf) ?: return false
        return folder.equals(path, ignoreCase = true) || folder.startsWith("$path/", ignoreCase = true)
    }

    /** Whether BIOS has something for Eden: worth opening it once for. */
    suspend fun hasForEden(): Boolean = switchFiles().any { KEYS.matches(it.name) }

    suspend fun edenWasOpened(): Boolean = firmware() != null

    /** What can be copied to Eden now. What it has stays as it is: keys and firmware go together, and it may have newer ones. */
    suspend fun gifts(): List<BiosGift> {
        val there = firmware() ?: return emptyList()
        val from = switchFiles()
        return listOfNotNull(
            BiosGift.KEYS.takeIf { from.any { KEYS.matches(it.name) } && files.read(listOf("$EDEN/keys/$PROD_KEYS")).let { it != null && it.single() == null } },
            BiosGift.FIRMWARE.takeIf { (there.isEmpty() || unfinished().exists()) && from.any { NCA.matches(it.name) || ZIP.matches(it.name) } },
        )
    }

    /** Copies [gift] to Eden; true once it is whole there. */
    suspend fun give(gift: BiosGift): Boolean = try {
        withContext(Dispatchers.IO) { if (gift == BiosGift.KEYS) giveKeys() else giveFirmware() }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: IOException) {
        false
    }

    private suspend fun giveKeys(): Boolean {
        val texts = switchFiles().filter { KEYS.matches(it.name) || it.name.equals(TITLE_KEYS, ignoreCase = true) }.mapNotNull { entry ->
            open(entry.location)?.use { it.readNBytes(MAX_KEYS) }?.takeIf { it.isNotEmpty() }?.let { "$EDEN/keys/${entry.name.lowercase()}" to it }
        }
        if (texts.none { it.first.endsWith("/$PROD_KEYS") }) return false
        files.write(texts)
        val now = files.read(texts.map { it.first }) ?: return false
        return texts.indices.all { texts[it].second.contentEquals(now[it]) }
    }

    private suspend fun giveFirmware(): Boolean {
        val from = switchFiles()
        val folder = scratch()
        folder.mkdirs()
        // left there when it doesn't finish: half a firmware is taken up again
        unfinished().createNewFile()
        var copied = 0
        suspend fun one(name: String, input: InputStream): Boolean {
            val file = File(folder, name)
            try {
                file.outputStream().use { output -> copyAtMost(input, output) }
                if (firmware()?.get(name) != file.length()) {
                    // root goes on with a large one after its answer is no longer waited for
                    if (!files.copy(listOf(file.path to "$FIRMWARE/$name"))) repeat(SLOW_COPY_CHECKS) { if (firmware()?.get(name) != file.length()) delay(1_000) }
                    if (firmware()?.get(name) != file.length()) return false
                }
                copied++
                return true
            } finally {
                file.delete()
            }
        }
        val loose = from.filter { NCA.matches(it.name) }
        if (loose.isNotEmpty()) {
            for (entry in loose) if (open(entry.location)?.use { one(entry.name, it) } != true) return false
        } else {
            val zip = from.filter { ZIP.matches(it.name) }.let { zips -> zips.firstOrNull { "firmware" in it.name.lowercase() } ?: zips.firstOrNull() } ?: return false
            ZipInputStream(open(zip.location)?.buffered() ?: return false).use { input ->
                while (true) {
                    val name = (input.nextEntry ?: break).name.substringAfterLast('/')
                    if (NCA.matches(name) && !one(name, input)) return false
                }
            }
        }
        unfinished().delete()
        return copied > 0
    }

    private suspend fun copyAtMost(input: InputStream, output: java.io.OutputStream) {
        val buffer = ByteArray(256 * 1024)
        var total = 0L
        while (true) {
            kotlin.coroutines.coroutineContext.ensureActive()
            val n = input.read(buffer)
            if (n < 0) return
            total += n
            if (total > MAX_NCA) throw IOException("Too large")
            output.write(buffer, 0, n)
        }
    }

    private fun unfinished() = File(scratch(), "firmware.unfinished")

    /** What BIOS/switch holds, also in a folder of its own inside (`switch/firmware`, `switch/keys`). */
    private suspend fun switchFiles(): List<FolderEntry> {
        val top = bios()?.let { list(it) } ?: return emptyList()
        val own = folderIn(top, "switch")?.let { list(it.location) }.orEmpty()
        return (own + own.filter { it.isDirectory }.flatMap { list(it.location).orEmpty() } + top.filter { KEYS.matches(it.name) }).filter { !it.isDirectory }.distinctBy { it.name }
    }

    private fun folderIn(top: List<FolderEntry>, name: String) = top.firstOrNull { it.isDirectory && it.name.equals(name, ignoreCase = true) }

    companion object {
        private val EDEN = EmulatorProfile.appFolder("dev.eden.eden_emulator")
        private val FIRMWARE = "$EDEN/nand/system/Contents/registered"
        private const val PROD_KEYS = "prod.keys"
        private const val TITLE_KEYS = "title.keys"
        private const val MAX_KEYS = 4 * 1024 * 1024
        private const val MAX_NCA = 2L * 1024 * 1024 * 1024
        private const val SLOW_COPY_CHECKS = 30

        private fun named(vararg names: String) = Regex(names.joinToString("|") { Regex.escape(it) }, RegexOption.IGNORE_CASE)
        private val KEYS = named(PROD_KEYS)

        /** The only names Eden reads there: 32 digits. */
        private val NCA = Regex("[0-9a-f]{32}(\\.cnmt)?\\.nca", RegexOption.IGNORE_CASE)
        private val ZIP = Regex(".+\\.zip", RegexOption.IGNORE_CASE)

        val FILES: List<BiosFile> = listOf(
            BiosFile("ps2", "PlayStation 2", "ps2", "A BIOS file (.bin)", Regex(".+\\.(bin|rom0)", RegexOption.IGNORE_CASE), required = true, looseToo = false),
            BiosFile("psx", "PlayStation", "psx", "scph5501.bin, scph5500.bin or scph5502.bin", named("scph5501.bin", "scph5500.bin", "scph5502.bin", "psxonpsp660.bin", "ps1_rom.bin"), required = true),
            BiosFile("switch", "Nintendo Switch keys", "switch", PROD_KEYS, KEYS, required = true),
            BiosFile("switch", "Nintendo Switch firmware", "switch", "The firmware's .nca files, or their .zip", Regex("${NCA.pattern}|${ZIP.pattern}", RegexOption.IGNORE_CASE), required = false, looseToo = false),
            BiosFile("segacd", "Sega CD", "segacd", "bios_CD_U.bin, bios_CD_E.bin and bios_CD_J.bin", named("bios_CD_U.bin", "bios_CD_E.bin", "bios_CD_J.bin"), required = true),
            BiosFile("dreamcast", "Dreamcast", "dc", "dc_boot.bin", named("dc_boot.bin"), required = false, inCoresOwnFolder = true),
            BiosFile("pcengine", "PC Engine CD", "pcengine", "syscard3.pce", named("syscard3.pce"), required = false),
            BiosFile("arcade", "Neo Geo", "fbneo", "neogeo.zip", named("neogeo.zip"), required = false, inCoresOwnFolder = true),
            BiosFile("nds", "Nintendo DS", "nds", "bios7.bin, bios9.bin and firmware.bin", named("bios7.bin", "bios9.bin", "firmware.bin"), required = false),
            BiosFile("gba", "Game Boy Advance", "gba", "gba_bios.bin", named("gba_bios.bin"), required = false),
            BiosFile("nes", "Famicom Disk System", "nes", "disksys.rom", named("disksys.rom"), required = false),
        )
    }
}
