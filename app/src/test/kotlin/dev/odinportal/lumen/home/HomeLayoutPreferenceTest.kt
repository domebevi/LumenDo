package dev.odinportal.lumen.home

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dev.odinportal.lumen.home.shell.HomeMode
import dev.odinportal.lumen.home.shell.Profile
import dev.odinportal.lumen.home.shell.ProfileBook
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * LumenDo: the Shelf is the only home (user, 2026-12-12). Whatever layout an earlier build stored (Spotlight, Lumen's
 * Library grid, Art Book), the home opens on the Shelf, and older builds still only ever read values they know.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class HomeLayoutPreferenceTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val file get() = context.getSharedPreferences(SharedPrefsShellPreferences.FILE_NAME, Context.MODE_PRIVATE)

    @Before
    fun clear() {
        file.edit().clear().commit()
    }

    @Test
    fun nothingStoredOpensTheShelf() {
        assertEquals(HomeMode.SHELF, SharedPrefsShellPreferences(context).homeMode.value)
    }

    @Test
    fun everyLayoutAnEarlierBuildStoredOpensTheShelf() {
        for (stored in listOf("SPOTLIGHT", "LIBRARY", "GAME_LIBRARY", "ART_BOOK", "NOT_A_LAYOUT")) {
            file.edit().clear().putString("home_layout", stored).putString("home_mode", "SPOTLIGHT").commit()
            assertEquals(stored, HomeMode.SHELF, SharedPrefsShellPreferences(context).homeMode.value)
        }
    }

    @Test
    fun choosingSpotlightStillLeavesTheShelf() {
        val prefs = SharedPrefsShellPreferences(context)
        prefs.setHomeMode(HomeMode.SPOTLIGHT)
        assertEquals(HomeMode.SHELF, prefs.homeMode.value)
        assertEquals(HomeMode.SHELF, SharedPrefsShellPreferences(context).homeMode.value)
        // what older builds read: the Shelf's old id
        assertEquals("LIBRARY", file.getString("home_mode", null))
    }

    @Test
    fun storageIdsKeepTheOldNameForShelfAndForgetTheRemovedLayouts() {
        assertEquals(HomeMode.SHELF, HomeMode.fromStorage("LIBRARY"))
        assertEquals(null, HomeMode.fromStorage("GAME_LIBRARY"))
        assertEquals(null, HomeMode.fromStorage("ART_BOOK"))
        assertEquals("ids are unique", HomeMode.entries.size, HomeMode.entries.map { it.storageId }.toSet().size)
    }

    @Test
    fun aProfileSavedWithARemovedLayoutOpensTheShelf() {
        val shelf = Profile("p", "Alex", "selene", emptySet(), HomeMode.SHELF)
        val json = ProfileBook(listOf(shelf), activeId = "p").toJson()
        assertEquals(HomeMode.SHELF, ProfileBook.fromJson(json).profiles.single().homeMode)
        val grid = json.replace("\"home\":\"LIBRARY\"", "\"home\":\"GAME_LIBRARY\"")
        assertEquals(HomeMode.SHELF, ProfileBook.fromJson(grid).profiles.single().homeMode)
    }
}
