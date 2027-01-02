package dev.odinportal.lumen.core.library

import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import dev.odinportal.lumen.core.emulators.EmulatorHome

/**
 * How Lumen starts a game in an emulator: launch shapes from ES-DE's MIT-licensed `es_find_rules.xml` /
 * `es_systems.xml` (docs/INTEGRATIONS.md 3.8). [SAF] emulators get the ROM's document URI with a read grant; RetroArch
 * needs the file's path on storage and the core to use.
 */
sealed interface EmulatorLaunch {
    val packageName: String

    /**
     * What a choice names (Settings > Emulators, Play with…): the app's package, and for RetroArch `package/core` too
     * (LumenDo: a core per system). A choice that is only a package (saved before) still names its first core.
     */
    val id: String get() = packageName

    /** Whether the saved [choice] names this one: its [id], or its package alone. */
    fun isChoice(choice: String): Boolean = choice == id || choice == packageName

    /** The file types it opens, lower case without the dot; null: every type its system lists. */
    val extensions: Set<String>? get() = null

    /** Whether it opens [fileName] (null: a file not known, any). */
    fun opens(fileName: String?): Boolean {
        val types = extensions ?: return true
        val type = fileName?.substringAfterLast('.', "")?.lowercase()?.takeIf { it.isNotEmpty() } ?: return true
        return type in types
    }

    /** The [extensions] it opens only once it has made something of the file itself: another emulator comes first for them. */
    val lastFor: Set<String> get() = emptySet()

    /** RetroArch's `RetroActivityFuture` with `ROM`, `LIBRETRO` (the core) and `CONFIGFILE`. */
    data class RetroArch(override val packageName: String, val core: String) : EmulatorLaunch {
        override val id: String get() = "$packageName/$core"
    }

    /** An activity given the ROM as a SAF document URI: as the intent's data ([extra] null) or in a string extra. */
    data class Saf(
        override val packageName: String,
        val activity: String,
        val action: String = Intent.ACTION_VIEW,
        val extra: String? = null,
        val categories: List<String> = emptyList(),
        val clearTask: Boolean = false,
        override val extensions: Set<String>? = null,
    ) : EmulatorLaunch

    /** An activity given the ROM's path on storage in a string extra (Banana Native's frontend launch: `-e game <path>`). */
    data class Path(
        override val packageName: String,
        val activity: String,
        val extra: String,
        override val extensions: Set<String>? = null,
        override val lastFor: Set<String> = emptySet(),
    ) : EmulatorLaunch
}

/** A console the ROMs folder can hold: its ES-DE folder names, file types and the emulators that play it, best first. */
data class EmuSystem(
    val id: String,
    val name: String,
    val folders: Set<String>,
    val extensions: Set<String>,
    val emulators: List<EmulatorLaunch>,
    /** IGDB's platform slugs for it (`igdb.com/platforms/<slug>`): art is looked up only among games on them. */
    val igdbPlatforms: Set<String> = emptySet(),
)

object Emulation {
    private val RETROARCH_PACKAGES = listOf("com.retroarch.aarch64", "com.retroarch", "com.retroarch.ra32")
    private const val RETROARCH_ACTIVITY = "com.retroarch.browser.retroactivity.RetroActivityFuture"

    /** RetroArch with each of [cores], best first (LumenDo: the cores ES-DE lists most for the system), for each build. */
    private fun retroArch(vararg cores: String) = RETROARCH_PACKAGES.flatMap { pkg -> cores.map { EmulatorLaunch.RetroArch(pkg, it) } }

    /** The libretro cores' names for players (ES-DE's labels). */
    private val CORE_NAMES = mapOf(
        "fceumm" to "FCEUmm", "mesen" to "Mesen", "nestopia" to "Nestopia UE", "quicknes" to "QuickNES",
        "snes9x" to "Snes9x", "snes9x2010" to "Snes9x 2010", "bsnes" to "bsnes", "mesen-s" to "Mesen-S",
        "mupen64plus_next_gles3" to "Mupen64Plus-Next", "parallel_n64" to "ParaLLEl N64",
        "gambatte" to "Gambatte", "sameboy" to "SameBoy", "gearboy" to "Gearboy", "mgba" to "mGBA",
        "vbam" to "VBA-M", "vba_next" to "VBA Next", "gpsp" to "gpSP",
        "melondsds" to "melonDS DS", "melonds" to "melonDS", "desmume" to "DeSmuME",
        "citra" to "Citra", "dolphin" to "Dolphin",
        "swanstation" to "SwanStation", "pcsx_rearmed" to "PCSX ReARMed", "mednafen_psx_hw" to "Beetle PSX HW",
        "pcsx2" to "LRPS2", "ppsspp" to "PPSSPP",
        "genesis_plus_gx" to "Genesis Plus GX", "genesis_plus_gx_wide" to "Genesis Plus GX Wide", "picodrive" to "PicoDrive",
        "gearsystem" to "Gearsystem", "smsplus" to "SMS Plus GX", "flycast" to "Flycast",
        "mednafen_pce_fast" to "Beetle PCE FAST", "mednafen_pce" to "Beetle PCE", "stella" to "Stella", "stella2014" to "Stella 2014",
        "fbneo" to "FinalBurn Neo", "mame2003_plus" to "MAME 2003-Plus", "mamearcade" to "MAME",
        "mednafen_ngp" to "Beetle NeoPop", "race" to "RACE", "mednafen_wswan" to "Beetle Cygne",
    )

