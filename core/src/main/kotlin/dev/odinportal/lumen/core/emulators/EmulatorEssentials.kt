package dev.odinportal.lumen.core.emulators

import dev.odinportal.lumen.core.library.Emulation
import dev.odinportal.lumen.core.library.GameEntry
import dev.odinportal.lumen.core.retro.Armsx2Profile
import dev.odinportal.lumen.core.retro.ConfigText
import dev.odinportal.lumen.core.retro.DolphinCsProfile
import dev.odinportal.lumen.core.retro.EmulatorProfile
import dev.odinportal.lumen.core.retro.PpssppProfile
import dev.odinportal.lumen.core.retro.RetroArchProfile
import org.json.JSONException
import org.json.JSONObject

/**
 * LumenDo (user, 2027-01-01): what an emulator needs for its games to just work, set before each one starts and never asked
 * about: Vulkan, DolphinCS' controllers, and a memory card per game for Dreamcast. Nothing is written when it is already so,
 * when the emulator is open, or before it was opened once. Keys and values checked in the emulators' code on 2027-01-01.
 */
class EmulatorEssentials(
    private val editor: EmulatorFileEditor,
    private val sdCard: () -> String?,
    private val overlays: RetroArchOverlays? = null,
    private val bios: EmulatorBios? = null,
    private val artemis: ArtemisSettings? = null,
    private val saves: RetroArchSaves? = null,
    private val pads: () -> Pads?,
) {
    /** Whether [packageName] has something to be set now. */
    fun supports(packageName: String): Boolean = EmulatorProfile.of(packageName) != null || waitsForArtemis(packageName)

    private fun waitsForArtemis(packageName: String) = packageName == ArtemisSettings.PACKAGE && artemis?.isWaiting() == true

    suspend fun beforeLaunch(game: GameEntry) {
        val system = game.launchExtras[Emulation.EXTRA_SYSTEM]
        if (beforeLaunch(game.packageName, system) == EmulatorEdit.DONE && EmulatorProfile.of(game.packageName) == RetroArchProfile) overlays?.beforeLaunch(game)
    }

    /** [system]: the one of the game about to start, when it is known. */
    suspend fun beforeLaunch(packageName: String, system: String? = null): EmulatorEdit {
        if (waitsForArtemis(packageName)) return artemis?.set() ?: EmulatorEdit.NOT_SET_UP
        val profile = EmulatorProfile.of(packageName) ?: return EmulatorEdit.NOT_SET_UP
        val settingsPath = profile.settingsPath(packageName)
        val settings = settingsPath?.let { path -> (editor.read(listOf(path)) ?: return EmulatorEdit.FAILED).single() }
        if (profile == Armsx2Profile) {
            if (settingsPath == null || settings == null) return EmulatorEdit.NOT_SET_UP
            return editor.edit(packageName, listOf(settingsPath)) { texts -> texts[settingsPath]?.let { mapOf(settingsPath to armsx2(it)) }.orEmpty() }
        }
        val folder = profile.folder(packageName, settings?.let(::utf8), sdCard()) ?: return EmulatorEdit.NOT_SET_UP
        return when (profile) {
            DolphinCsProfile -> dolphin(packageName, folder)
            PpssppProfile -> edit(packageName, "$folder/ppsspp.ini") { vulkan(it, "Graphics", "GraphicsBackend", "3 (VULKAN)") }
            RetroArchProfile -> retroArch(packageName, folder, system)
            else -> EmulatorEdit.NOT_SET_UP
        }
    }

    private suspend fun edit(packageName: String, path: String, change: (String) -> String): EmulatorEdit =
        editor.edit(packageName, listOf(path)) { texts -> mapOf(path to change(texts[path].orEmpty())) }

    private suspend fun dolphin(packageName: String, folder: String): EmulatorEdit {
        val main = "$folder/Config/Dolphin.ini"
        val gameCube = "$folder/Config/GCPadNew.ini"
        val wii = "$folder/Config/WiimoteNew.ini"
        val pads = pads()
        return editor.edit(packageName, listOf(main, gameCube, wii)) { texts ->
            val ini = texts[main].orEmpty()
            // a controller in each port that has a player: 6 is GameCube's own; one of the player's choice stays
            val ports = pads?.players?.keys.orEmpty().map { "SIDevice${it - 1}" }
                .filter { (ConfigText.get(ini, CORE, it) ?: "0") == "0" }.associateWith { "6" }
            buildMap {
                put(main, vulkan(if (ports.isEmpty()) ini else ConfigText.set(ini, CORE, ports), CORE, "GFXBackend", "Vulkan"))
                if (pads != null) {
                    put(gameCube, DolphinPads.gameCube(texts[gameCube].orEmpty(), pads))
                    put(wii, DolphinPads.wii(texts[wii].orEmpty(), pads))
                }
            }
        }
    }

    private suspend fun retroArch(packageName: String, folder: String, system: String?): EmulatorEdit {
        val main = "$folder/retroarch.cfg"
        val cfg = (editor.read(listOf(main)) ?: return EmulatorEdit.FAILED).single()?.let(::utf8)
        // the game starts all the same when they couldn't be copied: its save is where it was
        if (cfg != null && !RetroArchSaves.isSet(cfg)) saves?.set(packageName)
        // where a core's options come from until it has a file of its own, which is there once it has run
        val shared = "$folder/retroarch-core-options.cfg"
        val flycast = RetroArchOptions.configFolders(cfg, folder).map { "$it/Flycast/Flycast.opt" }
        // in BIOS already, so it goes to the system's own folder there; one chosen elsewhere stays
        val files = RetroArchOptions.biosIn(cfg)?.takeIf { bios?.isInBios(it) == true }?.let { now -> system?.let { bios?.folderFor(it) }?.takeUnless { it.equals(now, ignoreCase = true) } }
        return editor.edit(packageName, listOf(main, shared) + flycast) { texts ->
            buildMap {
                // a core that can't draw with Vulkan still gets OpenGL from RetroArch (`driver_switch_enable`)
                val set = vulkan(texts[main].orEmpty(), null, "video_driver", "vulkan", quoted = true)
                put(main, if (files == null) set else ConfigText.set(set, null, mapOf("system_directory" to String(files.toByteArray(), Charsets.ISO_8859_1)), quoted = true))
                put(shared, memoryCards(texts[shared].orEmpty()))
                for (path in flycast) texts[path]?.let { put(path, memoryCards(it)) }
            }
        }
    }

    private fun vulkan(text: String, section: String?, key: String, value: String, quoted: Boolean = false): String =
        if (ConfigText.get(text, section, key).equals(value, ignoreCase = true)) text else ConfigText.set(text, section, mapOf(key to value), quoted)

    /** Flycast's Per-Game VMUs: shared by every game, they fill up and games stop saving (user, 2027-01-01). */
    private fun memoryCards(options: String): String =
        if (ConfigText.get(options, null, VMUS) == ALL_VMUS) options else ConfigText.set(options, null, mapOf(VMUS to ALL_VMUS), quoted = true)

    /** ARMSX2's own "renderer", in the JSON text it keeps its settings in; its software one is a choice for a game that needs it. */
    private fun armsx2(xml: String): String {
        val json = try {
            ConfigText.preference(xml, GLOBAL)?.let { JSONObject(utf8(it)) } ?: return xml
        } catch (_: JSONException) {
            return xml
        }
        if (json.optString("renderer", "auto") !in setOf("auto", "opengl")) return xml
        return ConfigText.setPreference(xml, GLOBAL, String(json.put("renderer", "vulkan").toString().toByteArray(), Charsets.ISO_8859_1))
    }

    private companion object {
        const val CORE = "Core"
        const val GLOBAL = "config.global"
        const val VMUS = "reicast_per_content_vmus"
        const val ALL_VMUS = "All VMUs"
    }
}
