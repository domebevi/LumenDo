package dev.odinportal.lumen.home.screens

import dev.odinportal.lumen.core.settings.UiSettings
import dev.odinportal.lumen.home.display.RefreshPolicy
import dev.odinportal.lumen.home.fakes.fakeGame
import dev.odinportal.lumen.home.shell.BatterySaver
import dev.odinportal.lumen.home.shell.CollectionOrder
import dev.odinportal.lumen.home.shell.ShellPreferenceDefaults
import dev.odinportal.lumen.home.ui.GameView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class CollectionOrderTest {
    /** Beta: played last, longest. alpha: never played, newest. Gamma: played first, a little, oldest (from before v8). Delta: = Beta. */
    private val beta = view(1, "Beta", lastPlayed = 9_000, played = 600_000, added = 2_000)
    private val alpha = view(2, "alpha", lastPlayed = null, played = 0, added = 5_000)
    private val gamma = view(3, "Gamma", lastPlayed = 1_000, played = 60_000, added = 0)
    private val delta = view(4, "Delta", lastPlayed = 9_000, played = 600_000, added = 2_000)
    private val games = listOf(gamma, delta, alpha, beta)

    private fun view(i: Int, title: String, lastPlayed: Long?, played: Long, added: Long) = GameView(
        fakeGame(i).copy(title = title, lastPlayedAtMillis = lastPlayed, totalPlayMillis = played, addedAtMillis = added),
        null,
    )

    private fun titles(list: List<GameView>) = list.map { it.title }

    @Test
    fun nameIsAToZWhateverTheCase() {
        assertEquals(listOf("alpha", "Beta", "Delta", "Gamma"), titles(collectionSorted(games, CollectionOrder.NAME)))
    }

    @Test
    fun lastPlayedPutsTheLatestFirstAndNeverPlayedLast() {
        assertEquals(listOf("Beta", "Delta", "Gamma", "alpha"), titles(collectionSorted(games, CollectionOrder.LAST_PLAYED)))
    }

    @Test
    fun mostPlayedPutsTheLongestFirstWithTiesByName() {
        assertEquals(listOf("Beta", "Delta", "Gamma", "alpha"), titles(collectionSorted(games, CollectionOrder.MOST_PLAYED)))
    }

    @Test
    fun recentlyAddedPutsTheNewestFirstAndGamesFromBeforeLast() {
        assertEquals(listOf("alpha", "Beta", "Delta", "Gamma"), titles(collectionSorted(games, CollectionOrder.RECENTLY_ADDED)))
    }

    @Test
    fun sortStepsThroughEveryOrderAndBack() {
        assertEquals(CollectionOrder.NAME, ShellPreferenceDefaults.COLLECTION_ORDER)
        val seen = generateSequence(CollectionOrder.NAME) { it.next() }.take(CollectionOrder.entries.size + 1).toList()
        assertEquals(CollectionOrder.entries + CollectionOrder.NAME, seen)
        assertEquals(listOf("Name", "Last played", "Most played", "Recently added"), CollectionOrder.entries.map { it.label })
    }

    @Test
    fun aChangedCollectionOrderShowsInChanged() {
        val d = ShellPreferenceDefaults
        fun changed(order: CollectionOrder) = changedSettings(
            UiSettings(), null, d.SWAP_CONFIRM_BACK, d.INTERFACE_SOUNDS, d.SOUND_VOLUME, d.TRAILER_SOUND, d.STORE_TRAILERS, d.GAME_SONGS,
            d.SONGS_WITHOUT_TRAILERS, d.MUSIC_VOLUME, BatterySaver.WHEN_LOW, RefreshPolicy.DYNAMIC,
            collectionOrder = order,
        )
        assertFalse(SettingsKeys.COLLECTION_ORDER in changed(CollectionOrder.NAME))
        assertTrue(SettingsKeys.COLLECTION_ORDER in changed(CollectionOrder.MOST_PLAYED))
    }

    @Test
    fun theSettingsSitWhereExpected() {
        // shared by Library, Shelf and Art Book: in Home Screen's own section (user, 2026-12-07)
        assertEquals(SettingsGroup.START_UP, settingsGroupOf(SettingsKeys.COLLECTION_ORDER))
        assertEquals("Home", settingsSectionOf(SettingsKeys.COLLECTION_ORDER))
        assertEquals(SettingsGroup.START_UP, settingsGroupOf(SettingsKeys.COLLECTIONS))
        assertEquals("Games shown", settingsSectionOf(SettingsKeys.COLLECTIONS))
    }

}
