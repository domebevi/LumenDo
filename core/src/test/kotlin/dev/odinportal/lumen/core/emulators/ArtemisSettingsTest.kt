package dev.odinportal.lumen.core.emulators

import dev.odinportal.lumen.core.retro.ConfigText
import dev.odinportal.lumen.core.retro.EmulatorFiles
import dev.odinportal.lumen.privileged.LeftoverEnd
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** LumenDo (user, 2027-01-01): Artemis's options for the console, without touching the player's own. */
class ArtemisSettingsTest {
    private val path = "/data/user/0/com.limelight.noir/shared_prefs/com.limelight.noir_preferences.xml"
    private val disk = mutableMapOf<String, ByteArray>()
    private val files = object : EmulatorFiles {
        override suspend fun read(paths: List<String>) = paths.map { disk[it] }
        override suspend fun write(files: List<Pair<String, ByteArray>>) = true.also { disk += files }
        override suspend fun copy(files: List<Pair<String, String>>) = true.also { files.forEach { (from, to) -> disk[to] = disk.getValue(from) } }
    }
    private var end = LeftoverEnd.ENDED
    private var installed: Long? = 7L
    private var done: Long? = null

    private fun artemis(chip: String = "CQ8725S") = ArtemisSettings(EmulatorFileEditor(files) { end }, { installed }, { done }, { done = it }, chip)

    private fun essentials(chip: String = "CQ8725S") = EmulatorEssentials(EmulatorFileEditor(files) { end }, { null }, artemis = artemis(chip)) { null }

    /** As Artemis writes them the first time it opens. */
    private fun opened(pacing: String = "latency") {
        disk[path] = """
            <?xml version='1.0' encoding='utf-8' standalone='yes' ?>
            <map>
                <boolean name="checkbox_ultra_low_latency" value="false" />
                <string name="frame_pacing">$pacing</string>
                <boolean name="checkbox_use_virtual_display" value="false" />
                <int name="seekbar_bitrate_kbps" value="20000" />
            </map>
        """.trimIndent().toByteArray()
    }

    private fun values() = listOf("checkbox_use_virtual_display", "checkbox_ultra_low_latency", "frame_pacing", "seekbar_bitrate_kbps")
        .map { ConfigText.preference(String(disk.getValue(path)), it) }

    private fun set(chip: String = "CQ8725S") = runBlocking { essentials(chip).beforeLaunch("com.limelight.noir") }

    @Test
    fun itsOptionsAreSetOnceAndWhatThePlayerPutsBackStays() {
        assertEquals("never opened", EmulatorEdit.NOT_SET_UP, set())
        opened()
        end = LeftoverEnd.OPEN
        assertEquals(EmulatorEdit.OPEN, set())
        assertTrue("tried again later", essentials().supports("com.limelight.noir"))
        end = LeftoverEnd.ENDED
        assertEquals(EmulatorEdit.DONE, set())
        assertEquals(listOf("true", "true", "balanced", "20000"), values())
        opened()
        assertFalse(essentials().supports("com.limelight.noir"))
        set()
        assertEquals(listOf("false", "false", "latency", "20000"), values())
        installed = 8L
        assertTrue("installed again", essentials().supports("com.limelight.noir"))
    }

    @Test
    fun aChoiceOfThePlayersStaysAndLowLatencyIsOnlyForItsChips() {
        opened(pacing = "smoothness")
        assertEquals(EmulatorEdit.DONE, set(chip = "SM8250"))
        assertEquals(listOf("true", "false", "smoothness", "20000"), values())
    }

    @Test
    fun withoutArtemisThereIsNothingToSet() {
        installed = null
        assertFalse(essentials().supports("com.limelight.noir"))
    }
}
