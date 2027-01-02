package dev.odinportal.lumen.home.screens

import dev.odinportal.lumen.core.emulators.BiosState
import dev.odinportal.lumen.core.emulators.EmulatorBios
import dev.odinportal.lumen.core.emulators.EmulatorEdit
import dev.odinportal.lumen.core.emulators.SavesByPlatform
import dev.odinportal.lumen.core.retro.EmulatorFiles
import dev.odinportal.lumen.home.ui.SettingsItem
import dev.odinportal.lumen.home.update.ApkInstaller
import dev.odinportal.lumen.home.update.CatalogApp
import dev.odinportal.lumen.home.update.CoresEnd
import dev.odinportal.lumen.home.update.EmulatorCatalog
import dev.odinportal.lumen.home.update.InstallStep
import dev.odinportal.lumen.home.update.RetroArchCores
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** LumenDo (user, 2027-01-01): Settings > Games > Emulators, and which file of a release is installed. */
@RunWith(RobolectricTestRunner::class)
class LumenDoEmulatorsTest {
    private fun app(name: String) = EmulatorCatalog.apps.first { it.name == name }

    private fun github(repo: String, tag: String, vararg files: String) =
        """{"tag_name":"$tag","assets":[${files.joinToString(",") { """{"name":"$it","browser_download_url":"https://github.com/$repo/releases/download/$tag/$it"}""" }}]}"""

    @Test
    fun theBuildForThisAndroidIsTaken() {
        val json = github(
            "ARMSX2/ARMSX2", "3.0.4", "ARMSX2-3.0.4-a11-armv8.2-sdk30.apk", "ARMSX2-3.0.4-a13-armv8.2-sdk33.apk", "ARMSX2-3.0.4-a15-armv8.2-sdk35.apk",
            "ARMSX2-3.0.4-legacy-armv8.0-sdk26.apk", "ARMSX2-3.0.4-Linux-arm64.AppImage",
        )
        fun file(sdk: Int) = EmulatorCatalog.release(app("ARMSX2"), json, sdk)?.apkUrl?.substringAfterLast('/')
        assertEquals("ARMSX2-3.0.4-a13-armv8.2-sdk33.apk", file(33))
        assertEquals("ARMSX2-3.0.4-a13-armv8.2-sdk33.apk", file(34))
        assertNull(file(25))
    }

    @Test
    fun droidDeckIsTheOneUnderItsOwnName() {
        val files = listOf("SHA256SUMS.txt", "DroidDeck-0.9.2-ludashi.apk", "DroidDeck-0.9.2-pubg.apk", "DroidDeck-0.9.2.apk")
        val links = files.joinToString(",") { """{"name":"$it","url":"https://gitlab.com/api/v4/projects/1/packages/generic/release-files/0.9.2/$it"}""" }
        val release = EmulatorCatalog.release(app("DroidDeck"), """[{"tag_name":"0.9.2","assets":{"links":[$links]}}]""", 33)
        assertEquals("0.9.2" to "DroidDeck-0.9.2.apk", release?.version to release?.apkUrl?.substringAfterLast('/'))
    }

    @Test
    fun retroArchPpssppAndEdenComeFromTheirOwnSites() {
        fun release(name: String, answer: String) = EmulatorCatalog.release(app(name), answer, 33)
        val stable = listOf("1.9.14", "1.22.2", "1.22.0").joinToString("") { "<a href=\"/stable/$it/\">$it</a>" }
        assertEquals("1.22.2" to "https://buildbot.libretro.com/stable/1.22.2/android/RetroArch_aarch64.apk", release("RetroArch", stable)?.let { it.version to it.apkUrl })
        val files = listOf("2_0_2/ppsspp_vr.apk", "2_0_2/ppsspp.apk", "1_19_3/ppsspp.apk").joinToString("") { "<a href=\"https://www.ppsspp.org/files/$it\">" }
        assertEquals("2.0.2" to "https://www.ppsspp.org/files/2_0_2/ppsspp.apk", release("PPSSPP", files)?.let { it.version to it.apkUrl })
        assertNull(release("PPSSPP", "<html>"))
        val eden = listOf("legacy", "optimized", "standard").joinToString(",") { """{"name":"Eden-Android-v0.2.1-$it.apk","browser_download_url":"https://stable.eden-emu.dev/v0.2.1/Eden-Android-v0.2.1-$it.apk"}""" }
        assertEquals("https://stable.eden-emu.dev/v0.2.1/Eden-Android-v0.2.1-standard.apk", release("Eden", """{"tag_name":"v0.2.1","assets":[$eden]}""")?.apkUrl)
        for (app in EmulatorCatalog.apps) assertTrue(app.source.api.startsWith("https://"))
    }

    @Test
    fun aFileFromElsewhereOrAnAnswerThatIsNoneIsRefused() {
        assertNull(EmulatorCatalog.release(app("hakuX"), github("someone/else", "1", "hakuX.apk"), 33))
        assertNull(EmulatorCatalog.release(app("hakuX"), "<html>", 33))
        assertTrue(ApkInstaller.isReleaseHost("release-assets.githubusercontent.com"))
        assertFalse(ApkInstaller.isReleaseHost("github.com.example.org"))
    }

    @Test
    fun eachRowSaysWhatIsThereAndHowFarItsDownloadIs() {
        var pressed: CatalogApp? = null
        val rows = emulatorItems(
            mapOf("com.joeyos.dolphinemu" to "2609b"),
            mapOf("com.armsx2" to InstallStep.Downloading(0.4f)),
        ) { pressed = it }.associateBy { it.key } .mapValues { it.value as SettingsItem.Action }
        assertEquals("2609b", rows.getValue("emulators:com.joeyos.dolphinemu").trailingText)
        assertEquals(0.4f, rows.getValue("emulators:com.armsx2").progress)
        assertEquals("Install", rows.getValue("emulators:com.rfandango.haku_x").trailingText)
        rows.getValue("emulators:com.armsx2").onActivate!!()
        assertEquals("ARMSX2", pressed?.name)
    }

