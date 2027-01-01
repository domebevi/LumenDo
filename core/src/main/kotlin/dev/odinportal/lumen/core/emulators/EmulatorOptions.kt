package dev.odinportal.lumen.core.emulators

import dev.odinportal.lumen.core.retro.Armsx2Profile
import dev.odinportal.lumen.core.retro.ConfigText
import dev.odinportal.lumen.core.retro.DolphinCsProfile
import dev.odinportal.lumen.core.retro.EmulatorProfile
import dev.odinportal.lumen.core.retro.PpssppProfile
import org.json.JSONException
import org.json.JSONObject

/** LumenDo: how sharp a game is drawn, by the picture's height; [ORIGINAL] is the console's own. */
enum class EmulatorResolution { ORIGINAL, P720, P1080 }

/** LumenDo: the picture's shape on a wide screen: the game's own, a wider view of the game, or stretched over it. */
enum class ScreenShape { ORIGINAL, WIDESCREEN, FILL }

/** What an emulator is set to; null for a value of the player's own that Lumen has no name for (5x, 21:9...). */
data class EmulatorDisplay(val resolution: EmulatorResolution?, val shape: ScreenShape?)

/**
 * LumenDo: one emulator's own settings for one platform: where they are, and how to read and change the few Lumen shows
 * (user, 2026-12-30). The emulator's files are the only record: a value changed in the emulator shows in Lumen too. Keys
 * and values checked in the emulators' code on 2026-12-30.
 */
internal interface EmulatorOptions {
    /** The choices offered; empty when there is nothing to choose. */
    val resolutions: List<EmulatorResolution>
    val shapes: List<ScreenShape>

    /** The app's file that says where the others are; null when they are always in the same place. */
    fun settingsPath(packageName: String): String?

    /** The files the settings are in, the one that must be there first; more than one list where they can be in either place. */
    fun places(packageName: String, settings: String?, sdCard: String?): List<List<String>>

    /** The settings in [texts], in the order of the place's files, byte by byte ([EmulatorFileEditor.read]). */
    fun read(texts: List<String?>): EmulatorDisplay

    /** [texts] with [display] set (null: left as it is); the ones not to touch are null. */
    fun write(texts: List<String?>, display: EmulatorDisplay): List<String?>

    /** The folder with the platform's saves; null when it isn't known. [texts] as in [read]. */
    fun saves(packageName: String, settings: String?, sdCard: String?, texts: List<String?>): String?

    companion object {
        /** [choice] is an emulator's id (`com.armsx2`, `com.retroarch.aarch64/flycast`), [system] a platform's (`gc`). */
        fun of(choice: String, system: String): EmulatorOptions? = when (val packageName = choice.substringBefore('/')) {
            "com.joeyos.dolphinemu" -> when (system) {
                "gc" -> DolphinCsOptions(gameCube = true)
                "wii" -> DolphinCsOptions(gameCube = false)
                else -> null
            }
            "com.armsx2", "com.armsx2.nightly" -> Armsx2Options
            "org.ppsspp.ppsspp", "org.ppsspp.ppssppgold" -> PpssppOptions
            "dev.eden.eden_emulator", "dev.eden.eden_emulator.nightly", "dev.legacy.eden_emulator", "dev.legacy.eden_emulator.nightly" -> EdenOptions
            else -> if (packageName.startsWith("com.retroarch")) RetroArchOptions.CORES[choice.substringAfter('/', "")] else null
        }
    }
}

private val ALL_RESOLUTIONS = EmulatorResolution.entries.toList()
private val ALL_SHAPES = ScreenShape.entries.toList()

/** A text read byte by byte ([EmulatorFileEditor.read]) as what it says. */
internal fun utf8(bytes: String): String = String(bytes.toByteArray(Charsets.ISO_8859_1), Charsets.UTF_8)

private fun <K, V> Map<K, V>.keyOf(value: V?): K? = entries.firstOrNull { it.value == value }?.key

/**
 * DolphinCS: the resolution is GameCube's and Wii's together, in `GFX.ini`. The shape is GameCube's alone, as Wii games are
 * wide themselves: in `GameSettings/G.ini`, which Dolphin reads for every game whose id starts with G, GameCube's discs.
 */
internal class DolphinCsOptions(private val gameCube: Boolean) : EmulatorOptions {
    override val resolutions = ALL_RESOLUTIONS
    override val shapes = if (gameCube) ALL_SHAPES else emptyList()

    override fun settingsPath(packageName: String) = DolphinCsProfile.settingsPath(packageName)

