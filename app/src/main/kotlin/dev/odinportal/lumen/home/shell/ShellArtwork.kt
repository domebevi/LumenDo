package dev.odinportal.lumen.home.shell

import dev.odinportal.lumen.core.library.GameEntry
import dev.odinportal.lumen.core.metadata.GameMetadata
import dev.odinportal.lumen.home.sound.UiSound
import dev.odinportal.lumen.home.ui.label
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import dev.odinportal.lumen.home.theme.SeleneWallpapers
import kotlinx.coroutines.flow.first

/** Game options > Artwork: [kind] of [game] from a picture the player picks on the device. */
fun ShellController.chooseGameArt(game: GameEntry, kind: dev.odinportal.lumen.core.metadata.ArtKind) {
    sounds.play(UiSound.CONFIRM)
    val opened = deps.picturePicker.pickPicture { uri ->
        deps.scope.launch {
            if (deps.metadata.setUserArt(game.id, kind, uri)) {
                showNotice(game.title, "${kind.label} set", NoticeKind.DONE, art = tileArtOf(game))
            } else {
                showNotice(game.title, "Couldn't use the picture", NoticeKind.INFO, art = tileArtOf(game))
            }
        }
    }
    if (!opened) showNotice("No picture picker", "")
}

/** Game options > Artwork > Next ... from SteamGridDB: the next of its pictures for [kind], kept as the player's. */
fun ShellController.nextProviderArt(game: GameEntry, kind: dev.odinportal.lumen.core.metadata.ArtKind) {
    showNotice(game.title, "Getting ${kind.label.lowercase()}", NoticeKind.INFO, art = tileArtOf(game))
    deps.scope.launch {
        if (deps.metadata.nextProviderArt(game.id, kind)) {
            showNotice(game.title, "${kind.label} set", NoticeKind.DONE, art = tileArtOf(game))
        } else {
            showNotice(game.title, "No ${kind.label.lowercase()} found", NoticeKind.INFO, art = tileArtOf(game))
        }
    }
}

/** Game options > Artwork > Choose ... from SteamGridDB: [choice] kept as the player's [kind], as Next art keeps one. */
fun ShellController.useProviderArt(game: GameEntry, kind: dev.odinportal.lumen.core.metadata.ArtKind, choice: dev.odinportal.lumen.core.metadata.ArtChoice) {
    showNotice(game.title, "Getting ${kind.label.lowercase()}", NoticeKind.INFO, art = tileArtOf(game))
    deps.scope.launch {
        if (deps.metadata.useProviderArt(game.id, kind, choice)) {
            showNotice(game.title, "${kind.label} set", NoticeKind.DONE, art = tileArtOf(game))
        } else {
            showNotice(game.title, "Couldn't use the picture", NoticeKind.INFO, art = tileArtOf(game))
        }
    }
}

/** Game options > Artwork > Use automatic art. */
fun ShellController.useAutomaticArt(game: GameEntry) {
    sounds.play(UiSound.CONFIRM)
    deps.scope.launch { deps.metadata.clearUserArt(game.id) }
}

/**
 * Saves the SteamGridDB key, or removes it with null, then reports success to [onResult]. After a save every game
 * still without art is fetched again.
 */
fun ShellController.setSteamGridDbKey(key: String?, onResult: (Boolean) -> Unit = {}) {
    deps.scope.launch {
        try {
            deps.artworkKeys.setSteamGridDbKey(key)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            showNotice(if (key == null) "Couldn't remove the key" else "Couldn't save the key", "")
            onResult(false)
            return@launch
        }
        if (key != null) {
            val metadata = deps.metadata.all.value
            val missingArt = deps.library.games.value.filter { metadata[it.id].missesArt() }.map { it.id }
            deps.metadata.requestIngest(missingArt, force = true)
            sounds.play(UiSound.SUCCESS)
        } else {
            sounds.play(UiSound.CONFIRM)
        }
        onResult(true)
    }
}

/**
 * Saves the artwork server address, or removes it with null, then reports success to [onResult]. After a save every
 * game still without art is fetched again, as after saving a key.
 */
fun ShellController.setArtServer(url: String?, onResult: (Boolean) -> Unit = {}) {
    deps.scope.launch {
        try {
            deps.artworkKeys.setArtServer(url)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            showNotice(if (url == null) "Couldn't turn off art server" else "Couldn't save the address", "")
            onResult(false)
            return@launch
        }
        if (url != null) {
            val metadata = deps.metadata.all.value
            val missingArt = deps.library.games.value.filter { metadata[it.id].missesArt() }.map { it.id }
            deps.metadata.requestIngest(missingArt, force = true)
            sounds.play(UiSound.SUCCESS)
        } else {
            sounds.play(UiSound.CONFIRM)
        }
        onResult(true)
    }
}

/** A game the key can add art to: no metadata yet, or no cover, background or logo (SteamGridDB fills those gaps). */
private fun GameMetadata?.missesArt(): Boolean =
    this == null || coverUri == null || heroUri == null || logoUri == null

/** Selene's "Your wallpapers" folder: its pictures join the background picker. */
/** Settings > Look > Choose a picture: one picture as the background now, kept among the player's own wallpapers. */
fun ShellController.chooseWallpaperPicture() {
    sounds.play(UiSound.CONFIRM)
    val opened = deps.picturePicker.pickPicture { uri ->
        deps.scope.launch {
            val kept = deps.ownWallpapers.addPicture(uri)
            if (kept == null) {
                showNotice("Couldn't use the picture", "")
            } else {
                updateSettings { it.copy(wallpaper = kept) }
                showNotice("Wallpaper set", "", NoticeKind.DONE)
            }
        }
    }
    if (!opened) showNotice("No picture picker", "")
}

fun ShellController.pickWallpapersFolder() {
    pickFolder(refresh = false) { treeUri -> deps.ownWallpapers.setFolder(treeUri) }
}

/** No own wallpapers any more; a background that was one of them goes back to the theme's own. */
fun ShellController.clearWallpapersFolder() {
    sounds.play(UiSound.CONFIRM)
    runLibraryAction("Couldn't clear the folder") {
        deps.ownWallpapers.clearFolder()
    }
}

/**
 * Selene's wallpaper shuffle (`Profiles.ShuffleWallpaper`): once per start for each person, another of their own
 * wallpapers when "Shuffle my wallpapers" is on and [current] is one of them; null keeps [current].
 */
internal suspend fun ShellController.shuffledWallpaper(profileId: String?, current: String?): String? {
    if (current == null || !SeleneWallpapers.isOwn(current)) return null
    if (!deps.uiSettingsRepository.settings.first().shuffleWallpapers) return null
    if (!WallpaperShuffle.shuffled.add(profileId.orEmpty())) return null
    return SeleneWallpapers.shuffled(current, deps.ownWallpapers.pictures())
}

/** The people whose wallpaper was shuffled since Lumen started (the process, not each screen rebuild). */
private object WallpaperShuffle {
    val shuffled: MutableSet<String> = java.util.Collections.synchronizedSet(mutableSetOf())
}
