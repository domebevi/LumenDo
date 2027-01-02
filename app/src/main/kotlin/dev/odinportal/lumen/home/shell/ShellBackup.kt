package dev.odinportal.lumen.home.shell

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.odinportal.lumen.core.backup.BackupArchive
import dev.odinportal.lumen.core.backup.GameMarks
import dev.odinportal.lumen.core.diagnostics.LumenLog
import dev.odinportal.lumen.core.settings.UiSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** What Settings > Back up saves: the settings as they are, the favourites and the hidden games. */
fun ShellController.currentBackup(): SettingsBackup {
    val prefs = deps.preferences
    return SettingsBackup(
        swapConfirmBack = prefs.swapConfirmBack.value,
        interfaceSounds = prefs.interfaceSounds.value,
        soundVolume = prefs.soundVolume.value,
        trailerSound = prefs.trailerSound.value,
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
        platforms = platforms.all.value,
        parentalPin = deps.parentalPin.read(),
        retroAchievementsUser = deps.retro.backupUsername(),
    )
}

/** LumenDo: the backup being saved or restored, and the one picked to restore. */
class BackupState {
    var saving by mutableStateOf(false)
        internal set
    var restoring by mutableStateOf(false)
        internal set
    var picked by mutableStateOf<PickedBackup?>(null)
        internal set
    val busy: Boolean get() = saving || restoring
}

/** Settings > System > Backups > Back up now: the ticked [parts] in a file where the user picks. */
fun ShellController.backUp(parts: Set<BackupPart>) {
    if (backups.busy || parts.isEmpty()) return
    val games = deps.gameBackup
    val withArt = BackupPart.ARTWORK in parts && games != null
    // with art it is a zip, text on its own otherwise
    val name = "LumenDo-backup-${java.time.LocalDate.now()}" + if (withArt) ".zip" else ".json"
    backups.saving = true
    val current = currentBackup()
    val opened = deps.backupFiles.save(
        name,
        write = { out ->
            val history = if (BackupPart.PLAY_TIME in parts) deps.playHistory.backUp() else emptyList()
            val text = BackupParts.only(current.copy(playHistory = history).toJson(), parts).toByteArray(Charsets.UTF_8)
            if (withArt) {
                val zip = ZipOutputStream(out.buffered(1 shl 16))
                zip.putNextEntry(ZipEntry(BackupArchive.TEXT))
                zip.write(text)
                zip.closeEntry()
                games.write(zip, videos = BackupPart.VIDEOS in parts, logos = platformLogoFiles())
                zip.finish()
                zip.flush()
            } else {
                out.write(text)
            }
        },
        done = { written ->
            backups.saving = false
            if (written) showNotice("Backup saved", name, NoticeKind.DONE) else showNotice("Nothing saved", "")
        },
    )
    if (!opened) {
        backups.saving = false
        showNotice("No file picker", "")
    }
}

private fun ShellController.platformLogoFiles(): Map<String, File> = deps.platformLogos.logos.value
    .mapNotNull { (system, uri) -> android.net.Uri.parse(uri).path?.let(::File)?.takeIf { it.isFile }?.let { system to it } }.toMap()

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

/** Settings > System > Backups > Restore: a backup file, whose page then says what is in it. Nothing changes yet. */
fun ShellController.pickBackup() {
    if (backups.busy) return
    val opened = deps.backupFiles.open { source ->
        source ?: return@open
        deps.scope.launch {
            showNotice("Opening the backup", "", NoticeKind.INFO, key = BACKUP_OPEN_NOTICE)
            try {
                backups.picked = withContext(Dispatchers.IO) { BackupParts.take(source) }
                notices.withdraw(BACKUP_OPEN_NOTICE)
                navigate(Destination.RestoreBackup)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                backupFailed("Couldn't open the backup", e)
            }
        }
    }
    if (!opened) showNotice("No file picker", "")
}

/** Says what went wrong, with the error's own name: the one thing that tells two failures apart in a report. */
private fun ShellController.backupFailed(title: String, e: Exception) {
    LumenLog.w("LumenBackup", title, (e.cause ?: e).toString())
    val words = (e as? BackupUnreadable)?.words ?: "It can't be read, or there isn't enough space."
    val kind = (e.cause ?: e.takeIf { it !is BackupUnreadable })?.javaClass?.simpleName
    showNotice(title, if (kind == null) words else "$words ($kind)", key = BACKUP_OPEN_NOTICE)
}

