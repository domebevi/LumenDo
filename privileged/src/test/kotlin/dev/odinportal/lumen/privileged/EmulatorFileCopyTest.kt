package dev.odinportal.lumen.privileged

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** LumenDo: the copy of emulators' files, run in a real shell. */
class EmulatorFileCopyTest {
    @get:Rule
    val temp = TemporaryFolder()

    private fun run(folder: File, vararg files: Pair<File, File>): String {
        File(folder, EmulatorFileCopy.LIST).writeText(files.joinToString("") { (a, b) -> "$a\n$b\n" })
        val process = ProcessBuilder("sh", "-c", EmulatorFileCopy.command(folder.path)!!).redirectErrorStream(true).start()
        return process.inputStream.bufferedReader().readText().also { process.waitFor() }
    }

    @Test
    fun eachFileIsCopiedWhateverItsPathHolds() {
        val own = temp.newFolder("own")
        val sd = temp.newFolder("SD \$(touch hacked); card's")
        val config = File(sd, "retro arch.cfg").apply { writeText("a = \"1\"\n\\n\n") }
        assertTrue(EmulatorFileCopy.done(run(own, config to File(own, "0"), config to File(sd, "copy"))))
        assertEquals(config.readText(), File(own, "0").readText())
        assertEquals(config.readText(), File(sd, "copy").readText())
        assertFalse(File(own, "hacked").exists())
    }

    @Test
    fun aMissingOrEmptySourceNeverEmptiesItsTarget() {
        val own = temp.newFolder("own")
        val kept = File(own, "kept").apply { writeText("login") }
        val last = File(own, "last")
        assertTrue(EmulatorFileCopy.done(run(own, File(own, "none") to kept, File(own, "empty").apply { createNewFile() } to kept, kept to last)))
        assertEquals("login", kept.readText())
        assertEquals("the ones after it still go", "login", last.readText())
    }

    @Test
    fun aRealFolderFitsPServerAndOnlyPlainOnesReachIt() {
        assertTrue(EmulatorFileCopy.command("/data/user/0/dev.odinportal.lumen.home.dev/files/${PrivilegedGateway.EMULATOR_FOLDER}")!!.isNotEmpty())
        for (bad in listOf("/data/x;reboot", "/data/\$(id)", "relative", "/data/../x", "/a b", "")) assertNull(bad, EmulatorFileCopy.command(bad))
        assertNull(EmulatorFileCopy.command("/" + "a".repeat(DeviceQuickSettings.MAX_COMMAND_BYTES)))
        assertFalse(EmulatorFileCopy.done(null))
        assertFalse(EmulatorFileCopy.done("sh: cd: Permission denied"))
    }
}