    private val PPSSPP = listOf("org.ppsspp.ppsspp", "org.ppsspp.ppssppgold").map { EmulatorLaunch.Saf(it, "org.ppsspp.ppsspp.PpssppActivity") }
    // Dolphin and DolphinCS (LumenDo: JoeysRetroHandhelds/DolphinCS, app id com.joeyos.dolphinemu, the same activities and
    // StartupHandler as Dolphin: the ROM's document URI from the clip data, else AutoStartFile), on ES-DE's DOLPHIN rule;
    // the MMJR forks on ES-DE's DOLPHIN-MMJR rules (MainActivity, VIEW)
    private const val DOLPHIN_PACKAGE = "org.dolphinemu.dolphinemu"
    private const val DOLPHIN_CS = "com.joeyos.dolphinemu"
    private const val DOLPHIN_MMJR = "org.mm.jr"
    private const val DOLPHIN_MMJR2 = "org.dolphinemu.mmjr"
    private val DOLPHIN = listOf(DOLPHIN_CS, DOLPHIN_PACKAGE).map {
        EmulatorLaunch.Saf(it, "org.dolphinemu.dolphinemu.ui.main.TvMainActivity", Intent.ACTION_MAIN, "AutoStartFile", listOf("android.intent.category.LEANBACK_LAUNCHER"))
    } + listOf(DOLPHIN_MMJR, DOLPHIN_MMJR2).map {
        EmulatorLaunch.Saf(it, "org.dolphinemu.dolphinemu.ui.main.MainActivity", Intent.ACTION_VIEW, "AutoStartFile")
    }
    private val DUCKSTATION = EmulatorLaunch.Saf("com.github.stenzek.duckstation", "com.github.stenzek.duckstation.EmulationActivity", Intent.ACTION_MAIN, "bootPath", clearTask = true)
    private val NETHERSX2 = EmulatorLaunch.Saf("xyz.aethersx2.android", "xyz.aethersx2.android.EmulationActivity", Intent.ACTION_MAIN, "bootPath", clearTask = true)

    // ARMSX2 and its nightly build (installed beside it as com.armsx2.nightly): `com.armsx2.Main` takes the disc's
    // document URI in the `path` extra, as ARMSX2's own home-screen shortcuts send it (HomeShortcuts.kt, extractLaunchUri)
    private const val ARMSX2 = "com.armsx2"
    private const val ARMSX2_NIGHTLY = "com.armsx2.nightly"
    private val ARMSX2_FAMILY = listOf(ARMSX2, ARMSX2_NIGHTLY).map {
        EmulatorLaunch.Saf(it, "com.armsx2.Main", Intent.ACTION_VIEW, "path", clearTask = true)
    }
    private val MELONDS = EmulatorLaunch.Saf("me.magnum.melonds", "me.magnum.melonds.ui.emulator.EmulatorActivity", "me.magnum.melonds.LAUNCH_ROM", "uri")
    private val FLYCAST = EmulatorLaunch.Saf("com.flycast.emulator", "com.flycast.emulator.MainActivity")
    private val AZAHAR = EmulatorLaunch.Saf("org.azahar_emu.azahar", "org.citra.citra_emu.activities.EmulationActivity")

    // Switch games as native ports (android/FRONTENDS.md, peanuts/docs/LAUNCHERS.md): the exported `<package>.Launch` alias
    // takes the `.nup` (or Peanuts' `.nutshell` entry) by its path in the extra `game`; Peanuts reads both, Banana only `.nup`
    private const val PEANUTS_NATIVE = "dev.nxnative.android.peanuts"
    private const val BANANA_NATIVE = "dev.bananative.android"
    private val PEANUTS = EmulatorLaunch.Path(PEANUTS_NATIVE, "$PEANUTS_NATIVE.Launch", "game", setOf("nup", "nutshell", "nsp"), lastFor = setOf("nsp"))
    private val BANANA = EmulatorLaunch.Path(BANANA_NATIVE, "$BANANA_NATIVE.Launch", "game", setOf("nup", "nsp"), lastFor = setOf("nsp"))