/** A backup being opened, and what went wrong with it in its place. */
private const val BACKUP_OPEN_NOTICE = "backup-open"

/** The ticked [parts] of [picked], applied now; what isn't ticked stays as it is on this device. */
fun ShellController.restoreBackup(picked: PickedBackup, parts: Set<BackupPart>) {
    val wanted = parts intersect picked.parts
    if (backups.busy || wanted.isEmpty()) return
    backups.restoring = true
    deps.scope.launch {
        try {
            val games = deps.gameBackup
            val before = currentBackup()
            val (text, found) = withContext(Dispatchers.IO) {
                BackupParts.read(picked.file).use { read ->
                    val text = BackupParts.only(read.text, wanted)
                    val backup = SettingsBackup.fromJson(text, before)
                    val marks = BackupParts.gamesIn(backup, wanted).associateWith { id ->
                        val marked = BackupPart.FAVOURITES in wanted
                        GameMarks(favourite = marked && id in backup.favourites, hidden = marked && id in backup.hidden)
                    }
                    val archive = read.archive.takeIf { BackupPart.ARTWORK in wanted }
                    text to games?.restore(archive, BackupPart.VIDEOS in wanted, marks) { system, logo ->
                        deps.platformLogos.fromPicture(system, android.net.Uri.fromFile(logo).toString())
                    }
                }
            }
            // read again over what is set now: the art may have taken minutes, and what isn't ticked stays as it is
            val backup = SettingsBackup.fromJson(text, currentBackup()).withIds(found.orEmpty())
            applyNow(backup)
            applyToLibrary(backup)
            // done with the copy: the page goes back by itself
            backups.picked = null
            withContext(Dispatchers.IO) { picked.file.delete() }
            val waiting = games?.waiting?.value ?: 0
            showNotice("Backup restored", if (waiting > 0) waitingGames(waiting) else "", NoticeKind.DONE)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            backupFailed("Couldn't restore", e)
        } finally {
            backups.restoring = false
        }
    }
}

internal fun waitingGames(count: Int): String =
    if (count == 1) "1 game isn't on this device yet." else "$count games aren't on this device yet."

/** The games a restored backup waits for, once a rescan finds them: their art, play time and places in the collections. */
internal suspend fun ShellController.placeWaitingGames() {
    val ids = deps.gameBackup?.placeWaiting().orEmpty()
    if (ids.all { it.key == it.value }) return
    collections.replaceAll(collections.all.value.withIds(ids))
    platforms.replaceAll(platforms.all.value.withIds(ids))
    val choices = deps.libraryActions.emulatorChoices.value
    val moved = choices.copy(games = choices.games.mapKeys { ids[it.key] ?: it.key }, runners = choices.runners.mapKeys { ids[it.key] ?: it.key })
    if (moved != choices) deps.libraryActions.setEmulatorChoices(moved)
}

fun ShellController.applyBackup(backup: SettingsBackup) {
    applyNow(backup)
    deps.scope.launch {
        applyToLibrary(backup)
        showNotice("Settings restored", "", NoticeKind.DONE)
    }
}

private fun ShellController.applyNow(backup: SettingsBackup) {
    val prefs = deps.preferences
    prefs.setSwapConfirmBack(backup.swapConfirmBack)
    prefs.setInterfaceSounds(backup.interfaceSounds)
    prefs.setSoundVolume(backup.soundVolume)
    prefs.setTrailerSound(backup.trailerSound)
    prefs.setGameSongs(backup.gameSongs)
    prefs.setSongsWithoutTrailers(backup.songsWithoutTrailers)
    prefs.setMusicVolume(backup.musicVolume)
    prefs.setBackgroundMusic(backup.backgroundMusic)
    prefs.setCollectionOrder(backup.collectionOrder)
    prefs.setBatterySaver(backup.batterySaver)
    prefs.setRefreshPolicy(backup.refreshPolicy)
    prefs.setLoadingScreen(backup.loadingScreen)
    collections.replaceAll(backup.collections)
    platforms.replaceAll(backup.platforms)
    parental.restorePin(backup.parentalPin)
}

private suspend fun ShellController.applyToLibrary(backup: SettingsBackup) {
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
}

/** LumenDo: the automatic backup's file, replaced each day. */
const val AUTO_BACKUP_FILE = "LumenDo-backup.json"

/** LumenDo: whether today's automatic backup is still to write. */
internal fun autoBackupDue(settings: dev.odinportal.lumen.core.settings.UiSettings, today: String): Boolean =
    settings.autoBackup && settings.autoBackupDay != today
