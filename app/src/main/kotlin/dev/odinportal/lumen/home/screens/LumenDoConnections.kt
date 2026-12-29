package dev.odinportal.lumen.home.screens

import dev.odinportal.lumen.core.pchost.PcHostState
import dev.odinportal.lumen.core.romm.RomMState

/** What the RomM row says on its right: Not set, Not answering, or its games. */
internal fun rommStatus(romm: RomMState): String = when {
    romm.address == null -> "Not set"
    romm.error != null -> "Not answering"
    else -> romm.games?.let(::gamesLabel) ?: "Connected"
}

/** What the Streaming row says on its right: Not set, the PC offline, or the PC's name. */
internal fun streamingStatus(pc: PcHostState): String {
    val host = pc.host ?: return "Not set"
    return if (pc.reachable == false) PC_OFFLINE else host.name
}

/** LumenDo (user, 2026-12-17): the wallpaper's rows show only when the home's background is the wallpaper, not the game's art. */
internal fun showsWallpaperRows(ui: dev.odinportal.lumen.core.settings.UiSettings): Boolean =
    ui.homeBackground == dev.odinportal.lumen.core.settings.HomeBackground.BACKGROUND_ONLY
