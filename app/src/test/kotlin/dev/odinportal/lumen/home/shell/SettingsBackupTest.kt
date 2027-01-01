package dev.odinportal.lumen.home.shell

import dev.odinportal.lumen.core.settings.Look
import dev.odinportal.lumen.core.settings.HomeBackground
import dev.odinportal.lumen.core.settings.BaseTone
import dev.odinportal.lumen.core.settings.Accent
import dev.odinportal.lumen.core.session.BackedUpSession
import dev.odinportal.lumen.core.settings.MediaConsent
import dev.odinportal.lumen.core.settings.MediaDownloads
import dev.odinportal.lumen.core.settings.NoticeTime
import dev.odinportal.lumen.core.settings.NotificationSettings
import dev.odinportal.lumen.core.settings.TrailerDelay
import dev.odinportal.lumen.core.settings.TextSize
import dev.odinportal.lumen.core.settings.UiSettings
import dev.odinportal.lumen.core.settings.UiSize
import dev.odinportal.lumen.home.display.RefreshPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SettingsBackupTest {
    private val current = SettingsBackup(
        swapConfirmBack = false,

        interfaceSounds = true,
        soundVolume = 80,
        trailerSound = false,
        gameSongs = true,
        songsWithoutTrailers = false,
        musicVolume = 50,

        batterySaver = BatterySaver.WHEN_LOW,
        refreshPolicy = RefreshPolicy.DYNAMIC,
        ui = UiSettings(),
        downloads = MediaDownloads(),
        favourites = emptySet(),
        hidden = emptySet(),
    )

    @Test
    fun aBackupReadsBackAsItWasSaved() {
        val saved = current.copy(
            swapConfirmBack = true,

            soundVolume = 35,

            batterySaver = BatterySaver.ON,
            refreshPolicy = RefreshPolicy.ALWAYS_LOW,
            ui = UiSettings(uiSize = UiSize.LARGE, textSize = TextSize.P130, reducedMotion = true, look = Look(Accent.GAME, BaseTone.DARK, HomeBackground.PICTURE, "gruvbox/5-leaves.jpg")),
            downloads = MediaDownloads(consent = MediaConsent.ALLOWED, trailers = false, paused = true),
            favourites = setOf("android:com.miHoYo.GenshinImpact", "gamenative:STEAM:1687950"),
            hidden = setOf("android:dev.nxnative.android.peanuts"),
        )
        assertEquals(saved, SettingsBackup.fromJson(saved.toJson(), current))
    }

    /** Pause downloads is backed up; a backup from before it keeps what is set now. */
    @Test
    fun pausedDownloadsAreBackedUp() {
        val paused = current.copy(downloads = MediaDownloads(paused = true))
        assertEquals(true, SettingsBackup.fromJson(paused.toJson(), current).downloads?.paused)
        assertEquals(false, SettingsBackup.fromJson(current.toJson(), paused).downloads?.paused)
        val old = """{"lumenBackup":1,"downloads":{"consent":"ALLOWED","gameArt":true,"trailers":true,"trailerCache":"MB_300"}}"""
        assertEquals(true, SettingsBackup.fromJson(old, paused).downloads?.paused)
    }

    /** Second screen is backed up; a backup from before it keeps what is set now. */
    @Test
    fun theSecondScreenSwitchIsBackedUp() {
        val on = current.copy(ui = UiSettings(secondScreen = true))
        val off = current.copy(ui = UiSettings(secondScreen = false))
        assertEquals(false, SettingsBackup.fromJson(off.toJson(), on).ui.secondScreen)
        assertEquals(true, SettingsBackup.fromJson(on.toJson(), off).ui.secondScreen)
        assertEquals(false, SettingsBackup.fromJson("""{"lumenBackup":1,"ui":{"oledBlack":true}}""", off).ui.secondScreen)
    }

    @Test
    fun emulatorChoicesAreBackedUpAndAnOlderBackupKeepsThem() {
        val choices = dev.odinportal.lumen.core.library.EmulatorChoices(
            systems = mapOf("psx" to "com.retroarch.aarch64", "psp" to "org.ppsspp.ppssppgold"),
            games = mapOf("rom:psx:primary:ROMs/psx/Crash = Bandicoot.chd" to "com.github.stenzek.duckstation"),
            runners = mapOf("gamenative:STEAM:1245620" to "com.winlator.cmod"),
        )
        val saved = current.copy(emulators = choices)
        assertEquals(saved, SettingsBackup.fromJson(saved.toJson(), current))
        // a backup from before emulator choices keeps what is set now
        assertEquals(choices, SettingsBackup.fromJson("""{"lumenBackup":1,"shell":{"musicVolume":40}}""", saved).emulators)
        // an empty one clears them
        assertEquals(
            dev.odinportal.lumen.core.library.EmulatorChoices(),
            SettingsBackup.fromJson(current.toJson(), saved).emulators,
        )
    }

    @Test
    fun theCollectionOrderAndCollectionsAreBackedUpAndAnOlderBackupKeepsThem() {
        val saved = current.copy(
            collectionOrder = CollectionOrder.RECENTLY_ADDED,
            collections = listOf(GameCollection("a", "Couch co-op", listOf("g1", "gamenative:STEAM:1687950")), GameCollection("b", "Empty")),
        )
        assertEquals(saved, SettingsBackup.fromJson(saved.toJson(), current))
        // a backup from before collections keeps what is set now
        val old = """{"lumenBackup":1,"shell":{"musicVolume":40}}"""
        assertEquals(saved.collections, SettingsBackup.fromJson(old, saved).collections)
        assertEquals(CollectionOrder.RECENTLY_ADDED, SettingsBackup.fromJson(old, saved).collectionOrder)
        // one saved with none clears them
        assertTrue(SettingsBackup.fromJson(current.toJson(), saved).collections.isEmpty())
    }

    @Test
    fun theClockFormatIsBackedUpIncludingAndroidsOwn() {
        for (choice in listOf(true, false, null)) {
            val saved = current.copy(ui = current.ui.copy(clock24Hour = choice))
            assertEquals(choice, SettingsBackup.fromJson(saved.toJson(), current.copy(ui = current.ui.copy(clock24Hour = true))).ui.clock24Hour)
        }
        // a backup from before the setting keeps what is set now
        assertEquals(true, SettingsBackup.fromJson("""{"lumenBackup":1,"ui":{"oledBlack":true}}""", current.copy(ui = current.ui.copy(clock24Hour = true))).ui.clock24Hour)
    }

    @Test
    fun backgroundMusicIsBackedUpAndAnOlderBackupKeepsIt() {
        val saved = current.copy(backgroundMusic = false)
        assertEquals(saved, SettingsBackup.fromJson(saved.toJson(), current))
        assertTrue(saved.toJson().contains("\"backgroundMusic\": false"))
        // a backup from before the switch keeps what is set now
        assertFalse(SettingsBackup.fromJson("""{"lumenBackup":1,"shell":{"musicVolume":40}}""", saved).backgroundMusic)
        assertTrue(SettingsBackup.fromJson("""{"lumenBackup":1,"shell":{"musicVolume":40}}""", current).backgroundMusic)
    }

    @Test
    fun theShadeTheTrailerDelayNotificationsAndTheStartUpSoundAreBackedUp() {
        val saved = current.copy(
            ui = UiSettings(
                startUpSound = false,
                library = dev.odinportal.lumen.core.settings.LibrarySettings(
                    trailerDelay = TrailerDelay.S5,
                    backgroundShade = 50,
                ),
                notifications = NotificationSettings(sessionCard = false, progressCards = false, sound = false, time = NoticeTime.SHORT, updateChecks = false),
            ),
        )
        assertEquals(saved, SettingsBackup.fromJson(saved.toJson(), current))
        // an older backup without them keeps what is set now
        val older = """{"lumenBackup":1,"ui":{"themeId":"kanagawa"}}"""
        assertEquals(saved.ui.library, SettingsBackup.fromJson(older, saved).ui.library)
        assertEquals(saved.ui.notifications, SettingsBackup.fromJson(older, saved).ui.notifications)
    }

    @Test
    fun layoutAndAccountSettingsAreBackedUpAndAnOlderBackupKeepsThem() {
        val saved = current.copy(
            ui = UiSettings(
                library = dev.odinportal.lumen.core.settings.LibrarySettings(logos = false),
                steamAutoSync = false,
            ),
        )
        assertEquals(saved, SettingsBackup.fromJson(saved.toJson(), current))
        // a backup from before them keeps what is set now
        val older = """{"lumenBackup":1,"ui":{"themeId":"kanagawa","spotlight":{"storeCard":true},"library":{"genres":true}}}"""
        val read = SettingsBackup.fromJson(older, saved).ui
        assertEquals(saved.ui.library, read.library)
        assertFalse(read.steamAutoSync)
    }

    /** LumenDo: what the file doesn't know of (Auto backup, its day) stays as it is set on the device. */
    @Test
    fun aRestoreNeverResetsASettingThatIsNotInTheFile() {
        val here = current.copy(ui = UiSettings(autoBackup = true, autoBackupDay = "2027-01-01", playTrailers = false))
        assertEquals(here.ui, SettingsBackup.fromJson("""{"lumenBackup":1,"ui":{}}""", here).ui)
        assertTrue(SettingsBackup.fromJson(current.toJson(), here).ui.autoBackup)
        assertTrue(SettingsBackup.fromJson(current.toJson(), here).ui.playTrailers)
    }

    @Test
    fun whatAFileLeavesOutKeepsTheCurrentValue() {
        val partial = """{"lumenBackup":1,"shell":{"soundVolume":140,"homeMode":"NOT_A_MODE"},"ui":{"themeId":"kanagawa"}}"""
        val read = SettingsBackup.fromJson(partial, current)
        assertEquals("volumes are kept in range", 100, read.soundVolume)
        assertEquals("a backup from the themes gives the nearest look", Look(Accent.WHITE, picture = "kanagawa/1-kanagawa.jpg"), read.ui.look)
        assertEquals(current.ui.uiSize, read.ui.uiSize)
        assertEquals(current.favourites, read.favourites)
    }

    @Test
    fun aBackupHoldsNoSignInsOrFolders() {
        val json = current.copy(favourites = setOf("a")).toJson()
        listOf("token", "key", "folder", "steam").forEach { assertFalse(it, json.contains(it, ignoreCase = true)) }
    }

    @Test(expected = IllegalArgumentException::class)
    fun anotherFileIsNotTakenForABackup() {
        SettingsBackup.fromJson("""{"name":"something else"}""", current)
    }

    @Test
    fun theBackupSaysWhatItIs() {
        assertTrue(current.toJson().contains("\"lumenBackup\": 1"))
    }

    @Test
    fun theRetroAchievementsUsernameIsBackedUpButNeverTheKey() {
        val saved = current.copy(retroAchievementsUser = "Player_1")
        val json = saved.toJson()
        assertTrue(json.contains("Player_1"))
        assertFalse(org.json.JSONObject(json).getJSONObject("retroAchievements").has("key"))
        assertEquals("Player_1", SettingsBackup.fromJson(json, current).retroAchievementsUser)
    }

    @Test
    fun aBackupWithoutAUsernameKeepsTheCurrentOne() {
        val older = current.toJson()
        assertEquals("Me", SettingsBackup.fromJson(older, current.copy(retroAchievementsUser = "Me")).retroAchievementsUser)
        val bad = org.json.JSONObject(older).put("retroAchievements", org.json.JSONObject().put("username", "not valid!")).toString()
        assertEquals(null, SettingsBackup.fromJson(bad, current).retroAchievementsUser)
    }

    /** What the home shows is backed up; an older backup keeps what is set now. */
    @Test
    fun theLibraryChoicesAreBackedUpAndAnOlderBackupKeepsThem() {
        val saved = current.copy(
            ui = UiSettings(library = dev.odinportal.lumen.core.settings.LibrarySettings(trailers = false, genres = false, achievements = false)),
        )
        assertEquals(saved, SettingsBackup.fromJson(saved.toJson(), current))
        assertEquals(saved, SettingsBackup.fromJson("""{"lumenBackup":1,"shell":{},"ui":{}}""", saved))
    }

    /** Loading screen over games off (Lumen never turns its service on) is backed up; an older backup keeps it as set. */
    @Test
    fun theLoadingScreenOptOutIsBackedUp() {
        assertTrue(current.loadingScreen)
        val off = current.copy(loadingScreen = false)
        assertEquals(off, SettingsBackup.fromJson(off.toJson(), current))
        assertEquals(off, SettingsBackup.fromJson("""{"lumenBackup":1,"shell":{},"ui":{}}""", off))
        val d = ShellPreferenceDefaults
        val changed = dev.odinportal.lumen.home.screens.changedSettings(
            UiSettings(), null, d.SWAP_CONFIRM_BACK, d.INTERFACE_SOUNDS, d.SOUND_VOLUME, d.TRAILER_SOUND, d.GAME_SONGS,
            d.SONGS_WITHOUT_TRAILERS, d.MUSIC_VOLUME, d.BATTERY_SAVER, d.REFRESH_POLICY,
            loadingScreen = false,
        )
        assertEquals(setOf("launch_cover"), changed)
    }

    /** Play history rides along in the file; an older file without it restores no sessions and still reads. */
    @Test
    fun playHistoryIsBackedUpAndAnOlderBackupHasNone() {
        val sessions = listOf(
            BackedUpSession("android:com.a", "com.a", "ANDROID_NATIVE", 1_000, 61_000, "USAGE_STATS"),
            BackedUpSession("rom:snes:zelda", "com.retroarch", "EMULATION", 100_000, 160_000, null),
        )
        val saved = current.copy(playHistory = sessions)
        assertEquals(sessions, SettingsBackup.fromJson(saved.toJson(), current).playHistory)
        assertFalse(current.toJson().contains("playHistory"))
        val older = """{"lumenBackup":1,"shell":{"soundVolume":20}}"""
        val read = SettingsBackup.fromJson(older, current.copy(playHistory = sessions))
        assertEquals(emptyList<BackedUpSession>(), read.playHistory)
        assertEquals(20, read.soundVolume)
    }

    @Test
    fun brokenPlaySessionsInAFileAreSkipped() {
        val text = """{"lumenBackup":1,"playHistory":[{"game":"","start":5,"end":9},{"game":"g","start":9,"end":5},{"game":"g"},"x",
            {"game":"g","package":"p","source":"S","start":10,"end":20}]}"""
        assertEquals(listOf(BackedUpSession("g", "p", "S", 10, 20, null)), SettingsBackup.fromJson(text, current).playHistory)
    }
}
