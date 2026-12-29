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

