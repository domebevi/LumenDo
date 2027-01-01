package dev.odinportal.lumen.privileged

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** LumenDo: what is read of an emulator that is new on the console, run in a real shell. */
class EmulatorStartTest {
    @get:Rule
    val temp = TemporaryFolder()

    private fun holdsFiles(vararg folders: String): Boolean? {
        val process = ProcessBuilder("sh", "-c", EmulatorStart.holdsFilesIn(folders.toList())).start()
        return EmulatorStart.parse(process.inputStream.bufferedReader().readText().also { process.waitFor() })
    }

    @Test
    fun aFolderHoldsFilesOnlyOnceSomethingIsSavedInIt() {
        val saves = temp.newFolder("saves")
        File(saves, "gba").mkdir()
        assertEquals("only folders", false, holdsFiles(saves.path))
        assertEquals("not there", false, holdsFiles(temp.root.path + "/none"))
        File(saves, "gba/Zelda.srm").writeText("1")
        assertEquals(true, holdsFiles(temp.root.path + "/none", saves.path))
    }

    @Test
    fun anAnswerThatIsNoneIsNotKnown() {
        for (reply in listOf(null, "", "files", "sh: find: not found", "files x")) assertNull(reply, EmulatorStart.parse(reply))
        assertEquals(true, EmulatorStart.parse("allowed 1\n"))
        assertEquals(false, EmulatorStart.parse("allowed 0"))
    }

    @Test
    fun everyCommandFits() {
        val commands = EmulatorOwnFolder.entries.map(EmulatorStart::holdsFilesCommand) + AllFilesApp.entries.map(EmulatorStart::allFilesCommand) + EdenFirmware.COMMAND
        for (command in commands) assertTrue(command, command.length <= DeviceQuickSettings.MAX_COMMAND_BYTES)
        assertNull(AllFilesApp.of("com.retroarch.ra32"))
    }
}
