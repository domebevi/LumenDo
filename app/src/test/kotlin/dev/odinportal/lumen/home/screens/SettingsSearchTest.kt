package dev.odinportal.lumen.home.screens

import dev.odinportal.lumen.home.ui.SettingsItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsSearchTest {
    private val items = listOf(
        SettingsItem.Toggle(SettingsKeys.BASE, "Base", checked = false, onToggle = {}),
        SettingsItem.Toggle("reduced_motion", "Reduce motion", about = "Also on when Android's Remove animations is on.", checked = false, onToggle = {}),
        SettingsItem.Action("about", "About & credits", onActivate = {}),
        SettingsItem.Action(FolderSettingsKeys.GAMES, "Roms folder", onActivate = {}),
    )

    @Test
    fun namesStartingWithTheWordsComeFirstAndEachSaysWhereItIs() {
        val hits = findSettings(items, "b")
        assertEquals(SettingsKeys.BASE, hits.first().key)
        assertEquals("Look · Colour", hits.first().where)
    }

    @Test
    fun everyWordMustBeInTheNameDescriptionGroupOrSection() {
        assertEquals(listOf("reduced_motion"), findSettings(items, "remove animations").map { it.key })
        assertEquals(listOf(FolderSettingsKeys.GAMES), findSettings(items, "games roms").map { it.key })
        assertTrue(findSettings(items, "   ").isEmpty())
        assertTrue(findSettings(items, "qq").isEmpty())
    }

    @Test
    fun aRowInAPageSaysTheCategoryAndThePage() {
        assertEquals("System · Accessibility", findSettings(items, "reduce").single().where)
    }
}
