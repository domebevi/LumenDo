package dev.odinportal.lumen.home.shell

import dev.odinportal.lumen.core.settings.UiSettings
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** What Settings > Back up saves: the settings as they are, the favourites and the hidden games. */
fun ShellController.currentBackup(): SettingsBackup {
    val prefs = deps.preferences
    return SettingsBackup(
        swapConfirmBack = prefs.swapConfirmBack.value,
        interfaceSounds = prefs.interfaceSounds.value,
        soundVolume = prefs.soundVolume.value,
        trailerSound = prefs.trailerSound.value,
        storeTrailers = prefs.storeTrailers.value,
        storeStartTab = prefs.storeStartTab.value,
        gameSongs = prefs.gameSongs.value,
        songsWithoutTrailers = prefs.songsWithoutTrailers.value,
        musicVolume = prefs.musicVolume.value,
        backgroundMusic = prefs.backgroundMusic.value,
        collectionOrder = prefs.collectionOrder.value,
        batterySaver = prefs.batterySaver.value,
        refreshPolicy = prefs.refreshPolicy.value,
        loadingScreen = prefs.loadingScreen.value,
        ui = deps.uiSettings.value,
        downloads = deps.mediaStorage.downloads.value,
        favourites = deps.library.games.value.filter { it.isFavourite }.map { it.id }.toSet(),
        hidden = deps.libraryActions.hiddenGames.value.map { it.id }.toSet(),
        emulators = deps.libraryActions.emulatorChoices.value,
        collections = collections.all.value,
        parentalPin = deps.parentalPin.read(),
        retroAchievementsUser = deps.retro.backupUsername(),
    )
}

/** Settings > Back up settings: a file where the user picks. */
fun ShellController.backUpSettings() {
    val name = "LumenDo-backup-${java.time.LocalDate.now()}.json"
    deps.scope.launch {
        val history = runCatching { deps.playHistory.backUp() }.getOrDefault(emptyList())
        val opened = deps.backupFiles.save(name, currentBackup().copy(playHistory = history).toJson()) { written ->
            if (written) showNotice("Settings backed up", "", NoticeKind.DONE) else showNotice("Nothing saved", "")
        }
        if (!opened) showNotice("No file picker", "")
    }
}

/**
 * LumenDo: Folders > Auto backup: once a day, the same backup as Back up settings written to the games folder's
 * `lumendo` folder. [now] true writes it whatever the day (the switch just turned on); a notice only then.
 */
fun ShellController.autoBackupIfDue(now: Boolean = false) {
    val today = java.time.LocalDate.now().toString()
    if (!now && !autoBackupDue(deps.uiSettings.value, today)) return
    deps.scope.launch {
        val history = runCatching { deps.playHistory.backUp() }.getOrDefault(emptyList())
        val written = runCatching { deps.libraryActions.writeToGamesFolder(AUTO_BACKUP_FILE, currentBackup().copy(playHistory = history).toJson()) }
            .getOrDefault(false)
        if (written) updateSettings { it.copy(autoBackupDay = today) }
        if (now) {
            if (written) showNotice("Settings backed up", "lumendo/$AUTO_BACKUP_FILE", NoticeKind.DONE) else showNotice("Couldn't back up", "Choose the games folder again.")
        }
    }
}

/** Settings > Restore settings: a backup file's settings, favourites and hidden games, applied now. */
fun ShellController.restoreSettings() {
    val opened = deps.backupFiles.open { text ->
        if (text == null) return@open
        val backup = try {
            SettingsBackup.fromJson(text, currentBackup())
        } catch (e: org.json.JSONException) {
            showNotice("Not a LumenDo backup", "")
            return@open
        } catch (e: IllegalArgumentException) {
            showNotice("Not a LumenDo backup", "")
            return@open
        }
        applyBackup(backup)
    }
    if (!opened) showNotice("No file picker", "")
}

fun ShellController.applyBackup(backup: SettingsBackup) {
    val prefs = deps.preferences
    prefs.setSwapConfirmBack(backup.swapConfirmBack)
    prefs.setInterfaceSounds(backup.interfaceSounds)
    prefs.setSoundVolume(backup.soundVolume)
    prefs.setTrailerSound(backup.trailerSound)
    prefs.setStoreTrailers(backup.storeTrailers)
    prefs.setStoreStartTab(backup.storeStartTab)
    prefs.setGameSongs(backup.gameSongs)
    prefs.setSongsWithoutTrailers(backup.songsWithoutTrailers)
    prefs.setMusicVolume(backup.musicVolume)
    prefs.setBackgroundMusic(backup.backgroundMusic)
    prefs.setCollectionOrder(backup.collectionOrder)
    prefs.setBatterySaver(backup.batterySaver)
    prefs.setRefreshPolicy(backup.refreshPolicy)
    prefs.setLoadingScreen(backup.loadingScreen)
    collections.replaceAll(backup.collections)
    parental.restorePin(backup.parentalPin)
    deps.scope.launch {
        deps.uiSettingsRepository.update { backup.ui }
        backup.downloads?.let { saved -> deps.mediaStorage.update { saved } }
        val games = deps.library.games.value
        games.forEach { game ->
            val wanted = game.id in backup.favourites
            if (game.isFavourite != wanted) deps.libraryActions.setFavourite(game.id, wanted)
        }
        val hiddenNow = deps.libraryActions.hiddenGames.value.map { it.id }.toSet()
        val known = games.map { it.id }.toSet() + hiddenNow
        (backup.hidden - hiddenNow).filter { it in known }.forEach { deps.libraryActions.setHidden(it, true) }
        (hiddenNow - backup.hidden).forEach { deps.libraryActions.setHidden(it, false) }
        if (backup.emulators != deps.libraryActions.emulatorChoices.value) deps.libraryActions.setEmulatorChoices(backup.emulators)
        backup.retroAchievementsUser?.let { deps.retro.restoreUsername(it) }
        if (backup.playHistory.isNotEmpty()) runCatching { deps.playHistory.restore(backup.playHistory) }
        showNotice("Settings restored", "", NoticeKind.DONE)
    }
}

/** LumenDo: the automatic backup's file, replaced each day. */
const val AUTO_BACKUP_FILE = "LumenDo-backup.json"

/** LumenDo: whether today's automatic backup is still to write. */
internal fun autoBackupDue(settings: dev.odinportal.lumen.core.settings.UiSettings, today: String): Boolean =
    settings.autoBackup && settings.autoBackupDay != today
