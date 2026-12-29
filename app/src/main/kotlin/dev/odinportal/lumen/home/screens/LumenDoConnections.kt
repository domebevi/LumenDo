package dev.odinportal.lumen.home.screens

import dev.odinportal.lumen.core.library.Emulation
import dev.odinportal.lumen.core.pchost.PcHostState
import dev.odinportal.lumen.core.retro.EmulatorLogin
import dev.odinportal.lumen.core.retro.EmulatorLoginsState
import dev.odinportal.lumen.core.romm.RomMState
import dev.odinportal.lumen.home.shell.Destination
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

/** LumenDo (user, 2026-12-17): the wallpaper's rows show only when the home's background is the wallpaper, not the game's art. */
internal fun showsWallpaperRows(ui: dev.odinportal.lumen.core.settings.UiSettings): Boolean =
    ui.homeBackground == dev.odinportal.lumen.core.settings.HomeBackground.BACKGROUND_ONLY

/** LumenDo (user, 2026-12-29): each emulator the RetroAchievements login goes to, and how it went; none before the password. */
internal fun emulatorLoginFacts(state: EmulatorLoginsState): List<Pair<String, String>> =
    if (!state.hasToken) emptyList() else state.emulators.map { (name, login) -> Emulation.emulatorName(name) to emulatorLoginLabel(login) }

internal fun emulatorLoginLabel(login: EmulatorLogin): String = when (login) {
    EmulatorLogin.SIGNED_IN -> "Signed in"
    EmulatorLogin.WAITING -> "At its next game"
    EmulatorLogin.OPEN -> "Open: close it first"
    EmulatorLogin.NOT_SET_UP -> "Open it once first"
    EmulatorLogin.FAILED -> "Couldn't sign in"
}

/** Null where there is no emulator Lumen can sign in (none installed, or no root service on the device). */
internal fun emulatorLoginButton(state: EmulatorLoginsState, open: (Destination) -> Unit, send: () -> Unit): PaneButton? = when {
    state.emulators.isEmpty() -> null
    !state.hasToken -> PaneButton("emulators", "Sign in emulators", { open(Destination.EmulatorSignIn) })
    state.working -> PaneButton("emulators", "Signing in", {})
    else -> PaneButton("emulators", "Sign in emulators again", send)
}
