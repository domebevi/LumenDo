package dev.odinportal.lumen.home.shell

import dev.odinportal.lumen.home.sound.UiSound
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.Locale

fun ShellController.signOutOfSteam() {
    sounds.play(UiSound.CONFIRM)
    runLibraryAction("Couldn't sign out of Steam") { deps.steam.signOut() }
}

/**
 * LumenDo: trades the RetroAchievements password for the emulators' login and sends it to them; [onResult] gets null
 * when done, else a short reason.
 */
fun ShellController.signInEmulators(password: String, onResult: (String?) -> Unit) {
    deps.scope.launch {
        val error = try {
            deps.emulatorLogins.signIn(password)
            null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: java.security.GeneralSecurityException) {
            "LumenDo couldn't keep the login safely on this device."
        } catch (e: java.security.ProviderException) {
            "LumenDo couldn't keep the login safely on this device."
        } catch (e: java.io.IOException) {
            e.message ?: dev.odinportal.lumen.core.retro.RetroAchievementsApi.UNREACHABLE
        }
        sounds.play(if (error == null) UiSound.SUCCESS else UiSound.ALERT)
        onResult(error)
    }
}

fun ShellController.sendLoginToEmulators() {
    sounds.play(UiSound.CONFIRM)
    deps.scope.launch { deps.emulatorLogins.sendAll() }
}

fun ShellController.reloadSteamGames() {
    sounds.play(UiSound.CONFIRM)
    deps.steam.syncOwnedGames(force = true)
}

/**
 * Saves the player's own Steam Web API key, or removes it with null, then reports success to [onResult]. The owned
 * games are fetched again with it, and the achievements hub reads every game again when next opened.
 */
fun ShellController.setSteamWebApiKey(key: String?, onResult: (Boolean) -> Unit = {}) {
    deps.scope.launch {
        try {
            deps.steam.setWebApiKey(key)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            showNotice(if (key == null) "Couldn't remove the key" else "Couldn't save the key", "")
            onResult(false)
            return@launch
        }
        achievementsHub.forget()
        sounds.play(if (key != null) UiSound.SUCCESS else UiSound.CONFIRM)
        onResult(true)
    }
}

fun ShellController.signOutOfRetroAchievements() {
    sounds.play(UiSound.CONFIRM)
    runLibraryAction("Couldn't sign out of RetroAchievements") { deps.retro.signOut() }
}

/**
 * Checks the RetroAchievements username and key with RetroAchievements and keeps them; [onResult] gets null when
 * signed in, else a short reason for the sign-in page.
 */
fun ShellController.signInToRetroAchievements(username: String, key: String, onResult: (String?) -> Unit) {
    deps.scope.launch {
        val error = try {
            deps.retro.signIn(username, key)
            null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: IllegalArgumentException) {
            e.message ?: "Check the username and key."
        } catch (e: java.security.GeneralSecurityException) {
            dev.odinportal.lumen.core.diagnostics.LumenLog.e("RetroAchievements", "Couldn't keep the key", error = e)
            "LumenDo couldn't keep the key safely on this device."
        } catch (e: java.security.ProviderException) {
            // some firmware's Keystore fails unchecked
            dev.odinportal.lumen.core.diagnostics.LumenLog.e("RetroAchievements", "Couldn't keep the key", error = e)
            "LumenDo couldn't keep the key safely on this device."
        } catch (e: java.io.IOException) {
            e.message ?: dev.odinportal.lumen.core.retro.RetroAchievementsApi.UNREACHABLE
        }
        sounds.play(if (error == null) UiSound.SUCCESS else UiSound.ALERT)
        onResult(error)
    }
}

/** The Steam sign-in reminder's line: "Sign in by 3 Jun". */
internal fun steamSignInByNotice(atMillis: Long, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): String {
    val date = java.time.Instant.ofEpochMilli(atMillis).atZone(zone).toLocalDate()
    return "Sign in by " + java.time.format.DateTimeFormatter.ofPattern("d MMM", java.util.Locale.ENGLISH).format(date)
}
