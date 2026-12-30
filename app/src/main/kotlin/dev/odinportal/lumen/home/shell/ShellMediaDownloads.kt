package dev.odinportal.lumen.home.shell

import dev.odinportal.lumen.home.screens.DownloadSettingsKeys
import dev.odinportal.lumen.core.settings.MediaConsent
import dev.odinportal.lumen.core.settings.MediaDownloads
import dev.odinportal.lumen.core.settings.TrailerCacheSize
import dev.odinportal.lumen.home.sound.UiSound
import dev.odinportal.lumen.home.ui.LumenIcon
import dev.odinportal.lumen.home.ui.label
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import java.util.Locale

/**
 * Selene's "Download game media?" (GamesSetup.Question): what is downloaded with rough sizes, a switch for art and
 * one for trailers, Download or Not now. [unasked] when it comes up on its own on the first home with games.
 */
fun ShellController.askMediaDownloads(unasked: Boolean) {
    val current = deps.mediaStorage.downloads.value ?: return
    if (current.allowed) return
    openDialog(
        ShellDialog(
            icon = LumenIcon.INSTALL,
            title = "Download game media?",
            body = "Art, details and trailers from Steam, IGDB, RAWG and SteamGridDB.",
            yesLabel = "Download",
            noLabel = "Not now",
            warning = false,
            widthSu = ShellDialog.WIDE_WIDTH,
            scrimAlpha = if (unasked) ShellDialog.DEEP_SCRIM else ShellDialog.SCRIM,
            switches = listOf(
                DialogSwitch("Game art", GAME_ART_ABOUT, current.gameArt),
                DialogSwitch("Trailers", trailersAbout(current.trailerCache), current.trailers),
            ),
            startOnYes = true,
            unasked = unasked,
            onYes = { choices ->
                sounds.play(UiSound.SUCCESS)
                updateDownloads { it.copy(consent = MediaConsent.ALLOWED, gameArt = choices[0], trailers = choices[1], paused = false) }
            },
            onNo = {
                sounds.play(UiSound.BACK)
                if (current.consent == MediaConsent.UNASKED) updateDownloads { it.copy(consent = MediaConsent.NOT_NOW) }
            },
        ),
    )
}

/** Selene's "Stop downloads?" (SettingsScreen.ConfirmStopDownloads). */
fun ShellController.askStopMediaDownloads() {
    openDialog(
        ShellDialog(
            icon = LumenIcon.DOWNLOADING,
            title = "Stop downloads?",
            body = "Downloaded files stay.",
            yesLabel = "Stop",
            noLabel = "Keep running",
            warning = false,
            widthSu = ShellDialog.WIDTH,
            onYes = {
                sounds.play(UiSound.CONFIRM)
                updateDownloads { it.copy(consent = MediaConsent.NOT_NOW) }
            },
            onNo = { sounds.play(UiSound.BACK) },
        ),
    )
}

/** "Clear downloaded media?" in Selene's warning look; [bytes] is the size shown in Settings. */
fun ShellController.askClearMedia(bytes: Long?) {
    val amount = bytes?.let { "${formatBytes(it)} of " }.orEmpty()
    openDialog(
        ShellDialog(
            icon = LumenIcon.DELETE,
            title = "Clear downloaded media?",
            body = "Removes ${amount}art and cached trailers.",
            yesLabel = "Clear",
            noLabel = "Keep",
            warning = true,
            widthSu = ShellDialog.WIDTH,
            onYes = { clearMedia() },
            onNo = { sounds.play(UiSound.BACK) },
        ),
    )
}

private fun ShellController.clearMedia() {
    deps.scope.launch {
        try {
            deps.mediaStorage.clear()
            sounds.play(UiSound.SUCCESS)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            showNotice("Couldn't clear media", "")
        }
        refreshMediaBytes()
    }
}

fun ShellController.updateDownloads(transform: (MediaDownloads) -> MediaDownloads) {
    deps.scope.launch {
        try {
            deps.mediaStorage.update(transform)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            showNotice("Couldn't save settings", "")
        }
    }
}

/** Settings opened on Downloads, on Pause / Resume (or the first row when downloads are off). */
fun ShellController.openDownloadSettings() {
    if (navigator.current.destination == Destination.Settings) return
    navigate(Destination.Settings)
    val entry = navigator.current
    if (entry.destination != Destination.Settings) return
    val allowed = deps.mediaStorage.downloads.value?.allowed == true
    entry.focusKey = if (allowed) DownloadSettingsKeys.PAUSE else DownloadSettingsKeys.MEDIA
}

internal const val GAME_ART_ABOUT = "Covers, backgrounds, logos and screenshots · a few MB per game"

internal fun trailersAbout(cache: TrailerCacheSize): String =
    if (cache == TrailerCacheSize.OFF) "Streamed while you browse · nothing kept" else "Streamed while you browse · cached up to ${cache.label()}"

fun TrailerCacheSize.label(): String = when (this) {
    TrailerCacheSize.OFF -> "Off"
    TrailerCacheSize.MB_150 -> "150 MB"
    TrailerCacheSize.MB_300 -> "300 MB"
    TrailerCacheSize.GB_1 -> "1 GB"
}

/** Storage in Selene's words: "1.2 GB", "340 MB", "4.5 MB". */
fun formatBytes(bytes: Long): String {
    val mb = bytes / (1024.0 * 1024.0)
    return when {
        mb >= 1024 -> String.format(Locale.US, "%.1f GB", mb / 1024)
        mb >= 10 -> "${mb.toLong()} MB"
        mb >= 0.1 -> String.format(Locale.US, "%.1f MB", mb)
        else -> "0 MB"
    }
}