    // Eden, its legacy and nightly builds (ES-DE's EDEN and EDEN-NIGHTLY rules) and the Eden Duo fork (Eden's
    // docs/user/ThirdParty.md): the yuzu activity, given the game's document with the action ES-DE uses; they play dumps,
    // not the native ports' .nup
    private const val EDEN = "dev.eden.eden_emulator"
    private const val EDEN_LEGACY = "dev.legacy.eden_emulator"
    private const val EDEN_NIGHTLY = "dev.eden.eden_emulator.nightly"
    private const val EDEN_LEGACY_NIGHTLY = "dev.legacy.eden_emulator.nightly"
    private const val EDEN_DUO = "dev.igawa6.edenduo"
    private val SWITCH_DUMPS = setOf("nsp", "xci", "nsz", "xcz")
    private val EDEN_FAMILY = listOf(EDEN, EDEN_NIGHTLY, EDEN_LEGACY, EDEN_LEGACY_NIGHTLY, EDEN_DUO).map {
        EmulatorLaunch.Saf(it, "org.yuzu.yuzu_emu.activities.EmulationActivity", "android.nfc.action.TECH_DISCOVERED", extensions = SWITCH_DUMPS)
    }

    /**
     * LumenDo: whether [packageName] plays one game per process: Eden keeps the last game's session in its process, and a
     * game started in it while that is still there closes at once (user, 2026-12-29).
     */
    fun needsFreshProcess(packageName: String): Boolean = EDEN_FAMILY.any { it.packageName == packageName }

    // Kenji-NX (ES-DE's KENJI-NX rule): its own action, the ROM's document URI in `bootPath`
    private const val KENJI_NX = "org.kenjinx.android"
    private val KENJI = EmulatorLaunch.Saf(KENJI_NX, "$KENJI_NX.MainActivity", "org.kenjinx.android.LAUNCH_GAME", "bootPath", extensions = setOf("nsp", "xci"))

    /**
     * LumenDo (user, 2027-01-01): the emulators it installs, sets up and looks after; they come first for their systems. Any
     * other is only started, when the player has it.
     */
    private val RECOMMENDED = setOf("com.retroarch.aarch64", DOLPHIN_CS, ARMSX2, "org.ppsspp.ppsspp", PEANUTS_NATIVE, EDEN)

    /** Whether [choice], an emulator's id, is one of LumenDo's own. */
    fun isRecommended(choice: String): Boolean = packageOf(choice) in RECOMMENDED

