package dev.odinportal.lumen.home.screens

import dev.odinportal.lumen.core.pchost.PcHostState
import dev.odinportal.lumen.core.romm.RomMState
import dev.odinportal.lumen.home.ui.SettingsItem

/** LumenDo: rows that open a server's own screen from Settings > Connections and Platforms (user, 2026-12-17). */
object ConnectionSettingsKeys {
    const val ROMM = "connections:romm"
    const val STREAMING = "platforms:streaming"
}

internal const val ROMM_ABOUT = "Covers, videos, backgrounds and game info come from RomM first."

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

internal fun rommItem(romm: RomMState, open: () -> Unit): SettingsItem = SettingsItem.Action(
    key = ConnectionSettingsKeys.ROMM,
    label = "RomM Server",
    about = ROMM_ABOUT,
    onActivate = open,
    trailingText = rommStatus(romm),
)

internal fun streamingItem(pc: PcHostState, open: () -> Unit): SettingsItem = SettingsItem.Action(
    key = ConnectionSettingsKeys.STREAMING,
    label = "Streaming (Moonlight)",
    onActivate = open,
    trailingText = streamingStatus(pc),
)
