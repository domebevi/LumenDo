package dev.odinportal.lumen.home.screens

import androidx.compose.runtime.Composable
import dev.odinportal.lumen.core.metadata.IngestPolicy
import dev.odinportal.lumen.core.metadata.IngestState
import dev.odinportal.lumen.core.settings.MediaDownloads
import dev.odinportal.lumen.core.settings.TrailerCacheSize
import dev.odinportal.lumen.home.shell.ShellController
import dev.odinportal.lumen.home.shell.askClearMedia
import dev.odinportal.lumen.home.shell.askMediaDownloads
import dev.odinportal.lumen.home.shell.askStopMediaDownloads
import dev.odinportal.lumen.home.shell.formatBytes
import dev.odinportal.lumen.home.shell.label
import dev.odinportal.lumen.home.shell.mediaCount
import dev.odinportal.lumen.home.shell.updateDownloads
import dev.odinportal.lumen.home.theme.Lumen
import dev.odinportal.lumen.home.ui.SettingsItem

object DownloadSettingsKeys {
    const val STATUS = "media_status"
    const val MEDIA = "media_downloads"
    const val PAUSE = "media_pause"
    const val GAME_ART = "media_game_art"
    const val TRAILERS = "media_trailers"
    const val INSTALLED_ONLY = "media_installed_only"
    const val TRAILER_CACHE = "media_trailer_cache"
    const val CLEAR = "media_clear"
}

/**
 * Settings > System > Game media: while downloads are on, how far the background pass is (Downloading / Paused · 12 of 40, or Up
 * to date); Selene's "Download game media" row (the consent prompt when off, "Stop downloads?" when on); Pause / Resume
 * (the queue holds, consent and switches stay); a switch per kind of media, the trailer cache's size, and clearing what
 * was downloaded. Empty until the choices are read.
 */
@Composable
internal fun downloadItems(controller: ShellController, downloads: MediaDownloads?, usedBytes: Long?): List<SettingsItem> {
    val current = downloads ?: return emptyList()
    val colors = Lumen.colors
    val status = mediaDownloadStatus(controller.mediaIngest, current)
    return listOfNotNull(
        status?.let {
            SettingsItem.Action(
                key = DownloadSettingsKeys.STATUS,
                label = "Status",
                onActivate = null,
                trailingText = it,
                trailingColor = colors.ink70,
                progress = mediaDownloadProgress(controller.mediaIngest, current),
            )
        },
        SettingsItem.Action(
            key = DownloadSettingsKeys.MEDIA,
            label = "Download game media",
            onActivate = { if (current.allowed) controller.askStopMediaDownloads() else controller.askMediaDownloads(unasked = false) },
            trailingText = if (current.allowed) "On" else "Off",
            trailingColor = if (current.allowed) colors.success else colors.ink60,
        ),
        SettingsItem.Action(
            key = DownloadSettingsKeys.PAUSE,
            label = if (current.paused) "Resume downloads" else "Pause downloads",
            onActivate = { controller.updateDownloads { it.copy(paused = !current.paused) } },
            chevron = false,
        ).takeIf { current.allowed },
        SettingsItem.Toggle(
            key = DownloadSettingsKeys.GAME_ART,
            label = "Game art",
            about = "Covers, backgrounds, logos and screenshots: a few MB per game.",
            checked = current.gameArt,
            onToggle = { on -> controller.updateDownloads { it.copy(gameArt = on) } },
        ),
        SettingsItem.Toggle(
            key = DownloadSettingsKeys.TRAILERS,
            label = "Trailers",
            checked = current.trailers,
            onToggle = { on -> controller.updateDownloads { it.copy(trailers = on) } },
        ),
        SettingsItem.Toggle(
            key = DownloadSettingsKeys.INSTALLED_ONLY,
            label = "Installed games only",
            about = "Art and trailers download only for games you have installed.",
            checked = current.installedOnly,
            onToggle = { on -> controller.updateDownloads { it.copy(installedOnly = on) } },
        ),
        SettingsItem.Choice(
            key = DownloadSettingsKeys.TRAILER_CACHE,
            label = "Trailer cache",
            about = "Keeps watched trailers so they start faster.",
            options = TrailerCacheSize.entries.map { it.label() },
            selected = current.trailerCache.ordinal,
            onSelect = { i -> controller.updateDownloads { it.copy(trailerCache = TrailerCacheSize.entries[i]) } },
        ),
        SettingsItem.Action(
            key = DownloadSettingsKeys.CLEAR,
            label = "Clear downloaded media",
            about = "Game details stay.",
            onActivate = { controller.askClearMedia(usedBytes) },
            trailingText = usedBytes?.let(::formatBytes) ?: "…",
            trailingColor = colors.ink70,
            chevron = false,
        ),
    )
}

/**
 * Game media's status: how far the background pass is ("Downloading · 12 of 40", "Paused · 12 of 40"),
 * "Offline" while it waits for the network, else "Up to date". Null while downloads are off.
 */
internal fun mediaDownloadStatus(state: IngestState, downloads: MediaDownloads): String? {
    if (!downloads.allowed) return null
    return when {
        downloads.paused -> listOfNotNull("Paused", (state as? IngestState.Paused)?.takeIf { it.total > 0 }?.let { mediaCount(it.done, it.total) })
            .joinToString(" · ")
        state is IngestState.Running -> "Downloading · ${mediaCount(state.done, state.total)}"
        state is IngestState.Paused && state.reason == IngestPolicy.PAUSE_OFFLINE -> "Offline"
        else -> "Up to date"
    }
}

/** How far the background pass is while it runs or is held (0 to 1), for the Status row's bar; null when there is no pass. */
internal fun mediaDownloadProgress(state: IngestState, downloads: MediaDownloads): Float? {
    if (!downloads.allowed) return null
    val (done, total) = when (state) {
        is IngestState.Running -> state.done to state.total
        is IngestState.Paused -> if (downloads.paused) state.done to state.total else return null
        IngestState.Idle -> return null
    }
    return if (total > 0) done.toFloat() / total else null
}
