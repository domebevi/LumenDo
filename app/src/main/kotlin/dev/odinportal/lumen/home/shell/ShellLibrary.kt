package dev.odinportal.lumen.home.shell

import dev.odinportal.lumen.core.library.GameIds
import dev.odinportal.lumen.core.library.GameCopies
import dev.odinportal.lumen.core.library.GameEntry
import dev.odinportal.lumen.home.sound.UiSound
import dev.odinportal.lumen.home.ui.label
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first

/**
 * LumenDo: R3 held (user, 2026-12-19). The library is looked at again (new ROMs, games changed on RomM), and [game]'s
 * metadata, art and trailer are fetched again. Lumen fetches a game's metadata once, when it first shows up, and never
 * again on its own unless the fetch failed or the game changed on RomM: this is the way to ask for it.
 */
fun ShellController.refreshMetadata(game: GameEntry?) {
    sounds.play(UiSound.CONFIRM)
    refreshLibrary()
    if (game == null) {
        showNotice("Library", "Refreshing", NoticeKind.INFO)
        return
    }
    if (deps.mediaStorage.downloads.value?.allowed != true) {
        showNotice(game.title, "Media downloads are off", NoticeKind.INFO, art = tileArtOf(game))
        return
    }
    deps.metadata.requestIngest(listOf(game.id), force = true)
    showNotice(game.title, "Refreshing metadata", NoticeKind.INFO, art = tileArtOf(game))
}

/** [sound] null: the caller played its own (a switch in Game options plays Selene's Key). */
fun ShellController.setFavourite(game: GameEntry, favourite: Boolean, sound: UiSound? = UiSound.CONFIRM) {
    sound?.let(sounds::play)
    runLibraryAction("Couldn't update ${game.title}") { deps.libraryActions.setFavourite(game.id, favourite) }
}

/**
 * Game options > Show on home: a game left off the home stays in the library, Search and collections. It goes with its
 * other copies (one tile in All), and comes back with them.
 */
fun ShellController.setShownOnHome(game: GameEntry, shown: Boolean) {
    val current = deps.preferences.offHomeGames.value
    val copies = GameCopies.copiesOf(game, deps.library.games.value).mapTo(HashSet()) { it.id }
    deps.preferences.setOffHomeGames(
        when {
            shown -> current.filterNot { it in copies }
            current.any { it in copies } -> current
            else -> current + game.id
        },
    )
}

fun ShellController.setHidden(game: GameEntry, hidden: Boolean, sound: UiSound? = UiSound.CONFIRM) {
    sound?.let(sounds::play)
    runLibraryAction("Couldn't update ${game.title}") { deps.libraryActions.setHidden(game.id, hidden) }
}

/** The player's own name for [game] (Game options > Rename); a blank [name] gives the found name back. */
fun ShellController.renameGame(game: GameEntry, name: String) {
    runLibraryAction("Couldn't rename ${game.title}") { deps.libraryActions.setCustomTitle(game.id, name) }
}

/** Takes [game] out of the library (Game options > Remove from library); Settings > Hidden games puts it back. */
fun ShellController.removeFromLibrary(game: GameEntry) {
    runLibraryAction("Couldn't remove ${game.title}") { deps.libraryActions.setRemoved(game.id, true) }
}

/** Puts a removed game back in the library (Settings > Hidden games). */
fun ShellController.restoreToLibrary(game: GameEntry) {
    sounds.play(UiSound.CONFIRM)
    runLibraryAction("Couldn't restore ${game.title}") { deps.libraryActions.setRemoved(game.id, false) }
}

/** Apps' Y: [packageName] joins the games (any app: an emulator, a recomp), to be put in a platform from its options. */
fun ShellController.addAppAsGame(packageName: String, label: String) {
    deps.scope.launch {
        val id = deps.libraryActions.addAppAsGame(packageName)
        if (id == null) {
            showNotice(label, "Can't be opened", packageName = packageName)
        } else {
            // a pinned app made a game is a game from now on
            deps.preferences.pinnedApps.value.let { pinned -> if (id in pinned) deps.preferences.setPinnedApps(pinned - id) }
            sounds.play(UiSound.CONFIRM)
            showNotice(label, "Added to games", NoticeKind.DONE, packageName = packageName)
        }
    }
}

