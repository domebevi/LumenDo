package dev.odinportal.lumen.home.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** LumenDo: the in-app update follows the fork's own releases (build-N) and compares build numbers. */
@RunWith(RobolectricTestRunner::class)
class LumenDoUpdatesTest {
    @Test
    fun updatesComeFromTheFork() {
        assertEquals("domebevi/LumenDo", GitHubReleaseSource.PUBLIC_REPO)
    }

    @Test
    fun aForkBuildIsNewerByItsNumber() {
        assertTrue(isNewerVersion("build-43", "2.1.1-dev.42"))
        assertTrue(isNewerVersion("build-100", "2.1.1-dev.99"))
        assertFalse(isNewerVersion("build-42", "2.1.1-dev.42"))
        assertFalse(isNewerVersion("build-41", "2.1.1-dev.42"))
    }

    @Test
    fun theBuildNumberIsReadFromTagsAndVersions() {
        assertEquals(42, lumenDoBuild("build-42"))
        assertEquals(42, lumenDoBuild("2.1.1-dev.42"))
        assertNull(lumenDoBuild("2.1.1-dev"))
        assertNull(lumenDoBuild("2.2.0"))
        assertNull(lumenDoBuild("build-x"))
    }

    @Test
    fun aForkReleaseReadsItsTagAndApk() {
        val json = """{"tag_name":"build-43","body":"Shelf: something","assets":[
            {"name":"LumenDo-43.apk","browser_download_url":"https://github.com/domebevi/LumenDo/releases/download/build-43/LumenDo-43.apk"}]}"""
        val release = parseRelease(json)!!
        assertEquals("build-43", release.version)
        assertEquals("https://github.com/domebevi/LumenDo/releases/download/build-43/LumenDo-43.apk", release.apkUrl)
        assertTrue(isNewerVersion(release.version, "2.1.1-dev.42"))
    }

    @Test
    fun versionsReadAsLumenDoBuilds() {
        assertEquals("LumenDo build 43", versionLabel("build-43"))
        assertEquals("LumenDo build 42", versionLabel("2.1.1-dev.42"))
        assertEquals("Lumen 2.2.0", versionLabel("2.2.0"))
        assertEquals(
            UpdateNotice("LumenDo build 42", "Up to date", error = false),
            updateNotice(UpdateStatus.UpToDate, "2.1.1-dev.42"),
        )
    }
}
