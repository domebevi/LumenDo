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

    /** Eden's own site, which answers as GitHub does and keeps its files at [files]. */
    data class Forgejo(val site: String, val repo: String, val files: String) : AppSource {
        override val api: String get() = "$site/api/v1/repos/$repo/releases/latest"
    }

    /** A page that lists versions: [version] finds each on it, and [file] is the address of one's app. */
    data class Listing(override val api: String, val version: Regex, val file: (String) -> String) : AppSource
}

/**
 * An app LumenDo recommends, and [apk]: which of a release's files is the one for this kind of device. [inSetup]: installed
 * with the others in one go.
 */
data class CatalogApp(
    val packageName: String, val name: String, val plays: String, val source: AppSource, val apk: Regex = ANY_APK, val inSetup: Boolean = true,
) {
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
    private val RETROARCH = AppSource.Listing("https://buildbot.libretro.com/stable/", Regex("/stable/(\\d+(?:\\.\\d+)+)/")) {
        "https://buildbot.libretro.com/stable/$it/android/RetroArch_aarch64.apk"
    }
    private val PPSSPP = AppSource.Listing("https://www.ppsspp.org/download/", Regex("/files/(\\d+(?:_\\d+)+)/ppsspp\\.apk")) {
        "https://www.ppsspp.org/files/${it.replace('.', '_')}/ppsspp.apk"
    }
    private val EDEN = AppSource.Forgejo("https://git.eden-emu.dev", "eden-emu/eden", "https://stable.eden-emu.dev/")

    val apps: List<CatalogApp> = listOf(
        CatalogApp("com.retroarch.aarch64", "RetroArch", "Everything else, with a core each", RETROARCH),
        CatalogApp("com.joeyos.dolphinemu", "DolphinCS", "GameCube and Wii", AppSource.GitHub("JoeysRetroHandhelds/DolphinCS")),
        CatalogApp("com.armsx2", "ARMSX2", "PlayStation 2", AppSource.GitHub("ARMSX2/ARMSX2")),
        CatalogApp("org.ppsspp.ppsspp", "PPSSPP", "PSP", PPSSPP),
        CatalogApp("dev.nxnative.android.peanuts", "Peanuts Native", "Nintendo Switch: the games it supports, built on the console", AppSource.GitHub("igawa6/peanuts-native"), Regex("PeanutsNative-[0-9.]+\\.apk")),
        // the others are for older devices, or pose as another app
        CatalogApp("dev.eden.eden_emulator", "Eden", "Nintendo Switch: the other games", EDEN, Regex("Eden-Android-.*-standard\\.apk")),
        CatalogApp("com.rfandango.haku_x", "hakuX", "Xbox. LumenDo can't start its games yet.", AppSource.GitHub("rfandango/hakuX"), inSetup = false),
        // the others of a release pose as another app (`DroidDeck-0.9.2-pubg.apk`)
        CatalogApp("com.droiddeck.launcher", "DroidDeck", "Steam", AppSource.GitLab("droiddeck/DroidDeck"), Regex("DroidDeck-[0-9.]+\\.apk")),
        CatalogApp("com.limelight.noir", "Artemis", "Games streamed from a PC", AppSource.GitHub("ClassicOldSong/moonlight-android")),
    )

    fun of(packageName: String): CatalogApp? = apps.firstOrNull { it.packageName == packageName }

    /** [answer], the source's, as [app]'s newest release for a device on Android [sdk]; null when it has none for it. */
    fun release(app: CatalogApp, answer: String, sdk: Int): AppRelease? = try {
        when (app.source) {
            is AppSource.GitHub -> JSONObject(answer).let { release ->
                pick(app, release, release.optJSONArray("assets"), "browser_download_url", "https://github.com/${app.source.repo}/", sdk)
            }
            is AppSource.Forgejo -> JSONObject(answer).let { release ->
                pick(app, release, release.optJSONArray("assets"), "browser_download_url", app.source.files, sdk)
            }
            is AppSource.GitLab -> JSONArray(answer).optJSONObject(0)?.let { release ->
                pick(app, release, release.optJSONObject("assets")?.optJSONArray("links"), "url", "https://gitlab.com/", sdk)
            }
            is AppSource.Listing -> app.source.version.findAll(answer).map { it.groupValues[1].replace('_', '.') }
                .maxWithOrNull(VERSIONS)?.let { AppRelease(it, app.source.file(it)) }
        }
    } catch (_: JSONException) {
        null
    }

    /**
     * Whether an app at [version] has to be updated to [newest]. An app's own version is often written another way than its
     * release: then it is the release it was [installedFrom] here, or else the newest one known [before], that is compared.
     */
    fun isOlder(version: String, installedFrom: String?, before: String?, newest: String): Boolean {
        fun numbers(text: String) = text.removePrefix("v").substringBefore('_').substringBefore('-').takeIf { Regex("\\d+(\\.\\d+)+").matches(it) }
        val (now, new) = numbers(version) to numbers(newest)
        if (now != null && now == new) return false
        if (installedFrom != null) return installedFrom != newest
        if (now != null && new != null && now.count { it == '.' } == new.count { it == '.' }) return VERSIONS.compare(now, new) < 0
        return before != null && before != newest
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

    /** 1.22.2 after 1.9.14. */
    private val VERSIONS = Comparator<String> { one, other ->
        val (a, b) = listOf(one, other).map { version -> version.split('.').map { it.toIntOrNull() ?: 0 } }
        (0 until maxOf(a.size, b.size)).map { (a.getOrElse(it) { 0 }).compareTo(b.getOrElse(it) { 0 }) }.firstOrNull { it != 0 } ?: 0
    }
    private val SDK = Regex("sdk(\\d+)")
    private val OTHER_DEVICES = listOf("x86", "armeabi", "armv7")
}
