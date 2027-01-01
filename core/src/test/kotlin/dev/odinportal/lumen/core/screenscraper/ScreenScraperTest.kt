package dev.odinportal.lumen.core.screenscraper

import dev.odinportal.lumen.core.db.GameEntity
import dev.odinportal.lumen.core.library.Emulation
import dev.odinportal.lumen.core.library.GameSource
import dev.odinportal.lumen.core.metadata.HttpNotFoundException
import dev.odinportal.lumen.core.metadata.ServerArt
import dev.odinportal.lumen.core.metadata.ServerArtSource
import dev.odinportal.lumen.core.retro.RomFileInfo
import dev.odinportal.lumen.core.retro.RomFiles
import dev.odinportal.lumen.core.steam.MemoryStorage
import dev.odinportal.lumen.core.steam.XorCipher
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.time.Instant

/** LumenDo (user, 2027-01-01): the ROMs' art straight from ScreenScraper, without a RomM server. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ScreenScraperTest {
    private val login = ScreenScraperLogin("dome", "p&ss", "dev", "dev secret")
    private val http = FakeHttp()
    private val storage = MemoryStorage()
    private var size = 9L
    private val files = object : RomFiles {
        override suspend fun info(documentUri: String) = RomFileInfo("", size, 0)
        override fun open(documentUri: String): InputStream = "123456789".byteInputStream()
    }
    private var now = Instant.parse("2027-01-01T12:00:00Z").toEpochMilli()

    private fun scraper() = ScreenScraper(RuntimeEnvironment.getApplication(), ScreenScraperStore(XorCipher(), storage), http, files) { now }

    private suspend fun connected(): ScreenScraper = scraper().also {
        http.answers += "ssuserInfos" to Reply(200, ACCOUNT)
        assertNull(it.connect("dome", "p&ss", "dev", "dev secret"))
        http.asked.clear()
    }

    private fun rom(system: String = "megadrive", file: String = "Sonic The Hedgehog (USA, Europe).md") = GameEntity(
        id = "rom:$file", source = GameSource.EMULATION.name, title = Emulation.titleOf(file), packageName = "", componentClass = null,
        iconUri = null, coverUri = null, heroUri = null, logoUri = null,
        launchExtras = mapOf(Emulation.EXTRA_SYSTEM to system, Emulation.EXTRA_DOCUMENT_ID to "primary:ROMs/$system/$file", Emulation.EXTRA_DOCUMENT_URI to "content://roms/$file"), updatedAt = 0,
    )

    @Test
    fun everySystemLumenDoPlaysHasItsNumber() {
        for (system in Emulation.systems) assertNotNull(system.id, ScreenScraperApi.systemId(system.id, "Game.zip"))
        assertEquals(106, ScreenScraperApi.systemId("nes", "Game.FDS"))
        assertEquals(114, ScreenScraperApi.systemId("pcengine", "Game.chd"))
        assertEquals(13, ScreenScraperApi.systemId("gc", "Game.iso"))
    }

    @Test
    fun aGamesMediaAndTextAreReadForTheFilesRegion() {
        val art = ScreenScraperApi.parseGame(SONIC, "megadrive", "Sonic The Hedgehog (Japan).md")!!
        assertEquals("the file's own region first", listOf(media("box-2D(jp)")), art.coverUrls)
        assertEquals(listOf(media("box-2D(wor)")), ScreenScraperApi.parseGame(SONIC, "megadrive", "Sonic.md")!!.coverUrls)
        assertEquals(listOf(media("fanart")), art.heroUrls)
        assertEquals(listOf(media("wheel-hd(wor)"), media("wheel(wor)")), art.logoUrls)
        assertEquals(listOf(media("ss(wor)")), art.spareScreenshotUrls)
        assertEquals(media("video-normalized"), art.videoUrl)
        assertEquals("A fast hedgehog.", art.description)
        assertEquals("Sonic Team", art.developer)
        assertEquals("SEGA", art.publisher)
        assertEquals("Jul 26, 1991", art.releaseDate)
        assertEquals(listOf("Platform"), art.genres)
        assertEquals(90, art.communityScore)
    }

    @Test
    fun aBoxThatIsNotUprightOnlyStandsInForAMissingCover() {
        val art = ScreenScraperApi.parseGame(SONIC, "snes", "Sonic.sfc")!!
        assertTrue(art.coverUrls.isEmpty())
        assertEquals(listOf(media("box-2D(wor)")), art.spareCoverUrls)
    }

    @Test
    fun aBiosOrAnEmptyAnswerIsNoGame() {
        assertNull(ScreenScraperApi.parseGame("""{"response":{"jeu":{"id":"1","notgame":"true","medias":[]}}}""", "psx", "bios.bin"))
        assertNull(ScreenScraperApi.parseGame("""{"response":{"jeu":{"id":"1","noms":[{"region":"ss","text":"ZZZ(notgame):Bios"}]}}}""", "psx", "bios.bin"))
        assertNull(ScreenScraperApi.parseGame("""{"response":{}}""", "psx", "Game.chd"))
    }

    @Test
    fun aBareBackslashInATextDoesNotLoseTheGame() {
        val text = """{"response":{"jeu":{"id":"1","synopsis":[{"langue":"en","text":"Left\Right \"and\" back"}]}}}"""
        assertNotNull(ScreenScraperApi.parseGame(text, "nes", "Game.nes")!!.description)
    }

    @Test
    fun theLoginsLeaveTheMediaAddressesAndOnlyGoToScreenScraper() {
        val reference = ScreenScraperApi.mediaReference("https://neoclone.screenscraper.fr/api2/mediaJeu.php?devid=x&devpassword=y&softname=z&ssid=a&sspassword=b&jeuid=3&media=box-2D(wor)")!!
        assertEquals(media("box-2D(wor)"), reference)
        val url = ScreenScraperApi.mediaUrl(reference, login)!!
        assertTrue(url, url.endsWith("&media=box-2D(wor)&devid=dev&devpassword=dev+secret&softname=LumenDo&ssid=dome&sspassword=p%26ss"))
        assertNull(ScreenScraperApi.mediaReference("https://screenscraper.fr.evil.example/api2/mediaJeu.php?media=x"))
        assertNull(ScreenScraperApi.mediaUrl(ScreenScraperApi.MEDIA_PREFIX + "http://www.screenscraper.fr/x?y=1", login))
        assertFalse(login.toString().contains("secret"))
    }

    @Test
    fun theLoginsAreCheckedThenKeptSealed() = runBlocking {
        val scraper = scraper()
        http.answers += "ssuserInfos" to Reply(403, "Erreur de login : Vérifier vos identifiants développeur !")
        assertEquals(ScreenScraper.NOT_TAKEN, scraper.connect("dome", "x", "dev", "y"))
        assertTrue(storage.values.isEmpty())
        http.answers["ssuserInfos"] = Reply(200, ACCOUNT)
        assertNull(scraper.connect(" dome ", "p&ss", "dev", "dev secret"))
        assertEquals("dome", scraper.state.value.user)
        assertEquals(ScreenScraperQuota(12, 20000), scraper.state.value.quota)
        // the developer login typed once is kept when only the account changes
        assertNull(scraper.connect("other", "pw", "", ""))
        assertTrue(http.asked.last().contains("devid=dev&devpassword=dev+secret") && http.asked.last().contains("ssid=other"))
        assertEquals("screenscraper:other", scraper().key())
        scraper.disconnect()
        assertNull(scraper().key())
    }

    @Test
    fun aRomIsFoundByItsFileNameThenByItsTitle() = runBlocking {
        val scraper = connected()
        http.answers["romnom="] = Reply(200, SONIC)
        assertEquals("SEGA", scraper.art(rom())!!.publisher)
        assertTrue(http.asked.single().contains("systemeid=1&romtype=rom&romnom=Sonic+The+Hedgehog+%28USA%2C+Europe%29.md&crc=CBF43926&romtaille=9"))

        http.answers["romnom="] = Reply(404, "Erreur : Rom/Iso/Dossier non trouvée !")
        http.answers["jeuRecherche"] = Reply(200, """{"response":{"jeux":[{"id":"3","noms":[{"region":"wor","text":"Sonic The Hedgehog"}]},{"id":"4","noms":[{"region":"wor","text":"Sonic The Hedgehog 2"}]}]}}""")
        http.answers["gameid=3"] = Reply(200, SONIC)
        assertEquals("SEGA", scraper.art(rom())!!.publisher)

        http.asked.clear()
        size = 30L * 1024 * 1024 * 1024
        assertEquals("SEGA", scraper.art(rom())!!.publisher)
        assertFalse("a file too big to read whole goes by its title", http.asked.any { "romnom=" in it })

        http.answers["jeuRecherche"] = Reply(200, """{"response":{"jeux":[{}]}}""")
        assertNull("no such game", scraper.art(rom()))
        assertFalse("a clear no is not asked again", scraper.owes(rom().source, rom().launchExtras))
        assertNull("not a ROM", scraper.art(rom().copy(source = GameSource.ANDROID_NATIVE.name)))
    }

    @Test
    fun withTheDaysRequestsUsedTheGameIsOwedUntilTomorrow() = runBlocking {
        val scraper = connected()
        http.answers["romnom="] = Reply(430, "Votre quota de scrape est dépassé pour aujourd'hui !")
        assertNull(scraper.art(rom()))
        assertNull(scraper.art(rom(file = "Other.md")))
        assertEquals("the second game cost no request", 1, http.asked.size)
        assertEquals(ScreenScraper.QUOTA, scraper.state.value.problem)
        now += 9 * HOUR // 22:00 in France
        assertFalse(scraper.owes(rom().source, rom().launchExtras))
        now += 3 * HOUR
        assertTrue(scraper.owes(rom().source, rom().launchExtras))
        http.answers["romnom="] = Reply(200, SONIC)
        assertNotNull(scraper.art(rom()))
        assertNull(scraper.state.value.problem)
        assertFalse(scraper.owes(rom().source, rom().launchExtras))
    }

    @Test
    fun aPictureThatFailsLeavesTheOtherSourcesTheirTurnAndIsAskedForLessEachTime() = runBlocking {
        val scraper = connected()
        http.answers["romnom="] = Reply(200, SONIC)
        val cover = scraper.art(rom())!!.coverUrls.single()
        http.answers["mediaJeu"] = Reply(200, "picture")
        assertArrayEquals("picture".toByteArray(), scraper.bytes(cover, 100))
        assertFalse(scraper.owes(rom().source, rom().launchExtras))

        http.answers.remove("mediaJeu")
        repeat(3) { assertTrue(runCatching { scraper.bytes(cover, 100) }.exceptionOrNull() is HttpNotFoundException) }
        now += HOUR
        assertTrue("one wait for the whole visit", scraper.owes(rom().source, rom().launchExtras))
        scraper.art(rom())
        runCatching { scraper.bytes(cover, 100) }
        now += HOUR
        assertFalse(scraper.owes(rom().source, rom().launchExtras))
        now += HOUR
        assertTrue(scraper.owes(rom().source, rom().launchExtras))
    }

    @Test
    fun onlyARealVideoIsSaved() = runBlocking {
        val scraper = connected()
        val file = File.createTempFile("video", ".mp4")
        http.answers["mediaJeu"] = Reply(200, "NOMEDIA")
        assertFalse(scraper.saveVideo(media("video"), file, 1000))
        assertFalse(file.exists())
        http.answers["mediaJeu"] = Reply(200, "\u0000\u0000\u0000\u0018ftypmp42")
        assertTrue(scraper.saveVideo(media("video"), file, 1000))
        assertFalse("too large", scraper.saveVideo(media("video"), file, 5))
        file.delete()
        Unit
    }

    @Test
    fun theServersArtGoesFirstAndAWholeGameAsksScreenScraperNothing() = runBlocking {
        var asked = 0
        var own: ServerArt? = ServerArt(coverUrls = listOf("lumen-server:/c"), description = "Mine")
        val server = object : Source("http://nas") {
            override suspend fun art(game: GameEntity) = own
        }
        val scraper = object : Source("screenscraper:dome") {
            override suspend fun art(game: GameEntity) = ServerArt(coverUrls = listOf(media("x")), logoUrls = listOf(media("l")), description = "Theirs").also { asked++ }
        }
        val both = RomArtSources(server, scraper)
        assertEquals("http://nas\nscreenscraper:dome", both.key())
        val art = both.art(rom())!!
        assertEquals(listOf("lumen-server:/c", media("x")), art.coverUrls)
        assertEquals(listOf(media("l")), art.logoUrls)
        assertEquals("Mine", art.description)
        own = ServerArt(listOf("a"), listOf("b"), listOf("c"), videoUrl = "d")
        both.art(rom())
        assertEquals(1, asked)
        own = null
        assertEquals("Theirs", both.art(rom())!!.description)
        assertEquals("http://nas", String(both.bytes("lumen-server:/c", 10)!!))
        assertEquals("screenscraper:dome", String(both.bytes(media("x"), 10)!!))
    }

    private abstract class Source(private val name: String) : ServerArtSource {
        override suspend fun key(): String? = name
        override fun version(source: String, extras: Map<String, String>): String? = null
        override suspend fun bytes(url: String, maxBytes: Int): ByteArray? = name.toByteArray()
        override suspend fun saveVideo(url: String, file: File, maxBytes: Long) = false
    }

    private class Reply(val status: Int, val body: String)

    /** Answers the first address that has a key of [answers] in it; anything else is a lost connection. */
    private class FakeHttp : ScreenScraperHttp {
        val answers = linkedMapOf<String, Reply>()
        val asked = mutableListOf<String>()
        override fun <T> get(url: String, read: (status: Int, body: InputStream) -> T): T {
            asked += url
            val reply = answers.entries.firstOrNull { it.key in url }?.value ?: throw IOException("down")
            return read(reply.status, reply.body.byteInputStream())
        }
    }

    private companion object {
        const val HOUR = 60 * 60_000L
        const val ACCOUNT = """{"response":{"ssuser":{"id":"dome","maxthreads":"1","requeststoday":"12","maxrequestsperday":"20000"}}}"""

        fun media(name: String) = "lumen-server:screenscraper:https://neoclone.screenscraper.fr/api2/mediaJeu.php?jeuid=3&media=$name"

        fun item(type: String, region: String?, name: String, parent: String = "jeu") =
            """{"type":"$type","parent":"$parent",${region?.let { "\"region\":\"$it\"," }.orEmpty()}"url":"https://neoclone.screenscraper.fr/api2/mediaJeu.php?devid=d&devpassword=p&softname=s&ssid=u&sspassword=q&jeuid=3&media=$name"}"""

        val SONIC = """{"response":{"ssuser":{"id":"dome","requeststoday":"13","maxrequestsperday":"20000"},"jeu":{"id":"3",
            "noms":[{"region":"wor","text":"Sonic The Hedgehog"}],"editeur":{"id":"3","text":"SEGA"},"developpeur":{"id":"4","text":"Sonic Team"},
            "note":{"text":"18"},"synopsis":[{"langue":"fr","text":"Un hérisson."},{"langue":"en","text":"A fast hedgehog."}],
            "dates":[{"region":"eu","text":"1991-06-23"},{"region":"jp","text":"1991-07-26"}],
            "genres":[{"id":"7","noms":[{"langue":"fr","text":"Plateforme"},{"langue":"en","text":"Platform"}]}],
            "medias":[${item("box-2D", "us", "company", parent = "editeur")},${item("box-2D", "jp", "box-2D(jp)")},${item("box-2D", "wor", "box-2D(wor)")},
            ${item("fanart", null, "fanart")},${item("wheel", "wor", "wheel(wor)")},${item("wheel-hd", "wor", "wheel-hd(wor)")},
            ${item("ss", "wor", "ss(wor)")},${item("video", null, "video")},${item("video-normalized", null, "video-normalized")}]}}}"""
    }
}