    override fun places(packageName: String, settings: String?, sdCard: String?): List<List<String>> {
        val folder = DolphinCsProfile.folder(packageName, settings, sdCard) ?: return emptyList()
        return listOf(listOfNotNull("$folder/Config/Dolphin.ini", "$folder/Config/GFX.ini", "$folder/GameSettings/G.ini".takeIf { gameCube }))
    }

    override fun read(texts: List<String?>): EmulatorDisplay {
        val gfx = texts[1].orEmpty()
        fun shape(key: String) = texts.getOrNull(2)?.let { ConfigText.get(it, GAME_SECTION, key) } ?: ConfigText.get(gfx, SECTION, key)
        val aspect = shape(ASPECT) ?: "0"
        val wide = ConfigText.isOn(shape(WIDE))
        return EmulatorDisplay(
            resolution = SCALES.keyOf(ConfigText.get(gfx, SECTION, SCALE) ?: "1"),
            shape = if (!gameCube) null else SHAPES.keyOf(aspect to wide),
        )
    }

    override fun write(texts: List<String?>, display: EmulatorDisplay): List<String?> {
        val gfx = display.resolution?.let { ConfigText.set(texts[1].orEmpty(), SECTION, mapOf(SCALE to SCALES.getValue(it))) }
        if (!gameCube) return listOf(null, gfx)
        val game = display.shape?.let(SHAPES::getValue)?.let { (aspect, wide) ->
            ConfigText.set(texts[2].orEmpty(), GAME_SECTION, mapOf(ASPECT to aspect, WIDE to if (wide) "True" else "False"))
        }
        return listOf(null, gfx, game)
    }

    override fun saves(packageName: String, settings: String?, sdCard: String?, texts: List<String?>): String? =
        DolphinCsProfile.folder(packageName, settings, sdCard)?.let { if (gameCube) "$it/GC" else "$it/Wii/title" }

    private companion object {
        const val SECTION = "Settings"
        const val GAME_SECTION = "Video_Settings"
        const val SCALE = "InternalResolution"
        const val ASPECT = "AspectRatio"
        const val WIDE = "wideScreenHack"
        val SCALES = mapOf(EmulatorResolution.ORIGINAL to "1", EmulatorResolution.P720 to "2", EmulatorResolution.P1080 to "3")
        val SHAPES = mapOf(ScreenShape.ORIGINAL to ("0" to false), ScreenShape.WIDESCREEN to ("1" to true), ScreenShape.FILL to ("3" to false))
    }
}

/**
 * ARMSX2: its settings are a JSON text in the app's own preferences (`config.global`); `PCSX2-Android.ini` is written from it
 * at each game, so changing that one would do nothing. Without a `config.global` it hasn't been set up yet.
 */
internal object Armsx2Options : EmulatorOptions {
    private const val GLOBAL = "config.global"
    private const val SCALE = "upscaleFloat"
    private const val ASPECT = "aspectRatio"
    private const val WIDE = "enableWideScreenPatches"
    private val SCALES = mapOf(EmulatorResolution.ORIGINAL to 1.0, EmulatorResolution.P720 to 2.0, EmulatorResolution.P1080 to 3.0)
    private val SHAPES = mapOf(ScreenShape.ORIGINAL to (1 to false), ScreenShape.WIDESCREEN to (3 to true), ScreenShape.FILL to (0 to false))

    override val resolutions = ALL_RESOLUTIONS
    override val shapes = ALL_SHAPES

    override fun settingsPath(packageName: String) = Armsx2Profile.settingsPath(packageName)
    override fun places(packageName: String, settings: String?, sdCard: String?) = listOf(listOf(settingsPath(packageName)))

    override fun read(texts: List<String?>): EmulatorDisplay {
        val json = global(texts[0]) ?: return EmulatorDisplay(null, null)
        return EmulatorDisplay(
            resolution = SCALES.keyOf(json.optDouble(SCALE, 1.0)),
            shape = SHAPES.keyOf(json.optInt(ASPECT, 1) to json.optBoolean(WIDE, false)),
        )
    }

    override fun write(texts: List<String?>, display: EmulatorDisplay): List<String?> {
        val json = global(texts[0]) ?: return listOf(null)
        display.resolution?.let { json.put(SCALE, SCALES.getValue(it)) }
        display.shape?.let(SHAPES::getValue)?.let { (aspect, wide) -> json.put(ASPECT, aspect).put(WIDE, wide) }
        return listOf(ConfigText.setPreference(texts[0].orEmpty(), GLOBAL, String(json.toString().toByteArray(), Charsets.ISO_8859_1)))
    }

