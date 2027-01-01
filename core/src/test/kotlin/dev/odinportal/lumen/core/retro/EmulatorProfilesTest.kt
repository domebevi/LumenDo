package dev.odinportal.lumen.core.retro

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** LumenDo: where each emulator keeps its RetroAchievements login, and what is written there. */
@RunWith(RobolectricTestRunner::class)
class EmulatorProfilesTest {
    private val token = "AbCd1234EfGh5678"

    @Test
    fun retroArchSignsInWithItsOtherSettingsAsTheyWere() {
        val cfg = "video_driver = \"vulkan\"\ncheevos_enable = \"false\"\ncheevos_token = \"\"\ncheevos_username = \"\"\ncheevos_hardcore_mode_enable = \"true\"\n"
        val out = RetroArchProfile.signedIn(mapOf("retroarch.cfg" to cfg, "retroarch-keychain.cfg" to null), "Dome", token)
        assertEquals(
            "video_driver = \"vulkan\"\ncheevos_enable = \"true\"\ncheevos_token = \"$token\"\ncheevos_username = \"Dome\"\ncheevos_hardcore_mode_enable = \"false\"\n",
            out.getValue("retroarch.cfg"),
        )
        assertFalse("no keychain, none made", "retroarch-keychain.cfg" in out)
    }

    @Test
    fun retroArchsSealedLoginIsReplacedInItsKeychain() {
        val out = RetroArchProfile.signedIn(
            mapOf("retroarch.cfg" to "cheevos_enable = \"true\"\ncheevos_hardcore_mode_enable = \"true\"\n", "retroarch-keychain.cfg" to "cheevos_token = \"sealed\"\nsmb_client_password = \"other\"\n"),
            "Dome",
            token,
        )
        assertEquals("cheevos_token = \"$token\"\nsmb_client_password = \"other\"\ncheevos_username = \"Dome\"\n", out.getValue("retroarch-keychain.cfg"))
        // already on: hardcore is the player's own choice, and the token isn't left in the open file
        assertEquals("cheevos_enable = \"true\"\ncheevos_hardcore_mode_enable = \"true\"\n", out.getValue("retroarch.cfg"))
    }

    @Test
    fun ppssppKeepsTheTokenInAFileOfItsOwn() {
        val ini = "\u00EF\u00BB\u00BF[General]\r\nLanguage = it_IT\r\n[Achievements]\r\nAchievementsEnable = False\r\nAchievementsUserName = \r\n[Sound]\r\nEnable = True\r\n"
        val out = PpssppProfile.signedIn(mapOf("ppsspp.ini" to ini), "Dome", token)
        assertEquals(token, out.getValue("ppsspp_retroachievements.dat"))
        assertEquals(
            "\u00EF\u00BB\u00BF[General]\r\nLanguage = it_IT\r\n[Achievements]\r\nAchievementsChallengeMode = False\r\n" +
                "AchievementsEnable = True\r\nAchievementsUserName = Dome\r\n[Sound]\r\nEnable = True\r\n",
            out.getValue("ppsspp.ini"),
        )
    }

    @Test
    fun ppssppsFolderIsTheOneItsMemoryStickFileNames() {
        fun folder(text: String?) = PpssppProfile.folder("org.ppsspp.ppsspp", text, null)
        assertEquals("/storage/emulated/0/PSP/SYSTEM", folder(null))
        assertEquals("/storage/emulated/0/PSP/SYSTEM", folder("content://com.android.externalstorage.documents/tree/primary%3APSP"))
        assertEquals("/storage/1234-ABCD/SYSTEMS/PPSSPP/PSP/SYSTEM", folder("content://com.android.externalstorage.documents/tree/1234-ABCD%3ASYSTEMS%2FPPSSPP\n"))
        assertNull(folder("content://com.example.cloud/tree/x"))
    }

    @Test
    fun dolphinCsWritesItsOwnFileWhereItsSettingsSay() {
        val app = "com.joeyos.dolphinemu"
        fun folder(prefs: String?, sd: String? = "/storage/1234-ABCD") = DolphinCsProfile.folder(app, prefs, sd)
        assertEquals("/storage/emulated/0/Android/data/$app/files", folder(null))
        val sd = "<map>\n    <int name=\"userDirectoryMode\" value=\"2\" />\n</map>"
        assertEquals("/storage/1234-ABCD/dolphin-emu", folder(sd))
        assertNull(folder(sd, sd = null))
        val custom = "<map><string name=\"customUserDirPath\">/storage/1234-ABCD/SYSTEMS &amp; co/dolphin-emu</string><int name=\"userDirectoryMode\" value=\"3\" /></map>"
        assertEquals("/storage/1234-ABCD/SYSTEMS & co/dolphin-emu", folder(custom))
        val out = DolphinCsProfile.signedIn(mapOf("Config/Dolphin.ini" to "[Core]\n"), "Dome", token)
        assertEquals(
            mapOf("Config/RetroAchievements.ini" to "[Achievements]\nEnabled = True\nUsername = Dome\nApiToken = $token\nHardcoreEnabled = False\n"),
            out,
        )
        assertEquals("signed in already, nothing changes", out, DolphinCsProfile.signedIn(out, "Dome", token))
    }

    @Test
    fun armsx2TakesTheLoginFromItsDataFolder() {
        assertEquals("/storage/emulated/0/Android/data/com.armsx2/files", Armsx2Profile.folder("com.armsx2", null, null))
        assertEquals("/storage/emulated/0/ARMSX2", Armsx2Profile.folder("com.armsx2", "<map><string name=\"systemDir\">/storage/emulated/0/ARMSX2</string></map>", null))
        val out = Armsx2Profile.signedIn(mapOf("achievements.ini" to "[Achievements]\nUsername = Old\nToken = x\nLoginTimestamp = 5\n"), "Dome", token)
        assertEquals("[Achievements]\nUsername = Dome\nToken = $token\nLoginTimestamp = 5\n", out.getValue("achievements.ini"))
    }

    @Test
    fun aSectionIsAddedAndARepeatedKeyIsWrittenOnce() {
        assertEquals("[A]\nx = 1\n[B]\ny = 2\n", ConfigText.set("[A]\nx = 1\n", "B", mapOf("y" to "2")))
        assertEquals("[A]\nx = 1\n[B]\ny = 2\n", ConfigText.set("[A]\nx = 1", "B", mapOf("y" to "2")))
        assertEquals("[B]\ny = 2\n# y = 0\n[C]\ny = 9", ConfigText.set("[B]\ny = 1\n# y = 0\ny=3\n[C]\ny = 9", "B", mapOf("y" to "2")))
        assertEquals("[A]\n[B]\ny = 2", ConfigText.set("[A]\n[B]", "B", mapOf("y" to "2")))
        assertNull(ConfigText.get("[A]\nx = 1\n[B]\n", "B", "x"))
        assertTrue(EmulatorProfile.PACKAGES.all { EmulatorProfile.of(it) != null })
        assertNull("Eden has no RetroAchievements", EmulatorProfile.of("dev.eden.eden_emulator"))
    }
}
