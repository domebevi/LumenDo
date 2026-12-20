package dev.odinportal.lumen.core.romm

import dev.odinportal.lumen.core.library.Emulation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A RomM server's answers (RomM 4's shapes, backend/endpoints) as Lumen reads them. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RomMTest {
    @Test
    fun platformsMapToLumensSystemsAndOthersAreLeftOut() {
        val platforms = RomMApi.parsePlatforms(
            """[{"id":1,"slug":"gbc","fs_slug":"gbc","name":"Game Boy Color","igdb_slug":"gbc","rom_count":3,"custom_name":null},
               {"id":2,"slug":"ngc","fs_slug":"gamecube","name":"GameCube","igdb_slug":"ngc","rom_count":1},
               {"id":3,"slug":"win","fs_slug":"win","name":"PC","igdb_slug":"win","rom_count":9}]""",
        )
        assertEquals(listOf("gbc", "gc", null), platforms.map { RomMApi.systemFor(it)?.id })
        assertEquals("Game Boy Color", platforms[0].name)
    }

    @Test
    fun savesReadFromAListOrOneSave() {
        // LumenDo: RomM 5.4.1 SaveSchema (backend/endpoints/responses/assets.py)
        val list = RomMApi.parseSaves(
            """[{"id":7,"rom_id":11,"user_id":1,"file_name":"lumendo-saves.zip","emulator":"lumendo","updated_at":"2026-12-20T18:00:00Z","file_size_bytes":2048},
               {"id":8,"rom_id":11,"file_name":null,"updated_at":"2026-12-20T18:00:00Z"}]""",
        )
        assertEquals(1, list.size)
        assertEquals(RomMSave(7, 11, "lumendo-saves.zip", "lumendo", "2026-12-20T18:00:00Z", 2048), list.single())
        val one = RomMApi.parseSaves("""{"id":9,"rom_id":11,"file_name":"a.srm","emulator":null,"updated_at":"2026-12-21T09:00:00Z"}""")
        assertNull(one.single().emulator)
    }

    @Test
    fun aPlatformsLogoIsItsHttpsUrlLogo() {
        // LumenDo (user, 2026-12-20): the platform's logo from the server, when it found one
        val platforms = RomMApi.parsePlatforms(
            """[{"id":1,"slug":"ngc","fs_slug":"gc","name":"GameCube","url_logo":"https://images.igdb.com/igdb/image/upload/t_1080p/pl7a.jpg"},
               {"id":2,"slug":"ps2","fs_slug":"ps2","name":"PlayStation 2","url_logo":""},
               {"id":3,"slug":"psx","fs_slug":"psx","name":"PlayStation","url_logo":null}]""",
        )
        assertEquals("https://images.igdb.com/igdb/image/upload/t_1080p/pl7a.jpg", platforms[0].logoUrl)
        assertNull(platforms[1].logoUrl)
        assertNull(platforms[2].logoUrl)
    }

    @Test
    fun aPageOfRomsAndAnOlderServersPlainListBothRead() {
        val (page, total) = RomMApi.parseRoms(
            """{"items":[{"id":11,"name":"uCity","fs_name":"uCity.gbc","fs_size_bytes":131072,"platform_id":1,"has_multiple_files":false},
                         {"id":12,"name":null,"fs_name":"Some Game (USA).gbc","fs_size_bytes":5,"platform_id":1}],"total":2,"limit":500,"offset":0}""",
        )
        assertEquals(2, total)
        assertEquals(listOf("uCity", "Some Game"), page.map { it.name })
        val (list, none) = RomMApi.parseRoms("""[{"id":1,"fs_name":"a.nes","platform_id":2}]""")
        assertNull(none)
        assertEquals("a.nes", list.single().fileName)
    }

    @Test
    fun aRomIsANotInstalledEmulatorGameOfItsSystem() {
        val rom = RomMRom(11, "uCity", "uCity.gbc", 131072, 1, false, null)
        val game = RomMApi.entry("abcd", rom, Emulation.system("gbc")!!, "http://192.168.1.50:8080")
        assertEquals("romm:abcd:11", game.id)
        assertEquals("gbc", game.launchExtras[Emulation.EXTRA_SYSTEM])
        assertTrue(RomMApi.isRomM(game.launchExtras))
        assertEquals(dev.odinportal.lumen.core.library.InstallState.NOT_INSTALLED, game.installState)
    }

    @Test
    fun plainHttpOnlyReachesTheHomeNetwork() {
        for (host in listOf("192.168.1.50", "10.0.0.2", "172.20.1.1", "localhost", "romm.local", "nas", "100.80.1.2")) assertTrue(host, RomMClient.isLocal(host))
        for (host in listOf("romm.example.com", "8.8.8.8", "172.32.0.1")) assertFalse(host, RomMClient.isLocal(host))
        assertEquals("http://192.168.1.50:8080", RomMClient.parseAddress("192.168.1.50:8080/").toString())
        assertNull(RomMClient.parseAddress("  "))
    }

    @Test
    fun aCoverGoesAsOneFileInAMultipartBody() {
        val body = String(RomMApi.multipartFile("B", "artwork", "cover.webp", "image/webp", "RIFF".toByteArray()), Charsets.UTF_8)
        assertEquals(
            "--B\r\nContent-Disposition: form-data; name=\"artwork\"; filename=\"cover.webp\"\r\nContent-Type: image/webp\r\n\r\nRIFF\r\n--B--\r\n",
            body,
        )
        val updated = RomMApi.parseUpdated("""{"id":5,"updated_at":"2026-12-19T21:00:00+00:00","path_cover_large":"/assets/romm/resources/roms/1/5/cover/big.png?ts=x"}""")
        assertEquals("2026-12-19T21:00:00+00:00", updated.updatedAt)
        assertEquals("/assets/romm/resources/roms/1/5/cover/big.png?ts=x", updated.coverPath)
    }

    @Test
    fun theCoverIsPutToTheRomWithTheLoginAndARefusalIsToldApart() {
        val server = java.net.ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1"))
        val seen = java.util.concurrent.ArrayBlockingQueue<String>(2)
        val json = """{"updated_at":"2026-12-19T21:00:00+00:00"}"""
        val answers = listOf(
            "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${json.length}\r\n\r\n$json",
            "HTTP/1.1 403 Forbidden\r\nContent-Length: 2\r\n\r\n{}",
        )
        val thread = Thread {
            for (answer in answers) {
                server.accept().use { socket ->
                    val input = java.io.BufferedInputStream(socket.getInputStream())
                    val head = StringBuilder()
                    var length = 0
                    while (true) {
                        val line = RomMClient.readLine(input) ?: break
                        if (line.isEmpty()) break
                        head.append(line).append('\n')
                        if (line.startsWith("Content-Length:", ignoreCase = true)) length = line.substringAfter(':').trim().toInt()
                    }
                    val body = ByteArray(length)
                    var read = 0
                    while (read < length) read += input.read(body, read, length - read).takeIf { it > 0 } ?: break
                    seen.put(head.toString() + String(body, Charsets.ISO_8859_1))
                    socket.getOutputStream().apply { write(answer.toByteArray(Charsets.ISO_8859_1)); flush() }
                }
            }
        }.apply { isDaemon = true; start() }
        try {
            val client = RomMClient(RomMConfig("http://127.0.0.1:${server.localPort}", "dome", "pw"))
            val updated = client.uploadCover(5, "RIFFwebp".toByteArray())
            assertEquals("2026-12-19T21:00:00+00:00", updated.updatedAt)
            val request = seen.take()
            assertTrue(request, request.startsWith("PUT /api/roms/5 HTTP/1.1\n"))
            assertTrue(request, request.contains("Authorization: Basic "))
            assertTrue(request, request.contains("Content-Type: multipart/form-data; boundary="))
            assertTrue(request, request.contains("name=\"artwork\"; filename=\"cover.webp\""))
            assertTrue(request, request.contains("RIFFwebp"))
            try {
                client.uploadCover(5, "RIFFwebp".toByteArray())
                throw AssertionError("a refusal should throw")
            } catch (_: RomMReadOnlyException) {
            }
        } finally {
            thread.join(5_000)
            server.close()
        }
    }
}
