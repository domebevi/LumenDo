package dev.odinportal.lumen.home.shell

import dev.odinportal.lumen.core.library.GameCopies
import dev.odinportal.lumen.core.library.GameEntry
import dev.odinportal.lumen.home.sound.UiSound
import dev.odinportal.lumen.home.ui.LumenIcon
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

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
    val before = deps.drive.state.value.connected
    deps.scope.launch {
        val problem = deps.drive.connect()
        if (problem != null) {
            showNotice("Google Drive", problem)
            return@launch
        }
        if (deps.romm.state.value.address == null) deps.saveSync.setPlace(dev.odinportal.lumen.core.saves.SaveServer.DRIVE)
        showNotice("Google Drive connected", "", NoticeKind.DONE)
        if (!before) askToSyncAll(dev.odinportal.lumen.core.saves.SaveServer.DRIVE)
    }
}

/**
 * LumenDo (user, 2027-01-02): just connected to [place], whether every platform's saves sync with it. When they sync with
 * the other one now, the question says that it changes; "Not now" leaves everything as it is.
 */
fun ShellController.askToSyncAll(place: String) {
    val name = dev.odinportal.lumen.core.saves.SaveServer.nameOf(place)
    val now = deps.saveSync.place.value
    val other = when (now) {
        dev.odinportal.lumen.core.saves.SaveServer.ROMM -> deps.romm.state.value.address != null
        dev.odinportal.lumen.core.saves.SaveServer.DRIVE -> deps.drive.state.value.connected
        else -> false
    } && now != place && deps.saveSync.systems.value.isNotEmpty()
    // already on for every platform and back with the place it had: there is nothing to ask
    if (deps.saveSync.all.value && !other && now != dev.odinportal.lumen.core.saves.SaveServer.NOWHERE) return
    openDialog(
        ShellDialog(
            icon = LumenIcon.REFRESH,
            title = "Sync your saves with $name?",
            body = if (other) {
                "On every platform, instead of ${dev.odinportal.lumen.core.saves.SaveServer.nameOf(now)}. The saves there stay."
            } else {
                "On every platform. You can turn one off on its page in Games."
            },
            yesLabel = "Sync all",
            noLabel = "Not now",
            warning = false,
            widthSu = ShellDialog.WIDTH,
            unasked = true,
            onYes = {
                sounds.play(UiSound.CONFIRM)
                deps.scope.launch {
                    deps.saveSync.setPlace(place)
                    deps.saveSync.setAll(true)
                }
            },
            onNo = { sounds.play(UiSound.BACK) },
        ),
    )
}

/** LumenDo: Settings > Connections > Sync every platform. */
fun ShellController.setSaveSyncAll(on: Boolean) {
    deps.scope.launch { deps.saveSync.setAll(on) }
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
        val (title, body, kind) = sentNotice(deps.saveSync.sendAll(system), dev.odinportal.lumen.core.saves.SaveServer.nameOf(deps.saveSync.place.value))
        showNotice(title, body, kind)
    }
}

/** LumenDo: every game of [system] takes the saves kept there now (this device's are backed up first). */
fun ShellController.getPlatformSaves(system: String) {
    sounds.play(UiSound.CONFIRM)
    showNotice("Getting saves", "", NoticeKind.INFO)
    deps.scope.launch {
        val (title, body, kind) = gotNotice(deps.saveSync.getAll(system), dev.odinportal.lumen.core.saves.SaveServer.nameOf(deps.saveSync.place.value))
        showNotice(title, body, kind)
    }
}

private fun gamesCount(n: Int) = if (n == 1) "1 game" else "$n games"

/** What Send saves says: the check only when something went, else why nothing did. [place]: RomM or Google Drive. */
internal fun sentNotice(moved: dev.odinportal.lumen.core.saves.SavesMoved, place: String): Triple<String, String, NoticeKind> {
    val problem = moved.problem
    val rest = when {
        moved.differ > 0 -> "$place has other saves for ${gamesCount(moved.differ)}"
        moved.tooBig > 0 -> "Too big to sync: ${gamesCount(moved.tooBig)}"
        moved.unmatched > 0 -> if (moved.games > 0) "For the others, play and save once" else "Play and save once in each game first"
        moved.absent > 0 -> "${gamesCount(moved.absent)} not on $place"
        else -> null
    }
    return when {
        problem != null -> Triple(if (moved.games > 0) "Only some saves sent" else "Saves not sent", problem, NoticeKind.ALERT)
        moved.games > 0 -> Triple("Saves sent", listOfNotNull(gamesCount(moved.games), rest).joinToString(". "), NoticeKind.DONE)
        else -> Triple("No saves sent", rest ?: "No saves found", NoticeKind.INFO)
    }
}

/** What Get saves says, as [sentNotice]. */
internal fun gotNotice(moved: dev.odinportal.lumen.core.saves.SavesMoved, place: String): Triple<String, String, NoticeKind> {
    val problem = moved.problem
    return when {
        problem != null -> Triple(if (moved.games > 0) "Only some saves fetched" else "Saves not fetched", problem, NoticeKind.ALERT)
        moved.games > 0 -> Triple("Saves from $place", gamesCount(moved.games), NoticeKind.DONE)
        else -> Triple("No new saves", if (moved.tooBig > 0) "Too big to sync: ${gamesCount(moved.tooBig)}" else "", NoticeKind.INFO)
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
