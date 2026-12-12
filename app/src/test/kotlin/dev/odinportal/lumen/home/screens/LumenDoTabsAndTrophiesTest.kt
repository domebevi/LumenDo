package dev.odinportal.lumen.home.screens

import dev.odinportal.lumen.core.steam.GameAchievement
import dev.odinportal.lumen.core.steam.SteamAchievementInfo
import org.junit.Assert.assertEquals
import org.junit.Test

/** LumenDo (user, 2026-12-12): tabs the player hides, and the order of the game page's achievements band. */
class LumenDoTabsAndTrophiesTest {
    private val tabs = listOf(SourceTab.ALL, SourceTab.GAMENATIVE, SourceTab.DROIDDECK, SourceTab.MOONLIGHT, SourceTab.EMULATION)

    @Test
    fun hiddenTabsLeaveTheHome() {
        val shown = withoutHiddenTabs(tabs, listOf("ALL", "DROIDDECK", "MOONLIGHT", "EMULATION"))
        assertEquals(listOf(SourceTab.GAMENATIVE), shown)
        assertEquals(tabs, withoutHiddenTabs(tabs, emptyList()))
    }

    @Test
    fun hidingEveryTabStillLeavesAll() {
        assertEquals(listOf(SourceTab.ALL), withoutHiddenTabs(tabs, tabs.map { it.name }))
    }

    @Test
    fun yHidesATabAndShowsItAgain() {
        val hidden = toggledTab(emptyList(), "MOONLIGHT")
        assertEquals(listOf("MOONLIGHT"), hidden)
        assertEquals(emptyList<String>(), toggledTab(hidden, "MOONLIGHT"))
    }

    private fun trophy(name: String, unlocked: Boolean, at: Long = 0L) =
        GameAchievement(SteamAchievementInfo(name, name, "", null, null, hidden = false, percent = null), unlocked, at)

    @Test
    fun theBandShowsTheUnlockedFirstNewestFirst() {
        val items = listOf(trophy("a", false), trophy("b", true, 10), trophy("c", false), trophy("d", true, 20))
        assertEquals(listOf("d", "b", "a", "c"), trophyBandOrder(items).map { it.info.apiName })
    }
}
