package dev.odinportal.lumen.home.update

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Where an app's releases are. */
sealed interface AppSource {
    /** The newest release's address in the site's API. */
    val api: String

    data class GitHub(val repo: String) : AppSource {
        override val api: String get() = "https://api.github.com/repos/$repo/releases/latest"
    }

    data class GitLab(val project: String) : AppSource {
        override val api: String get() = "https://gitlab.com/api/v4/projects/${project.replace("/", "%2F")}/releases?per_page=1"
    }

    /** Lumen can't download it: its own page is opened. */
    data class Page(val url: String) : AppSource {
        override val api: String get() = url
    }
}

/** An app LumenDo recommends, and [apk]: which of a release's files is the one for this kind of device. */
data class CatalogApp(val packageName: String, val name: String, val plays: String, val source: AppSource, val apk: Regex = ANY_APK) {
    companion object {
        private val ANY_APK = Regex(".*\\.apk", RegexOption.IGNORE_CASE)
    }
}

data class AppRelease(val version: String, val apkUrl: String)

/**
 * LumenDo (user, 2027-01-01): the emulators he chose, one per kind of game, from their makers' own releases. Packages and
 * places as in RJNY's Obtainium-Emulation-Pack (public domain), checked on 2027-01-01.
 */
object EmulatorCatalog {
    val apps: List<CatalogApp> = listOf(
        CatalogApp("com.retroarch.aarch64", "RetroArch", "Everything else, with a core each", AppSource.Page("https://www.retroarch.com/?page=platforms")),
        CatalogApp("com.joeyos.dolphinemu", "DolphinCS", "GameCube and Wii", AppSource.GitHub("JoeysRetroHandhelds/DolphinCS")),
        CatalogApp("com.armsx2", "ARMSX2", "PlayStation 2", AppSource.GitHub("ARMSX2/ARMSX2")),
        CatalogApp("org.ppsspp.ppsspp", "PPSSPP", "PSP", AppSource.Page("https://www.ppsspp.org/download/")),
        CatalogApp("dev.eden.eden_emulator", "Eden", "Nintendo Switch", AppSource.Page("https://eden-emu.dev")),
        CatalogApp("com.rfandango.haku_x", "hakuX", "Xbox. LumenDo can't start its games yet.", AppSource.GitHub("rfandango/hakuX")),
        // the others of a release pose as another app (`DroidDeck-0.9.2-pubg.apk`)
        CatalogApp("com.droiddeck.launcher", "DroidDeck", "Steam", AppSource.GitLab("droiddeck/DroidDeck"), Regex("DroidDeck-[0-9.]+\\.apk")),
        CatalogApp("com.limelight.noir", "Artemis", "Games streamed from a PC", AppSource.GitHub("ClassicOldSong/moonlight-android")),
    )

    fun of(packageName: String): CatalogApp? = apps.firstOrNull { it.packageName == packageName }

    /** [json], the source's answer, as [app]'s newest release for a device on Android [sdk]; null when it has none for it. */
    fun release(app: CatalogApp, json: String, sdk: Int): AppRelease? = try {
        when (app.source) {
            is AppSource.GitHub -> JSONObject(json).let { release ->
                pick(app, release, release.optJSONArray("assets"), "browser_download_url", "https://github.com/${app.source.repo}/", sdk)
            }
            is AppSource.GitLab -> JSONArray(json).optJSONObject(0)?.let { release ->
                pick(app, release, release.optJSONObject("assets")?.optJSONArray("links"), "url", "https://gitlab.com/", sdk)
            }
            is AppSource.Page -> null
        }
    } catch (_: JSONException) {
        null
    }

    private fun pick(app: CatalogApp, release: JSONObject, files: JSONArray?, urlKey: String, from: String, sdk: Int): AppRelease? {
        val version = release.optString("tag_name").takeIf { it.isNotEmpty() } ?: return null
        val apks = (0 until (files?.length() ?: 0)).mapNotNull { files?.optJSONObject(it) }
            .map { it.optString("name") to it.optString(urlKey) }
            .filter { (name, url) -> app.apk.matches(name) && url.startsWith(from) && OTHER_DEVICES.none { it in name.lowercase() } }
        // a build for each Android (`…-a13-armv8.2-sdk33.apk`): the newest this device can run
        val best = apks.filter { (name, _) -> sdkOf(name) <= sdk }.maxByOrNull { (name, _) -> sdkOf(name) } ?: return null
        return AppRelease(version, best.second)
    }

    private fun sdkOf(name: String): Int = SDK.find(name)?.groupValues?.get(1)?.toIntOrNull() ?: 0

    private val SDK = Regex("sdk(\\d+)")
    private val OTHER_DEVICES = listOf("x86", "armeabi", "armv7")
}