    val systems: List<EmuSystem> = listOf(
        EmuSystem("nes", "NES", setOf("nes", "famicom"), setOf("nes", "fds", "unf", "unif"), retroArch("fceumm", "mesen", "nestopia", "quicknes"), setOf("nes")),
        EmuSystem("snes", "SNES", setOf("snes", "sfc", "superfamicom"), setOf("sfc", "smc", "swc", "fig", "bs"), retroArch("snes9x", "snes9x2010", "bsnes", "mesen-s"), setOf("snes")),
        EmuSystem("n64", "Nintendo 64", setOf("n64"), setOf("n64", "z64", "v64"), retroArch("mupen64plus_next_gles3", "parallel_n64"), setOf("n64")),
        EmuSystem("gb", "Game Boy", setOf("gb"), setOf("gb"), retroArch("gambatte", "sameboy", "gearboy", "mgba"), setOf("gb")),
        EmuSystem("gbc", "Game Boy Color", setOf("gbc"), setOf("gbc"), retroArch("gambatte", "sameboy", "gearboy", "mgba"), setOf("gbc")),
        EmuSystem("gba", "Game Boy Advance", setOf("gba"), setOf("gba"), retroArch("mgba", "vbam", "vba_next", "gpsp"), setOf("gba")),
        EmuSystem("nds", "Nintendo DS", setOf("nds"), setOf("nds"), retroArch("melondsds", "melonds", "desmume") + MELONDS, setOf("nds")),
        // LumenDo: Peanuts Native is the Switch's own (user, 2027-01-02); a dump it may not have built, or can't, plays in Eden
        // ([EmulatorLaunch.lastFor]), and a .nup only in Peanuts or Banana ([EmulatorLaunch.extensions])
        EmuSystem("switch", "Nintendo Switch", setOf("switch", "nx", "nsw", "nintendoswitch", "banananative", "peanutsnative"), setOf("nup", "nutshell") + SWITCH_DUMPS, listOf(PEANUTS) + EDEN_FAMILY + KENJI + BANANA, setOf("switch", "switch-2")),
        EmuSystem("n3ds", "Nintendo 3DS", setOf("n3ds", "3ds"), setOf("3ds", "cci", "cxi", "3dsx", "app"), retroArch("citra") + AZAHAR, setOf("3ds")),
        EmuSystem("gc", "GameCube", setOf("gc", "gamecube"), setOf("iso", "gcm", "gcz", "rvz", "ciso"), DOLPHIN + retroArch("dolphin"), setOf("ngc")),
        EmuSystem("wii", "Wii", setOf("wii"), setOf("iso", "wbfs", "wad", "rvz"), DOLPHIN + retroArch("dolphin"), setOf("wii")),
        EmuSystem("psx", "PlayStation", setOf("psx", "ps1", "playstation"), setOf("chd", "cue", "pbp", "m3u", "ccd", "iso", "img"), retroArch("swanstation", "pcsx_rearmed", "mednafen_psx_hw") + DUCKSTATION, setOf("ps")),
        EmuSystem("ps2", "PlayStation 2", setOf("ps2"), setOf("chd", "iso", "cso", "gz"), ARMSX2_FAMILY + NETHERSX2 + retroArch("pcsx2"), setOf("ps2")),
        EmuSystem("psp", "PSP", setOf("psp"), setOf("iso", "cso", "pbp", "chd"), PPSSPP + retroArch("ppsspp"), setOf("psp")),
        EmuSystem("megadrive", "Mega Drive", setOf("megadrive", "genesis"), setOf("md", "gen", "smd", "bin"), retroArch("genesis_plus_gx", "genesis_plus_gx_wide", "picodrive"), setOf("genesis-slash-megadrive")),
        EmuSystem("mastersystem", "Master System", setOf("mastersystem", "sms"), setOf("sms"), retroArch("genesis_plus_gx", "gearsystem", "smsplus", "picodrive"), setOf("sms")),
        EmuSystem("gamegear", "Game Gear", setOf("gamegear", "gg"), setOf("gg"), retroArch("genesis_plus_gx", "gearsystem", "smsplus"), setOf("gamegear")),
        EmuSystem("segacd", "Sega CD", setOf("segacd", "megacd"), setOf("chd", "cue"), retroArch("genesis_plus_gx", "picodrive"), setOf("sega-cd")),
        EmuSystem("dreamcast", "Dreamcast", setOf("dreamcast", "dc"), setOf("chd", "cdi", "gdi"), retroArch("flycast") + FLYCAST, setOf("dc")),
        EmuSystem("pcengine", "PC Engine", setOf("pcengine", "tg16", "turbografx16"), setOf("pce", "chd", "cue"), retroArch("mednafen_pce_fast", "mednafen_pce"), setOf("turbografx16--1")),
        EmuSystem("atari2600", "Atari 2600", setOf("atari2600"), setOf("a26", "bin"), retroArch("stella", "stella2014"), setOf("atari2600")),
        EmuSystem("arcade", "Arcade", setOf("arcade", "fbneo", "mame"), setOf("zip", "7z"), retroArch("fbneo", "mame2003_plus", "mamearcade"), setOf("arcade")),
        EmuSystem("ngp", "Neo Geo Pocket", setOf("ngp", "ngpc"), setOf("ngp", "ngc"), retroArch("mednafen_ngp", "race"), setOf("neo-geo-pocket", "neo-geo-pocket-color")),
        EmuSystem("wonderswan", "WonderSwan", setOf("wonderswan", "wonderswancolor", "ws", "wsc"), setOf("ws", "wsc"), retroArch("mednafen_wswan"), setOf("wonderswan", "wonderswan-color")),
    )

    /** [system]'s emulators, best first (LumenDo: no player-added ones; each known app, RetroArch once per core). */
    fun emulatorsOf(system: EmuSystem): List<EmulatorLaunch> = system.emulators

    /** [system]'s emulators that open [fileName] (null: any file), best first for it. */
    fun emulatorsFor(system: EmuSystem, fileName: String?): List<EmulatorLaunch> {
        val type = fileName?.substringAfterLast('.', "")?.lowercase().orEmpty()
        return emulatorsOf(system).filter { it.opens(fileName) }.sortedBy { type in it.lastFor }
    }

    private val byFolder: Map<String, EmuSystem> = systems.flatMap { s -> s.folders.map { it to s } }.toMap()

    /** Emulator apps: games run in them, they aren't games themselves (kept out of the Android tab). */
    val emulatorPackages: Set<String> = systems.flatMap { s -> s.emulators.map { it.packageName } }.toSet()

    fun system(id: String): EmuSystem? = systems.firstOrNull { it.id == id }

    /** For a ROM ([source] EMULATION), the IGDB platforms its art must come from; null for any other game. */
    fun igdbPlatformsFor(source: String, launchExtras: Map<String, String>): Set<String>? {
        if (source != GameSource.EMULATION.name) return null
        return launchExtras[EXTRA_SYSTEM]?.let(::system)?.igdbPlatforms?.takeIf { it.isNotEmpty() }
    }

