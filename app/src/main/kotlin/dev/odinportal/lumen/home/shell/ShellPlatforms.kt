package dev.odinportal.lumen.home.shell

import dev.odinportal.lumen.core.library.GameCopies
import dev.odinportal.lumen.core.library.GameEntry
import dev.odinportal.lumen.home.sound.UiSound
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first

/**
 * Puts [gameId] in platform [platformId] (null: in none), out of any other; the one it left goes when no game is left
 * in it. A platform made empty in Settings > Platforms stays until it's deleted there.
 */
fun ShellController.setPlatform(gameId: String, platformId: String?) {
    val left = platforms.all.value.filter { it.id != platformId && it.holds(gameId) }.map { it.id }.toSet()
    platforms.all.value.forEach { platform -> platforms.setMember(platform.id, gameId, platform.id == platformId) }
    platforms.all.value.filter { it.id in left && it.gameIds.isEmpty() }.forEach { platforms.delete(it.id) }
}

/** The emulator for every ROM of the system [systemId]; null: the first installed. The library follows. */
fun ShellController.setSystemEmulator(systemId: String, packageName: String?) {
    runLibraryAction("Couldn't change the emulator") { deps.libraryActions.setSystemEmulator(systemId, packageName) }
}

/** Settings > Reset: every system back to its first installed emulator (each game's own choice stays). */
fun ShellController.clearSystemEmulators() {
    val choices = deps.libraryActions.emulatorChoices.value
    if (choices.systems.isEmpty()) return
    runLibraryAction("Couldn't change the emulator") { deps.libraryActions.setEmulatorChoices(choices.copy(systems = emptyMap())) }
}

/** The copy of [game] in the runner Play with chose for it (any of its copies' choice); null when none is there. */
fun ShellController.runnerCopy(game: GameEntry): GameEntry? {
    val copies = GameCopies.copiesOf(game, deps.library.games.value)
    val runners = deps.libraryActions.emulatorChoices.value.runners
    val chosen = copies.firstNotNullOfOrNull { runners[it.id] } ?: return null
    return copies.firstOrNull { dev.odinportal.lumen.core.library.PcRunners.runnerOf(it) == chosen }
}

/** Game options > Play with: [game] plays in the runner [packageName]; null: Play asks where again. */
fun ShellController.setGameRunner(game: GameEntry, packageName: String?) {
    val ids = GameCopies.copiesOf(game, deps.library.games.value).map { it.id }
    runLibraryAction("Couldn't change the runner") {
        deps.libraryActions.setEmulatorChoices(ids.fold(deps.libraryActions.emulatorChoices.value) { choices, id -> choices.withRunner(id, null) }.withRunner(game.id, packageName))
    }
}

/** [game]'s own emulator (Game options > Play with); null: its system's default. The library follows. */
fun ShellController.setGameEmulator(game: GameEntry, packageName: String?) {
    runLibraryAction("Couldn't change the emulator") { deps.libraryActions.setGameEmulator(game.id, packageName) }
}

/** Game options > Play with… > Use for all: [game]'s emulator becomes its system's default, and the game follows it. */
fun ShellController.useGameEmulatorForSystem(game: GameEntry, packageName: String) {
    val system = game.launchExtras[dev.odinportal.lumen.core.library.Emulation.EXTRA_SYSTEM] ?: return
    runLibraryAction("Couldn't change the emulator") {
        deps.libraryActions.setEmulatorChoices(deps.libraryActions.emulatorChoices.value.withSystemFromGame(game.id, system, packageName))
    }
}

/** LumenDo: whether [system]'s saves sync (user, 2026-12-20). */
fun ShellController.setSaveSync(system: String, on: Boolean) {
    deps.scope.launch { deps.saveSync.setOn(system, on) }
}

/** LumenDo: Settings > Connections > Sync saves with (user, 2026-12-29). */
fun ShellController.setSavesPlace(place: String) {
    deps.scope.launch { deps.saveSync.setPlace(place) }
}

/** LumenDo: Google's sign-in for the player's Drive; the saves go there from now on when no RomM server has them. */
fun ShellController.connectDrive() {
    sounds.play(UiSound.CONFIRM)
    deps.scope.launch {
        val problem = deps.drive.connect()
        if (problem != null) {
            showNotice("Google Drive", problem)
            return@launch
        }
        if (deps.romm.state.value.address == null) deps.saveSync.setPlace(dev.odinportal.lumen.core.saves.SaveServer.DRIVE)
        showNotice("Google Drive connected", "", NoticeKind.DONE)
    }
}

/** LumenDo: LumenDo's leave to use Drive given back; the saves there stay. */
fun ShellController.disconnectDrive() {
    deps.scope.launch {
        deps.drive.disconnect()
        if (deps.saveSync.place.value == dev.odinportal.lumen.core.saves.SaveServer.DRIVE) deps.saveSync.setPlace(dev.odinportal.lumen.core.saves.SaveServer.ROMM)
    }
}

/** LumenDo: every game of [system] with saves here sends them now. */
fun ShellController.sendPlatformSaves(system: String) {
    sounds.play(UiSound.CONFIRM)
    showNotice("Sending saves", "", NoticeKind.INFO)
    deps.scope.launch {
        val sent = deps.saveSync.sendAll(system)
        showNotice(if (sent == 0) "No saves sent" else "Saves sent", if (sent == 0) "" else "$sent ${if (sent == 1) "game" else "games"}", NoticeKind.DONE)
    }
}

/** LumenDo: every game of [system] takes the saves kept there now (this device's are backed up first). */
fun ShellController.getPlatformSaves(system: String) {
    sounds.play(UiSound.CONFIRM)
    showNotice("Getting saves", "", NoticeKind.INFO)
    deps.scope.launch {
        val got = deps.saveSync.getAll(system)
        showNotice(if (got == 0) "No new saves" else "Saves from ${dev.odinportal.lumen.core.saves.SaveServer.nameOf(deps.saveSync.place.value)}", if (got == 0) "" else "$got ${if (got == 1) "game" else "games"}", NoticeKind.DONE)
    }
}

/** LumenDo: [system]'s logo from a picture the player picks (user, 2026-12-20). */
fun ShellController.choosePlatformLogo(system: String) {
    sounds.play(UiSound.CONFIRM)
    val opened = deps.picturePicker.pickPicture { uri ->
        deps.scope.launch {
            if (deps.platformLogos.fromPicture(system, uri)) showNotice("Logo set", "", NoticeKind.DONE) else showNotice("Couldn't use the picture", "")
        }
    }
    if (!opened) showNotice("No picture picker", "")
}

/** LumenDo: [system]'s logo from the RomM server. */
fun ShellController.romMPlatformLogo(system: String) {
    sounds.play(UiSound.CONFIRM)
    deps.scope.launch {
        if (deps.platformLogos.fromRomM(system)) showNotice("Logo set", "", NoticeKind.DONE) else showNotice("No logo on your RomM server", "")
    }
}

fun ShellController.removePlatformLogo(system: String) {
    sounds.play(UiSound.CONFIRM)
    deps.scope.launch { deps.platformLogos.remove(system) }
}
