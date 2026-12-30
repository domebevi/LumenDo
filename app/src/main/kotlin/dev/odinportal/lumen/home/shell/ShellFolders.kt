package dev.odinportal.lumen.home.shell

import dev.odinportal.lumen.home.sound.UiSound
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import dev.odinportal.lumen.core.emulators.EmulatorSettings
import dev.odinportal.lumen.core.library.SafLocation
import androidx.core.net.toUri
import dev.odinportal.lumen.home.screens.treeFolderLabel
import kotlinx.coroutines.flow.first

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

/** LumenDo: picks [system]'s own games folder; the picker opens on the one in use, else the ROMs folder. */
fun ShellController.pickPlatformFolder(system: String) {
    val start = (deps.libraryActions.platformFolders.value.chosen[system] ?: deps.libraryActions.romsFolder.value)?.let(::pickerStart)
    pickFolder(start, refresh = false) { treeUri -> deps.libraryActions.setPlatformFolder(system, treeUri) }
}

/** LumenDo: [system]'s games come from the folder named for it in the ROMs folder again. */
fun ShellController.clearPlatformFolder(system: String) {
    sounds.play(UiSound.CONFIRM)
    runLibraryAction("Couldn't change the folder") { deps.libraryActions.setPlatformFolder(system, null) }
}

/** LumenDo: whether each platform's folder is found by its name in the ROMs folder. */
fun ShellController.setAutoPlatformFolders(on: Boolean) {
    runLibraryAction("Couldn't change the folders") { deps.libraryActions.setAutoPlatformFolders(on) }
}

/** LumenDo: the folder with Roms, Systems and BIOS inside: one choice for the three (user, 2026-12-30). */
fun ShellController.pickMainFolder() = pickSuggested({ deps.libraryActions.suggestedMainFolder() }, successSound = false) { treeUri ->
    val setup = deps.libraryActions.setMainFolder(treeUri)
    val (title, body) = mainFolderNotice(setup)
    showNotice(title, body, if (setup.any) NoticeKind.DONE else NoticeKind.ALERT)
}

/** LumenDo: what choosing the main folder found: a title and a line. */
internal fun mainFolderNotice(setup: dev.odinportal.lumen.core.library.MainFolderSetup): Pair<String, String> {
    if (!setup.any) return "Nothing found there" to "It needs a Roms, Systems or BIOS folder inside."
    val folders = listOf("Roms" to setup.roms, "Systems" to setup.systems, "BIOS" to setup.bios)
    val missing = folders.filterNot { it.second }.joinToString(", ") { it.first }
    return "Found ${folders.filter { it.second }.joinToString(", ") { it.first }}" to if (missing.isEmpty()) "" else "Not there: $missing."
}

/** LumenDo: the Systems folder (a folder per emulator); the picker opens on the one beside Roms, else the one in use. */
fun ShellController.pickSavesFolder() = pickSuggested(
    { deps.libraryActions.suggestedSystemsFolder() ?: (deps.libraryActions.savesFolder.value ?: deps.libraryActions.romsFolder.value)?.let(::pickerStart) },
) { treeUri -> deps.libraryActions.setSavesFolder(treeUri) }

fun ShellController.pickBiosFolder() = pickSuggested(
    { (deps.libraryActions.biosFolder.value?.let(::pickerStart)) ?: deps.libraryActions.suggestedBiosFolder() ?: deps.libraryActions.romsFolder.value?.let(::pickerStart) },
) { treeUri -> deps.libraryActions.setBiosFolder(treeUri) }

private fun ShellController.pickSuggested(start: suspend () -> String?, successSound: Boolean = true, store: suspend (String) -> Unit) {
    sounds.play(UiSound.CONFIRM)
    deps.scope.launch {
        val initial = try {
            start()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        pickFolder(initial, refresh = false, sound = false, successSound = successSound, store = store)
    }
}

fun ShellController.clearSavesFolder() {
    sounds.play(UiSound.CONFIRM)
    runLibraryAction("Couldn't clear the folder") { deps.libraryActions.clearSavesFolder() }
}

/** LumenDo: picks [system]'s own saves folder (Dolphin's GC folder, say); opens on [emulators] (a path), else the one in use, else the Systems folder. */
fun ShellController.pickPlatformSavesFolder(system: String, emulators: String? = null) {
    val start = emulators?.let(EmulatorSettings::pickerStart)?.toString()
        ?: deps.libraryActions.saveFolders.value.chosen[system]?.let(::pickerStart)
        ?: deps.libraryActions.savesFolder.value?.let(::pickerStart)
    pickFolder(start, refresh = false) { treeUri -> deps.libraryActions.setPlatformSavesFolder(system, treeUri) }
}

/**
 * LumenDo: a platform without a saves folder takes the one its emulator keeps them in ([path]), when it is inside the
 * Systems, Roms or main folder. Not while its saves sync: the folder isn't changed under them.
 */
internal suspend fun ShellController.useEmulatorSavesFolder(system: String, path: String) {
    val actions = deps.libraryActions
    val folders = actions.saveFolders.value
    if (system in folders.chosen || system in deps.saveSync.systems.value) return
    if (folders.auto && system in actions.saveFolderNames()) return
    val folder = listOfNotNull(actions.savesFolder.value, actions.romsFolder.value, actions.mainFolder.value)
        .firstNotNullOfOrNull { EmulatorSettings.folderInside(it.toUri(), path) } ?: return
    try {
        actions.setPlatformSavesFolder(system, folder.toString())
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        // not there yet, or no access: the page keeps saying Not set
    }
}

fun ShellController.clearPlatformSavesFolder(system: String) {
    sounds.play(UiSound.CONFIRM)
    runLibraryAction("Couldn't change the folder") { deps.libraryActions.setPlatformSavesFolder(system, null) }
}

fun ShellController.setAutoSaveFolders(on: Boolean) {
    runLibraryAction("Couldn't change the folders") { deps.libraryActions.setAutoSaveFolders(on) }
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