    /**
     * The system an ES-DE style folder name (`nes`, `snes`, `psx`...) stands for; case, spaces, dashes and underscores
     * don't count (`Nintendo Switch`, `Peanuts_Native`).
     */
    fun systemForFolder(name: String): EmuSystem? = byFolder[name.lowercase().filter { it.isLetterOrDigit() }]

    // types several kinds of file share (an archive, a disc image): a loose one says nothing about its system
    private val GENERIC_TYPES = setOf("zip", "7z", "gz", "bin", "iso", "img", "app", "m3u")

    private val byOwnType: Map<String, EmuSystem> = systems.flatMap { s -> s.extensions.map { it to s } }
        .groupBy({ it.first }, { it.second })
        .filter { (type, owners) -> owners.size == 1 && type !in GENERIC_TYPES }
        .mapValues { it.value.single() }

    /** The system a file outside any system folder belongs to, by a type only that system has (`.nsp`, `.nup`, `.gba`), or null. */
    fun systemForFile(fileName: String): EmuSystem? =
        if (fileName.startsWith('.')) null else byOwnType[fileName.substringAfterLast('.', "").lowercase()]

    /** Whether [fileName] is a game file for [system] (`.m3u` playlists over the discs they list are kept, the discs too). */
    fun isGameFile(system: EmuSystem, fileName: String): Boolean =
        !fileName.startsWith('.') && fileName.substringAfterLast('.', "").lowercase() in system.extensions

    /** A ROM's name without its tags and type: `Nova the Squirrel (USA) [!].nes` is `Nova the Squirrel`. */
    fun titleOf(fileName: String): String {
        val base = fileName.substringBeforeLast('.')
        val cleaned = base.replace(Regex("\\s*[\\[(][^\\])]*[\\])]"), "").replace('_', ' ').trim()
        return cleaned.ifEmpty { base }
    }

    /** Every installed emulator for [system] that opens [fileName] (null: any file), best first; RetroArch once per core. */
    fun installedEmulators(system: EmuSystem, packageManager: PackageManager, fileName: String? = null): List<EmulatorLaunch> =
        emulatorsFor(system, fileName).filter { Integrations.isInstalled(packageManager, it.packageName) }

    /** A ROM's file name from its document id (`primary:ROMs/switch/Game.nsp` is `Game.nsp`). */
    fun fileNameOf(documentId: String?): String? = documentId?.substringAfterLast('/')?.substringAfterLast(':')?.takeIf { it.isNotBlank() }

    /**
     * The emulator a game plays in: its own choice ([gameChoice]), else its system's ([systemChoice]), else the first
     * installed. A choice that isn't installed (or doesn't play [system]) is passed over; null when none is installed.
     */
    fun resolveEmulator(
        system: EmuSystem,
        isInstalled: (String) -> Boolean,
        gameChoice: String? = null,
        systemChoice: String? = null,
        fileName: String? = null,
    ): EmulatorLaunch? {
        // only one that opens this file (Eden can't open a native port's .nup, Peanuts not an .xci)
        val able = emulatorsFor(system, fileName)
        for (choice in listOfNotNull(gameChoice, systemChoice)) {
            able.firstOrNull { it.isChoice(choice) && isInstalled(it.packageName) }?.let { return it }
        }
        return able.firstOrNull { isInstalled(it.packageName) }
    }

    /**
     * What to say when no installed emulator plays [fileName] ([system]'s file): the apps that would, by name (Eden's
     * nightly and legacy builds go unnamed beside Eden).
     */
    fun missingEmulatorMessage(system: EmuSystem, fileName: String?): String {
        val builds = setOf(EDEN_NIGHTLY, EDEN_LEGACY, EDEN_LEGACY_NIGHTLY)
        val names = emulatorsFor(system, fileName).filter { it.packageName !in builds }.map { emulatorName(it.packageName) }.distinct()
        val type = fileName?.substringAfterLast('.', "")?.lowercase()?.takeIf { it.isNotEmpty() }
        if (names.isEmpty()) return "No emulator Lumen knows opens ${type?.let { ".$it" } ?: "this"} files."
        val apps = if (names.size == 1) names[0] else names.dropLast(1).joinToString(", ") + " or " + names.last()
        return "No emulator for ${system.name} is installed. Install $apps."
    }

    /**
     * The emulator's name for players: RetroArch, DuckStation... (its package when Lumen doesn't know it). For a choice
     * that names a RetroArch core ([EmulatorLaunch.id], `package/core`): `RetroArch · mGBA`.
     */
    fun emulatorName(packageName: String): String {
        val core = packageName.substringAfter('/', "")
        if (core.isNotEmpty()) return "${appName(packageName.substringBefore('/'))} · ${CORE_NAMES[core] ?: core}"
        return appName(packageName)
    }

