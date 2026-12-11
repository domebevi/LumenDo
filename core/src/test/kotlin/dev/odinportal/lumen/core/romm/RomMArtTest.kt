package dev.odinportal.lumen.core.romm

import dev.odinportal.lumen.core.library.Emulation
import dev.odinportal.lumen.core.metadata.ServerArt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A ROM's art on a RomM 5.4 server (`GET /api/roms/{id}`, DetailedRomSchema) as LumenDo reads it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RomMArtTest {
    @Test
    fun coverScreenshotsAndScreenScraperMediaBecomeServerPaths() {
        val art = RomMApi.parseArt(
            """{"id":345,"summary":"A ninja game.","youtube_video_id":"dQw4w9WgXcQ",
                "path_cover_large":"/assets/romm/resources/roms/12/345/cover/big.png?ts=2026-12-01 10:00:00",
                "merged_screenshots":["/assets/romm/resources/roms/12/345/screenshots/0.jpg",""],
                "path_video":"roms/12/345/video/video.mp4",
                "ss_metadata":{"fanart_path":"roms/12/345/fanart/fanart.png","logo_path":"roms/12/345/logo/logo.png","bezel_path":null}}""",
        )
        assertEquals(listOf("/assets/romm/resources/roms/12/345/cover/big.png?ts=2026-12-01%2010:00:00"), art.coverPaths)
        assertEquals(listOf("/assets/romm/resources/roms/12/345/fanart/fanart.png"), art.heroPaths)
        assertEquals(listOf("/assets/romm/resources/roms/12/345/logo/logo.png"), art.logoPaths)
        assertEquals(listOf("/assets/romm/resources/roms/12/345/screenshots/0.jpg"), art.screenshotPaths)
        assertEquals("/assets/romm/resources/roms/12/345/video/video.mp4", art.videoPath)
        assertEquals("dQw4w9WgXcQ", art.youtubeId)
        assertEquals("A ninja game.", art.summary)
    }

    @Test
    fun aRomWithoutMediaHasNoArt() {
        val art = RomMApi.parseArt("""{"id":1,"path_cover_large":"","path_video":null,"youtube_video_id":"not an id","ss_metadata":null}""")
        assertTrue(art.isEmpty)
    }

    @Test
    fun linksToOtherServersAreNotFollowed() {
        assertNull(RomMApi.resourcePath("https://elsewhere.example/cover.png"))
        assertNull(RomMApi.resourcePath("//elsewhere.example/cover.png"))
        assertNull(RomMApi.resourcePath("roms/../../etc/passwd"))
    }

    @Test
    fun aRomsFolderGameIsFoundByItsFileName() {
        assertEquals("Game (USA).chd", RomMApi.fileNameOf(mapOf(Emulation.EXTRA_DOCUMENT_ID to "primary:ROMs/ps2/Game (USA).chd")))
        assertEquals("Game.chd", RomMApi.fileNameOf(mapOf(Emulation.EXTRA_DOCUMENT_ID to "1234-ABCD:Game.chd")))
        assertEquals("Zelda.gbc", RomMApi.fileNameOf(mapOf(RomMApi.EXTRA_FILE to "Zelda.gbc")))
        assertNull(RomMApi.fileNameOf(emptyMap()))
    }

    @Test
    fun theServersVideoComesBeforeItsYouTubeTrailer() {
        val trailers = ServerArt(videoUrl = "lumen-server:/v.mp4", youtubeId = "dQw4w9WgXcQ").trailers("Game")
        assertEquals("lumen-server:/v.mp4", trailers[0].mp4Url)
        assertEquals("dQw4w9WgXcQ", trailers[1].youtubeId)
        assertTrue(ServerArt().trailers("Game").isEmpty())
    }
}