    /** user, 2027-01-01: an update is said, never installed by itself. */
    @Test
    fun anUpdateIsToldFromAVersionWrittenAnotherWay() {
        assertTrue(EmulatorCatalog.isOlder("1.22.0_GIT", null, null, "1.22.2"))
        assertFalse(EmulatorCatalog.isOlder("1.22.2_GIT", "1.22.0", null, "1.22.2"))
        assertFalse("Peanuts Native's release has a number of its own", EmulatorCatalog.isOlder("0.2.3", null, null, "v0.2.3-1"))
        assertTrue(EmulatorCatalog.isOlder("0.2.2.1", "v0.2.2.1-1", null, "v0.2.3-1"))
        assertFalse("newer than the release", EmulatorCatalog.isOlder("v2.0.3", null, null, "2.0.2"))
        assertFalse("never looked before", EmulatorCatalog.isOlder("2609b", null, null, "CS-3"))
        assertTrue(EmulatorCatalog.isOlder("2609b", null, "CS-3", "CS-4"))
        assertFalse(EmulatorCatalog.isOlder("2609b", "CS-4", "CS-3", "CS-4"))
        val rows = emulatorItems(mapOf("com.armsx2" to "3.0.4"), emptyMap(), setOf("com.armsx2")) {}.associateBy { it.key }
        assertEquals("Update", (rows.getValue("emulators:com.armsx2") as SettingsItem.Action).trailingText)
    }

    /** user, 2027-01-01: what is missing is said for the player's own games. */
    @Test
    fun theBiosFilesOfThePlayersGamesComeFirst() {
        val states = EmulatorBios.FILES.map { BiosState(it, found = it.system == "psx") }
        val rows = biosItems(states, setOf("psx", "switch")).drop(1).map { it as SettingsItem.Action }
        assertEquals(listOf("PlayStation", "Nintendo Switch keys", "Nintendo Switch firmware"), rows.take(3).map { it.label })
        assertEquals(listOf("Found", "Missing", "Optional"), rows.take(3).map { it.trailingText })
        assertEquals("prod.keys, in BIOS/switch.", rows[1].about)
        assertEquals("Not there", rows.first { it.label == "PlayStation 2" }.trailingText)
        assertEquals("1 missing", (biosItem(biosMissing(states, setOf("psx", "switch"))) {} as SettingsItem.Action).trailingText)
    }

    @Test
    fun theCoresTheGamesUseAreInstalledAndCheckedWhole() {
        val context = RuntimeEnvironment.getApplication()
        val there = mutableMapOf("snes9x_libretro_android.so" to 5L)
        var cutAt: Long? = null
        val files = object : EmulatorFiles {
            override suspend fun read(paths: List<String>) = null
            override suspend fun write(files: List<Pair<String, ByteArray>>) = false
            override suspend fun copy(files: List<Pair<String, String>>): Boolean {
                val (from, to) = files.single()
                assertEquals("/data/user/0/com.retroarch.aarch64/cores", to.substringBeforeLast('/'))
                there[to.substringAfterLast('/')] = cutAt ?: File(from).length()
                return true
            }
        }
        val asked = mutableListOf<String>()
        val cores = RetroArchCores(
            installed = { name -> there.toMap().takeIf { name == "com.retroarch.aarch64" } }, files = files,
            inUse = { listOf("com.retroarch.aarch64/snes9x", "com.retroarch.aarch64/mgba", "com.retroarch.aarch64/mgba", "com.joeyos.dolphinemu") },
            prefs = { context.getSharedPreferences("cores", 0) },
        ) { url, _ ->
            asked += url
            File(context.cacheDir, "core.zip").also { zip ->
                ZipOutputStream(zip.outputStream()).use { it.putNextEntry(ZipEntry("mgba_libretro_android.so")); it.write(ByteArray(9)) }
            }
        }
        val app = "com.retroarch.aarch64"
        runBlocking {
            assertEquals(listOf("mgba"), cores.missing(app))
            cutAt = 4L
            assertEquals(CoresEnd(0, listOf("mGBA")), cores.install(app, listOf("mgba")))
            assertEquals("half a core is none", listOf("mgba"), cores.missing(app))
            cutAt = null
            assertEquals(CoresEnd(1, emptyList()), cores.install(app, listOf("mgba")))
            assertEquals(emptyList<String>(), cores.missing(app))
            assertNull("its cores can't be read", cores.missing("com.retroarch.ra32"))
        }
        assertEquals("https://buildbot.libretro.com/nightly/android/latest/arm64-v8a/mgba_libretro_android.so.zip", asked.first())
        assertEquals("Install 2", (coresItem(listOf("a", "b"), null) {} as SettingsItem.Action).trailingText)
        assertNull(coresItem(null, null) {})
    }

    /** user, 2027-01-02: by platform always, with no row for it. */
    @Test
    fun onlyWhatHappenedToRetroArchsSavesIsTold() {
        assertEquals("5 files copied to a folder per platform, 1 left where they were" to true, savesByPlatformNotice(SavesByPlatform.Set(5, 1)))
        assertNull("none yet", savesByPlatformNotice(SavesByPlatform.Set(0, 0)))
        assertNull("open: tried again later", savesByPlatformNotice(SavesByPlatform.Failed(EmulatorEdit.OPEN)))
        assertEquals(false, savesByPlatformNotice(SavesByPlatform.Failed(EmulatorEdit.FAILED))?.second)
    }
}