    /** The package of a choice ([EmulatorLaunch.id]): `com.retroarch.aarch64/mgba` is `com.retroarch.aarch64`. */
    fun packageOf(choice: String): String = choice.substringBefore('/')

    /** Which of [ids] (installed emulators' [EmulatorLaunch.id]s) the saved [choice] names, or null. */
    fun choiceAmong(choice: String?, ids: List<String>): String? =
        choice?.let { c -> ids.firstOrNull { it == c } ?: ids.firstOrNull { packageOf(it) == c } }

    private fun appName(packageName: String): String = when {
        packageName.startsWith("com.retroarch") -> "RetroArch"
        packageName.startsWith("org.ppsspp") -> "PPSSPP"
        packageName == DOLPHIN_PACKAGE -> "Dolphin"
        packageName == DOLPHIN_CS -> "DolphinCS"
        packageName == DOLPHIN_MMJR -> "Dolphin MMJR"
        packageName == DOLPHIN_MMJR2 -> "Dolphin MMJR2"
        packageName == "com.github.stenzek.duckstation" -> "DuckStation"
        packageName == "xyz.aethersx2.android" -> "NetherSX2"
        packageName == ARMSX2 -> "ARMSX2"
        packageName == ARMSX2_NIGHTLY -> "ARMSX2 Nightly"
        packageName == "me.magnum.melonds" -> "melonDS"
        packageName == "com.flycast.emulator" -> "Flycast"
        packageName == "org.azahar_emu.azahar" -> "Azahar"
        packageName == PEANUTS_NATIVE -> "Peanuts Native"
        packageName == BANANA_NATIVE -> "Banana Native"
        packageName == EDEN -> "Eden"
        packageName == EDEN_NIGHTLY -> "Eden Nightly"
        packageName == EDEN_LEGACY -> "Eden Legacy"
        packageName == EDEN_LEGACY_NIGHTLY -> "Eden Legacy Nightly"
        packageName == EDEN_DUO -> "Eden Duo"
        packageName == KENJI_NX -> "Kenji-NX"
        else -> packageName
    }

    /** [packageName]'s name among [shown]: two of the same name (RetroArch 64 and 32-bit) also say their package. */
    fun emulatorLabel(packageName: String, shown: List<String>): String {
        val name = emulatorName(packageName)
        val clash = shown.any { it != packageName && emulatorName(it) == name }
        return if (clash && name != packageName) "$name (${packageOf(packageName)})" else name
    }

    /**
     * The ROM's path on shared storage from its SAF document id (`primary:ROMs/nes/x.nes` is
     * `/storage/emulated/0/ROMs/nes/x.nes`; a card's `1234-ABCD:...` is under `/storage/1234-ABCD`), for emulators that
     * open files by path; null for a document that isn't on local storage.
     */
    fun storagePath(documentId: String): String? {
        val volume = documentId.substringBefore(':', "")
        val path = documentId.substringAfter(':', "")
        if (volume.isEmpty() || path.isEmpty()) return null
        return if (volume == "primary") "/storage/emulated/0/$path" else "/storage/$volume/$path"
    }

