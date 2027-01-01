package dev.odinportal.lumen.home.shell

import dev.odinportal.lumen.home.sound.UiSound
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import dev.odinportal.lumen.core.emulators.EmulatorEdit
import dev.odinportal.lumen.core.library.Emulation
import dev.odinportal.lumen.core.library.SafLocation
import androidx.core.net.toUri
import dev.odinportal.lumen.home.screens.emulatorEditNotice
import dev.odinportal.lumen.home.screens.treeFolderLabel

/**
 * Lumen's library folder in one action ([dev.odinportal.lumen.core.library.LibraryFolders]): with it already granted,
 * sources without a folder get theirs at once; otherwise the picker opens on the suggested folder (`Documents/Lumen`,
 * made ready), so Use this folder and Allow are all it takes.
 */
fun ShellController.setUpLibraryFolder() {
    sounds.play(UiSound.CONFIRM)
    deps.scope.launch {
        val reused = try {
            deps.libraryActions.useLibraryFolder()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        if (reused != null) {
            deps.libraryActions.libraryFolder.value?.let(::libraryFolderReady)
            refreshLibrary()
        } else {
            pickLibraryFolderAt(deps.libraryActions.suggestedLibraryFolder())
        }
    }
}

/** Settings' Library folder row: always the picker, on the current library folder or the suggested one. */
fun ShellController.pickLibraryFolder() {
    sounds.play(UiSound.CONFIRM)
    deps.scope.launch {
        val current = deps.libraryActions.libraryFolder.value
        pickLibraryFolderAt(current?.let(::pickerStart) ?: deps.libraryActions.suggestedLibraryFolder())
    }
}

private fun ShellController.pickLibraryFolderAt(initialUri: String?) {
    pickFolder(initialUri, sound = false, successSound = false) { treeUri ->
        deps.libraryActions.setLibraryFolder(treeUri)
        libraryFolderReady(treeUri)
    }
}

private fun ShellController.libraryFolderReady(libraryFolder: String) {
    showNotice(treeFolderLabel(libraryFolder), "Library folder ready", NoticeKind.DONE)
}

fun ShellController.clearLibraryFolder() {
    sounds.play(UiSound.CONFIRM)
    runLibraryAction("Couldn't clear the folder") { deps.libraryActions.clearLibraryFolder() }
}

/** GameNative's Frontend Sync folder by hand; the picker opens on the current one, else the library folder. */
fun ShellController.pickGameNativeFolder() {
    pickSourceFolder(deps.libraryActions.gameNativeFolder.value) { treeUri -> deps.libraryActions.setGameNativeSyncFolder(treeUri) }
}

fun ShellController.pickDroidDeckFolder() {
    pickSourceFolder(deps.libraryActions.droidDeckFolder.value) { treeUri -> deps.libraryActions.setDroidDeckFolder(treeUri) }
}

fun ShellController.clearDroidDeckFolder() {
    sounds.play(UiSound.CONFIRM)
    runLibraryAction("Couldn't clear the folder") { deps.libraryActions.clearDroidDeckFolder() }
}

fun ShellController.clearGameNativeFolder() {
    sounds.play(UiSound.CONFIRM)
    runLibraryAction("Couldn't clear the folder") { deps.libraryActions.clearGameNativeSyncFolder() }
}

/** The ROMs folder: a folder per system (nes, snes, psx...), ES-DE's layout; the picker opens on an ES-DE folder found. */
fun ShellController.pickRomsFolder() {
    sounds.play(UiSound.CONFIRM)
    deps.scope.launch {
        val initial = deps.libraryActions.romsFolder.value?.let(::pickerStart)
            ?: deps.libraryActions.suggestedRomsFolder()
            ?: deps.libraryActions.libraryFolder.value?.let(::pickerStart)
        pickFolder(initial, sound = false) { treeUri -> deps.libraryActions.setRomsFolder(treeUri) }
    }
}

fun ShellController.clearRomsFolder() {
    sounds.play(UiSound.CONFIRM)
    runLibraryAction("Couldn't clear the folder") { deps.libraryActions.clearRomsFolder() }
}

/** LumenDo: Settings > Folders > Steam: DroidDeck's folder is `steam` in the games folder, made when missing. */
fun ShellController.useSteamFolder() {
    sounds.play(UiSound.CONFIRM)
    deps.scope.launch {
        val result = try {
            deps.libraryActions.useSteamFolder()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            dev.odinportal.lumen.core.library.SteamFolderResult.CANT_CREATE
        }
        val notice = steamFolderNotice(result)
        showNotice(notice.first, notice.second, if (result == dev.odinportal.lumen.core.library.SteamFolderResult.SET) NoticeKind.DONE else NoticeKind.ALERT)
    }
}

/** LumenDo: the SYSTEMS folder (a folder per emulator); the picker opens on the one beside ROMS, else the one in use. */
fun ShellController.pickSavesFolder() = pickSuggested(
    { deps.libraryActions.suggestedSystemsFolder() ?: (deps.libraryActions.savesFolder.value ?: deps.libraryActions.romsFolder.value)?.let(::pickerStart) },
) { treeUri -> deps.libraryActions.setSavesFolder(treeUri) }

fun ShellController.pickBiosFolder() = pickSuggested(
    { (deps.libraryActions.biosFolder.value?.let(::pickerStart)) ?: deps.libraryActions.suggestedBiosFolder() ?: deps.libraryActions.romsFolder.value?.let(::pickerStart) },
) { treeUri ->
    deps.libraryActions.setBiosFolder(treeUri)
    // a folder per system, as ROMS has (user, 2027-01-01)
    deps.emulatorBios?.makeFolders()
}

private fun ShellController.pickSuggested(start: suspend () -> String?, store: suspend (String) -> Unit) {
    sounds.play(UiSound.CONFIRM)
    deps.scope.launch {
        val initial = try {
            start()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        pickFolder(initial, refresh = false, sound = false, store = store)
    }
}

fun ShellController.clearSavesFolder() {
    sounds.play(UiSound.CONFIRM)
    runLibraryAction("Couldn't clear the folder") { deps.libraryActions.clearSavesFolder() }
}

/** LumenDo: writes the SYSTEMS and BIOS folders in [packageName]'s own settings; [done] once it has been tried. */
internal fun ShellController.setEmulatorFolders(packageName: String, done: () -> Unit) {
    val systems = deps.systemsFolder ?: return
    val name = Emulation.emulatorName(packageName)
    sounds.play(UiSound.CONFIRM)
    deps.scope.launch {
        val result = try {
            systems.apply(packageName)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            EmulatorEdit.FAILED
        }
        val problem = emulatorEditNotice(result, name)
        if (problem == null) showNotice("$name is set", "It uses your folders from now on.", NoticeKind.DONE) else showNotice(problem.first, problem.second)
        done()
    }
}

/** LumenDo: makes [packageName]'s folder in SYSTEMS; [done] once it has been tried. */
internal fun ShellController.makeEmulatorFolders(packageName: String, done: () -> Unit) {
    val systems = deps.systemsFolder ?: return
    sounds.play(UiSound.CONFIRM)
    deps.scope.launch {
        if (!systems.makeFolders(packageName)) showNotice("Couldn't make the folder", "Choose SYSTEMS again in Folders, and allow access.")
        done()
    }
}

/**
 * The picker opens on the source's folder, else the library folder, else the one Lumen suggests (`Documents/Lumen`,
 * holding a folder per source app): Reddit, 2026-12-08, players lost between DroidDeck's folder and Lumen's.
 */
private fun ShellController.pickSourceFolder(current: String?, store: suspend (String) -> Unit) {
    val stored = (current ?: deps.libraryActions.libraryFolder.value)?.let(::pickerStart)
    if (stored != null) {
        pickFolder(stored, store = store)
        return
    }
    sounds.play(UiSound.CONFIRM)
    deps.scope.launch {
        val suggested = runCatching { deps.libraryActions.suggestedLibraryFolder() }.getOrNull()
        pickFolder(suggested, sound = false, store = store)
    }
}

/** Where the picker opens to show a stored folder; null for one it can't name. */
private fun ShellController.pickerStart(location: String): String? =
    runCatching { SafLocation.pickerStart(location.toUri()).toString() }.getOrNull()

internal fun ShellController.pickFolder(
    initialUri: String? = null,
    refresh: Boolean = true,
    sound: Boolean = true,
    successSound: Boolean = true,
    store: suspend (String) -> Unit,
) {
    if (sound) sounds.play(UiSound.CONFIRM)
    val opened = deps.folderPicker.pickFolder(initialUri) { treeUri ->
        runLibraryAction("Couldn't use that folder") {
            store(treeUri)
            if (successSound) sounds.play(UiSound.SUCCESS)
            if (refresh) refreshLibrary()
        }
    }
    if (!opened) showNotice("No folder picker", "")
}

/** LumenDo: what Settings > Folders > Steam says after it ran: a title and a line. */
internal fun steamFolderNotice(result: dev.odinportal.lumen.core.library.SteamFolderResult): Pair<String, String> = when (result) {
    dev.odinportal.lumen.core.library.SteamFolderResult.SET -> "Steam folder ready" to "In DroidDeck, export Frontend files here."
    dev.odinportal.lumen.core.library.SteamFolderResult.NO_GAMES_FOLDER -> "Choose the games folder first" to ""
    dev.odinportal.lumen.core.library.SteamFolderResult.NO_ACCESS -> "Games folder not accessible" to "Choose it again."
    dev.odinportal.lumen.core.library.SteamFolderResult.CANT_CREATE -> "Couldn't make the steam folder" to "Choose the games folder again and allow access."
}