/**
 * Apps' Pin to home (a player on Reddit, #19): the app shows in Home's All, as a game's tile, without being a game (no
 * source tab, platform or game count has it). Its row is the one [addAppAsGame] makes, marked pinned first.
 */
fun ShellController.pinAppToHome(packageName: String, label: String) {
    val id = GameIds.android(packageName)
    val before = deps.preferences.pinnedApps.value
    if (id !in before) deps.preferences.setPinnedApps(before + id)
    deps.scope.launch {
        if (deps.libraryActions.addAppAsGame(packageName) == null) {
            deps.preferences.setPinnedApps(deps.preferences.pinnedApps.value - id)
            showNotice(label, "Can't be opened", packageName = packageName)
        } else {
            sounds.play(UiSound.CONFIRM)
            showNotice(label, "Pinned to home", NoticeKind.DONE, packageName = packageName)
        }
    }
}

/** Apps' (or the pinned tile's Game options') Unpin from home: the app leaves Home; play history is kept. */
fun ShellController.unpinAppFromHome(id: String, label: String, packageName: String? = null) {
    deps.scope.launch {
        deps.libraryActions.unpinApp(id)
        deps.preferences.setPinnedApps(deps.preferences.pinnedApps.value - id)
        sounds.play(UiSound.CONFIRM)
        showNotice(label, "Unpinned from home", NoticeKind.DONE, packageName = packageName)
    }
}

/** Opens the game's app (GameNative or DroidDeck) to install it, with the title copied for its search. */
fun ShellController.installInProvider(game: GameEntry) {
    if (openProviderToInstall(game)) navigator.back()
}

/**
 * Opens the app that installs [game] (GameNative for its Steam games). Lumen's service types the title into
 * GameNative's search; without it the title goes on the clipboard to paste.
 */
internal fun ShellController.openProviderToInstall(game: GameEntry): Boolean {
    sounds.play(UiSound.CONFIRM)
    // a game on the player's RomM server: downloaded into the ROMs folder, then it plays as any ROM there
    if (dev.odinportal.lumen.core.romm.RomMApi.isRomM(game.launchExtras)) {
        downloadFromRomM(game)
        return false
    }
    if (!deps.gameNativeDetection.searchesFor(game)) deps.systemActions.copyToClipboard("Game title", game.title)
    deps.gameNativeDetection.installRequested(game)
    val app = game.source.label()
    val pkg = deps.sourceApps.packageName(game.source)
    if (pkg != null && deps.systemActions.openApp(pkg)) return true
    showNotice(app, "Couldn't open")
    return false
}

private fun ShellController.downloadFromRomM(game: GameEntry) {
    if (rommDownload?.isActive == true) {
        showNotice(deps.romm.state.value.downloading ?: "RomM", "Still downloading")
        return
    }
    showNotice(game.title, "Downloading", NoticeKind.DONE, art = tileArtOf(game))
    rommDownload = deps.scope.launch {
        val failure = deps.romm.download(game)
        if (failure == null) {
            sounds.play(UiSound.SUCCESS)
            showNotice(game.title, "Downloaded", NoticeKind.DONE, art = tileArtOf(game))
            // LumenDo: a scan of its own, after any already running (that one may have listed the folder before the
            // file was there, and refreshLibrary would only have waited on it)
            try {
                deps.library.refresh()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                refreshLibrary()
            }
        } else {
            showNotice(game.title, "Couldn't download", art = tileArtOf(game))
        }
    }
}

internal fun ShellController.runLibraryAction(failureTitle: String, action: suspend () -> Unit) {
    deps.scope.launch {
        try {
            action()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            showNotice(failureTitle, "")
        }
    }
}