    /** The launch intent for a ROM: its document [uri] (Lumen holds read access to the folder) and [documentId]. */
    fun intent(emulator: EmulatorLaunch, uri: Uri, documentId: String, title: String): Intent = when (emulator) {
        is EmulatorLaunch.RetroArch -> {
            val path = requireNotNull(storagePath(documentId)) { "$title isn't on this device's storage, so RetroArch can't open it" }
            Intent(Intent.ACTION_MAIN)
                .setComponent(ComponentName(emulator.packageName, RETROARCH_ACTIVITY))
                .putExtra("ROM", path)
                .putExtra("LIBRETRO", "/data/data/${emulator.packageName}/cores/${emulator.core}_libretro_android.so")
                .putExtra("CONFIGFILE", "/storage/emulated/0/Android/data/${emulator.packageName}/files/retroarch.cfg")
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        is EmulatorLaunch.Path -> {
            val path = requireNotNull(storagePath(documentId)) { "$title isn't on this device's storage, so ${emulatorName(emulator.packageName)} can't open it" }
            val intent = Intent(Intent.ACTION_VIEW)
                .setComponent(ComponentName(emulator.packageName, emulator.activity))
                .putExtra(emulator.extra, path)
            // a Peanuts frontend entry (`<name> [<title ID>].nutshell`) is a game already on its Home: its title ID too, which
            // every version reads (seen on the device: a Peanuts build without .nutshell support took the entry for a dump)
            // LumenDo: and a dump's, when its name has it: Peanuts can't open an encrypted .nsp by its path, but starts the game
            // it built from it (FrontendLaunch: title_id comes before game)
            val titleId = nutshellTitleId(path) ?: dumpTitleId(path).takeIf { emulator.packageName == PEANUTS_NATIVE }
            titleId?.let { intent.putExtra("title_id", it) }
            intent
        }
        is EmulatorLaunch.Saf -> {
            val intent = Intent(emulator.action).setComponent(ComponentName(emulator.packageName, emulator.activity))
            emulator.categories.forEach(intent::addCategory)
            if (emulator.extra == null) {
                intent.setDataAndType(uri, "application/octet-stream")
            } else {
                intent.putExtra(emulator.extra, uri.toString())
                intent.clipData = android.content.ClipData.newRawUri(title, uri)
            }
            if (emulator.clearTask) intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    /** The title ID in a Peanuts frontend entry's name (`Game [0100F43008C44000].nutshell`), or null. */
    fun nutshellTitleId(path: String): String? {
        if (!path.endsWith(".nutshell", ignoreCase = true)) return null
        return Regex("""\[([0-9A-Fa-f]{16})]""").findAll(path.substringAfterLast('/')).lastOrNull()?.groupValues?.get(1)?.uppercase()
    }

    private fun dumpTitleId(path: String): String? =
        if (path.endsWith(".nsp", ignoreCase = true)) SwitchExtras.gameTitleId(path.substringAfterLast('/')) else null

    const val EXTRA_SYSTEM = "system"
    const val EXTRA_DOCUMENT_ID = "document_id"
    const val EXTRA_DOCUMENT_URI = "document_uri"

    /** The emulator the game was given at discovery ([EmulatorLaunch.id]: its choice, the system's, or the first installed). */
    const val EXTRA_EMULATOR = "emulator"
}

/**
 * Games in the ROMs folder the user picked and any other folders added for ROMs (ES-DE's layout: a folder per system,
 * `nes/`, `snes/`, `psx/`...; files in subfolders of a system folder count too, two levels down; see [scan]). Each plays in the emulator the player chose for it or its
 * system ([choicesProvider]), else the first installed one for its system. LumenDo: the games Peanuts Native built in SYSTEMS
 * count too ([builtGames]).
 */
class EmulationSource(
    private val context: android.content.Context,
    private val choicesProvider: suspend () -> EmulatorChoices = { EmulatorChoices() },
    /** Games on a server (RomM, [dev.odinportal.lumen.core.romm.RomMLibrary]), given the ROMs folder's file names by system. */
    private val serverGames: suspend (Map<String, Set<String>>) -> List<DiscoveredGame> = { emptyList() },
    /** LumenDo: the SYSTEMS folder, or null. */
    private val systemsProvider: suspend () -> String? = { null },
    /** The ROMs folder, or null: a folder per system, found by its name. */
    private val folderProvider: suspend () -> String?,
) : LibrarySource {
    override val source = GameSource.EMULATION
    override val providerPackage: String? = null

    override suspend fun discover(): List<DiscoveredGame> {
        val tree = folderProvider()?.let { SafTree(context, Uri.parse(it)) } ?: return serverGames(emptyMap())
        if (!tree.hasReadGrant()) {
            error("Lumen lost access to the folder ${Emulation.fileNameOf(tree.rootId) ?: "for ROMs"}. Choose it again in Game sources.")
        }
        val pm = context.packageManager
        val installed = mutableMapOf<String, Boolean>()
        val isInstalled = { pkg: String -> installed.getOrPut(pkg) { Integrations.isInstalled(pm, pkg) } }
        val choices = choicesProvider()
        val games = scan(tree.rootId) { tree.children(it, LABEL) }.map { (system, doc) ->
            entry(system, doc.id, doc.name, tree.documentUri(doc.id).toString(), choices, isInstalled)
        }.plus(built(choices, isInstalled)).distinctBy { it.id }
        val local = games.groupBy({ it.launchExtras[Emulation.EXTRA_SYSTEM].orEmpty() }) {
            Emulation.fileNameOf(it.launchExtras[Emulation.EXTRA_DOCUMENT_ID]).orEmpty().lowercase()
        }.mapValues { it.value.toSet() }
        return games + serverGames(local)
    }

    /** None when SYSTEMS can't be read: the ROMs folder's games don't wait for it. */
    private suspend fun built(choices: EmulatorChoices, isInstalled: (String) -> Boolean): List<DiscoveredGame> {
        val systems = systemsProvider()?.let { SafTree(context, Uri.parse(it)) }?.takeIf { it.hasReadGrant() } ?: return emptyList()
        val switch = Emulation.system("switch") ?: return emptyList()
        return runCatching { builtGames(systems.rootId) { systems.children(it, "SYSTEMS") } }.getOrDefault(emptyList())
            .map { doc -> entry(switch, doc.id, doc.name, systems.documentUri(doc.id).toString(), choices, isInstalled) }
    }

    companion object {
        private const val LABEL = "ROMs"

        /**
         * The games in the folder [rootId] ([children] lists a folder): those in its system folders (`nes/`, `switch/`...);
         * all of it as one system's when it is a system folder itself (a `Switch` folder picked on its own); and files at
         * its top of a type only one system has (`Game.nsp` beside the system folders).
         */
        internal fun scan(
            rootId: String,
            children: (String) -> List<SafTree.Document>,
        ): List<Pair<EmuSystem, SafTree.Document>> {
            val (switch, others) = scanAll(rootId, children).partition { (system, _) -> system.id == "switch" }
            return others + SwitchExtras.removed(switch) { (_, doc) -> doc.id }
        }

        /**
         * LumenDo (user, 2027-01-02): the games in Peanuts Native's `builds` folder in SYSTEMS ([rootId]). Peanuts makes each
         * one's folder there, named its title ID, with the `.nup` and the folders it plays from, which hold no game.
         */
        internal fun builtGames(rootId: String, children: (String) -> List<SafTree.Document>): List<SafTree.Document> {
            fun folders(id: String, named: (String) -> Boolean) = children(id).filter { it.isDirectory && named(it.name) }
            val peanuts = EmulatorHome.of(EmulatorHome.PEANUTS) ?: return emptyList()
            return folders(rootId, peanuts::isNamed)
                .flatMap { folders(it.id) { name -> name.equals(EmulatorHome.PEANUTS_BUILDS, ignoreCase = true) } }
                .flatMap { builds ->
                    val inside = children(builds.id)
                    inside + inside.filter { it.isDirectory }.flatMap { children(it.id) }
                }
                .filter { !it.isDirectory && !it.name.startsWith('.') && it.name.substringAfterLast('.').lowercase() in setOf("nup", "nutshell") }
        }

        private fun scanAll(
            rootId: String,
            children: (String) -> List<SafTree.Document>,
        ): List<Pair<EmuSystem, SafTree.Document>> {
            Emulation.fileNameOf(rootId)?.let(Emulation::systemForFolder)?.let { system ->
                return collect(children, rootId, system, depth = 0).map { system to it }
            }
            val top = children(rootId)
            val loose = top.filter { !it.isDirectory }.mapNotNull { doc -> Emulation.systemForFile(doc.name)?.let { it to doc } }
            return loose + top.filter { it.isDirectory }.flatMap { folder ->
                val system = Emulation.systemForFolder(folder.name) ?: return@flatMap emptyList()
                collect(children, folder.id, system, depth = 0).map { system to it }
            }
        }

        private fun collect(listing: (String) -> List<SafTree.Document>, folderId: String, system: EmuSystem, depth: Int): List<SafTree.Document> {
            val children = listing(folderId)
            val files = children.filter { !it.isDirectory && Emulation.isGameFile(system, it.name) }
            // a multi-disc game's .m3u stands for its discs: `Game (Disc 1).chd` goes behind `Game.m3u` (same title once
            // tags are dropped); `Game - Other.chd` is another game and stays
            val playlists = files.filter { it.name.endsWith(".m3u", ignoreCase = true) }.map { Emulation.titleOf(it.name).lowercase() }.toSet()
            val kept = files.filter { file ->
                file.name.endsWith(".m3u", ignoreCase = true) || Emulation.titleOf(file.name).lowercase() !in playlists
            }
            if (depth >= MAX_DEPTH) return kept
            return kept + children.filter { it.isDirectory }.flatMap { collect(listing, it.id, system, depth + 1) }
        }

        /** The library entry for one ROM: it plays in [Emulation.resolveEmulator]'s pick from [choices]. */
        fun entry(
            system: EmuSystem,
            documentId: String,
            fileName: String,
            documentUri: String,
            choices: EmulatorChoices,
            isInstalled: (String) -> Boolean,
        ): DiscoveredGame {
            val id = GameIds.rom(system.id, documentId)
            val emulator = Emulation.resolveEmulator(system, isInstalled, choices.games[id], choices.systems[system.id], fileName)
            return DiscoveredGame(
                id = id,
                title = Emulation.titleOf(fileName),
                packageName = emulator?.packageName.orEmpty(),
                componentClass = null,
                source = GameSource.EMULATION,
                launchExtras = buildMap {
                    put(Emulation.EXTRA_SYSTEM, system.id)
                    put(Emulation.EXTRA_DOCUMENT_ID, documentId)
                    put(Emulation.EXTRA_DOCUMENT_URI, documentUri)
                    emulator?.let { put(Emulation.EXTRA_EMULATOR, it.id) }
                },
                // no emulator for it yet: Play says which one to install
                installState = if (emulator != null) InstallState.INSTALLED else InstallState.UNKNOWN,
            )
        }
        private const val MAX_DEPTH = 2
    }
}