    override fun saves(packageName: String, settings: String?, sdCard: String?, texts: List<String?>): String? =
        Armsx2Profile.folder(packageName, settings, sdCard)?.let { "$it/memcards" }

    private fun global(xml: String?): JSONObject? = try {
        xml?.let { ConfigText.preference(it, GLOBAL) }?.let { JSONObject(utf8(it)) }
    } catch (_: JSONException) {
        null
    }
}

/** PPSSPP: PSP games are wide themselves, so there is no shape to choose. 480x272 four times over is 1080p. */
internal object PpssppOptions : EmulatorOptions {
    private const val SECTION = "Graphics"
    private const val SCALE = "InternalResolution"
    private val SCALES = mapOf(EmulatorResolution.ORIGINAL to "1", EmulatorResolution.P720 to "3", EmulatorResolution.P1080 to "4")

    override val resolutions = ALL_RESOLUTIONS
    override val shapes = emptyList<ScreenShape>()

    override fun settingsPath(packageName: String) = PpssppProfile.settingsPath(packageName)

    override fun places(packageName: String, settings: String?, sdCard: String?): List<List<String>> =
        listOfNotNull(PpssppProfile.folder(packageName, settings, sdCard)?.let { listOf("$it/ppsspp.ini") })

    override fun read(texts: List<String?>) =
        EmulatorDisplay(SCALES.keyOf(ConfigText.get(texts[0].orEmpty(), SECTION, SCALE)), null)

    override fun write(texts: List<String?>, display: EmulatorDisplay): List<String?> =
        listOf(display.resolution?.let { ConfigText.set(texts[0].orEmpty(), SECTION, mapOf(SCALE to SCALES.getValue(it))) })

    override fun saves(packageName: String, settings: String?, sdCard: String?, texts: List<String?>): String? =
        PpssppProfile.folder(packageName, settings, sdCard)?.let { it.removeSuffix("SYSTEM") + "SAVEDATA" }
}

/**
 * Eden: Switch games are wide themselves and drawn at 720p, or 1080p docked, so 720p is the console's own. Docked stays the
 * player's choice (games behave differently), and the scale makes up for it. Eden reads a value only beside `\default=false`.
 */
internal object EdenOptions : EmulatorOptions {
    private const val SECTION = "Renderer"
    private const val SCALE = "resolution_setup"

    override val resolutions = listOf(EmulatorResolution.P720, EmulatorResolution.P1080)
    override val shapes = emptyList<ScreenShape>()

    override fun settingsPath(packageName: String): String? = null
    override fun places(packageName: String, settings: String?, sdCard: String?) =
        listOf(listOf("${EmulatorProfile.appFolder(packageName)}/config/config.ini"))

    // ResolutionSetup: 2 is 0.75x, 3 is 1x, 5 is 1.5x
    private fun scales(ini: String): Map<EmulatorResolution, String> =
        if (value(ini, "System", "use_docked_mode").let { it == "1" || it == "true" }) {
            mapOf(EmulatorResolution.P720 to "2", EmulatorResolution.P1080 to "3")
        } else {
            mapOf(EmulatorResolution.P720 to "3", EmulatorResolution.P1080 to "5")
        }

    private fun value(ini: String, section: String, key: String): String? =
        if (ConfigText.get(ini, section, "$key\\default") == "false") ConfigText.get(ini, section, key) else null

    override fun read(texts: List<String?>): EmulatorDisplay {
        val ini = texts[0].orEmpty()
        return EmulatorDisplay(scales(ini).keyOf(value(ini, SECTION, SCALE) ?: "3"), null)
    }

    override fun write(texts: List<String?>, display: EmulatorDisplay): List<String?> {
        val ini = texts[0].orEmpty()
        val scale = display.resolution?.let(scales(ini)::get) ?: return listOf(null)
        return listOf(ConfigText.set(ini, SECTION, mapOf("$SCALE\\default" to "false", SCALE to scale)))
    }

    override fun saves(packageName: String, settings: String?, sdCard: String?, texts: List<String?>): String {
        val ini = texts[0].orEmpty()
        fun path(key: String) = ConfigText.get(ini, "Paths", key)?.let(::utf8)?.takeIf { it.startsWith("/") }?.trimEnd('/')
        val nand = path("save_directory") ?: path("nand_directory") ?: "${EmulatorProfile.appFolder(packageName)}/nand"
        return "$nand/user/save"
    }
}

/**
 * RetroArch, for the cores that draw 3D: each core's own options file (`Flycast/Flycast.opt`), there once a game was played
 * with it. The shape is the core's override of `retroarch.cfg` beside it, so other platforms keep theirs.
 */
internal class RetroArchOptions(private val core: String, private val option: String, private val scales: Map<EmulatorResolution, String>) : EmulatorOptions {
    override val resolutions = ALL_RESOLUTIONS
    override val shapes = listOf(ScreenShape.ORIGINAL, ScreenShape.FILL)

    override fun settingsPath(packageName: String) = "${EmulatorProfile.appFolder(packageName)}/retroarch.cfg"

    override fun places(packageName: String, settings: String?, sdCard: String?): List<List<String>> {
        val main = settingsPath(packageName)
        val chosen = folderIn(settings, "rgui_config_directory")
        val folders = if (chosen != null) listOf(chosen) else listOf("${EmulatorProfile.INTERNAL}/RetroArch/config", "${EmulatorProfile.appFolder(packageName)}/config")
        return folders.map { listOf("$it/$core/$core.opt", "$it/$core/$core.cfg", main) }
    }

    override fun read(texts: List<String?>): EmulatorDisplay {
        val aspect = texts[1]?.let { ConfigText.get(it, null, ASPECT) } ?: texts[2]?.let { ConfigText.get(it, null, ASPECT) }
        return EmulatorDisplay(
            resolution = scales.keyOf(ConfigText.get(texts[0].orEmpty(), null, option)),
            shape = if (aspect == null) ScreenShape.ORIGINAL else ASPECTS.keyOf(aspect),
        )
    }

    override fun write(texts: List<String?>, display: EmulatorDisplay): List<String?> = listOf(
        display.resolution?.let { ConfigText.set(texts[0].orEmpty(), null, mapOf(option to scales.getValue(it)), quoted = true) },
        display.shape?.let(ASPECTS::get)?.let { ConfigText.set(texts[1].orEmpty(), null, mapOf(ASPECT to it), quoted = true) },
        null,
    )

    override fun saves(packageName: String, settings: String?, sdCard: String?, texts: List<String?>): String? = savesIn(settings)

    companion object {
        private const val ASPECT = "aspect_ratio_index"

        /** The saves folder [cfg] (`retroarch.cfg`) names; null when each save sits beside its game. */
        fun savesIn(cfg: String?): String? = when {
            cfg != null && ConfigText.isOn(ConfigText.get(cfg, null, "savefiles_in_content_dir")) -> null
            else -> folderIn(cfg, "savefile_directory") ?: "${EmulatorProfile.INTERNAL}/RetroArch/saves"
        }

        /** The folder [cfg] has the cores look for BIOS files in; null when it is each game's own. */
        fun biosIn(cfg: String?): String? = when {
            cfg != null && ConfigText.isOn(ConfigText.get(cfg, null, "systemfiles_in_content_dir")) -> null
            else -> folderIn(cfg, "system_directory") ?: "${EmulatorProfile.INTERNAL}/RetroArch/system"
        }

        /** Where each core's settings may be: the folder [cfg] names, else RetroArch's own two, with its files in [app]. */
        internal fun configFolders(cfg: String?, app: String): List<String> =
            folderIn(cfg, "rgui_config_directory")?.let(::listOf) ?: listOf("${EmulatorProfile.INTERNAL}/RetroArch/config", "$app/config")

        internal fun folderIn(cfg: String?, key: String): String? =
            cfg?.let { ConfigText.get(it, null, key) }?.takeIf { it.startsWith("/") }?.trimEnd('/')

        /** Of RetroArch's list: 22 is the core's own shape, 24 the whole screen. */
        private val ASPECTS = mapOf(ScreenShape.ORIGINAL to "22", ScreenShape.FILL to "24")

        /** By the cores' ids in `Emulation`, each under the name the core itself gives RetroArch. */
        val CORES: Map<String, EmulatorOptions> = mapOf(
            "mupen64plus_next_gles3" to RetroArchOptions("Mupen64Plus-Next", "mupen64plus-43screensize", heights("320x240", "960x720", "1440x1080")),
            "swanstation" to RetroArchOptions("SwanStation", "swanstation_GPU_ResolutionScale", heights("1", "3", "5")),
            "flycast" to RetroArchOptions("Flycast", "reicast_internal_resolution", heights("640x480", "960x720", "1440x1080")),
        )

        private fun heights(original: String, p720: String, p1080: String) =
            mapOf(EmulatorResolution.ORIGINAL to original, EmulatorResolution.P720 to p720, EmulatorResolution.P1080 to p1080)
    }
}
