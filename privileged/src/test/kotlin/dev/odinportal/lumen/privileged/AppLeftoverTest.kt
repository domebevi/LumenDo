package dev.odinportal.lumen.privileged

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/** LumenDo: the process an app leaves behind is ended, an app with a task never. */
class AppLeftoverTest {
    private val eden = "dev.eden.eden_emulator.nightly"

    /** The command itself in a shell, `am` answering [tasks]; its output and whether the app was ended. */
    private fun run(tasks: String): List<String> {
        val am = "am() { if [ \"\$1\" = stack ]; then printf '%s' \"\$TASKS\"; else echo \"am \$*\" >&2; fi; }; "
        val process = ProcessBuilder("sh", "-c", am + AppLeftover.command(eden)).redirectErrorStream(true)
            .apply { environment()["TASKS"] = tasks }
            .start()
        return process.inputStream.bufferedReader().readLines().also { process.waitFor() }
    }

    @Test
    fun onlyAnAppWithNoTaskIsEnded() {
        val lumen = "RootTask id=1\n  taskId=12: dev.odinportal.lumen/dev.odinportal.lumen.home.MainActivity"
        assertEquals(listOf("am force-stop $eden", "ended"), run(lumen))
        assertEquals(listOf("open"), run("$lumen\n  taskId=13: $eden/org.yuzu.yuzu_emu.activities.EmulationActivity"))
        assertEquals("another build of it is another app", "ended", run("$lumen\n  taskId=13: dev.eden.eden_emulator/x.Y").last())
        assertEquals("no list, nothing done", emptyList<String>(), run(""))
    }

    @Test
    fun onlyAPlainNameReachesTheShell() {
        for (name in listOf("a.b; reboot", "a.b'", "a", "", "a.b/c", "a.$(id)")) {
            assertThrows(name, IllegalArgumentException::class.java) { AppLeftover.command(name) }
        }
        assertEquals(true, AppLeftover.command(eden).length <= DeviceQuickSettings.MAX_COMMAND_BYTES)
    }

    @Test
    fun anythingButItsTwoWordsIsUnknown() {
        assertEquals(LeftoverEnd.ENDED, AppLeftover.parse("ended\n"))
        assertEquals(LeftoverEnd.OPEN, AppLeftover.parse("open"))
        for (reply in listOf(null, "", "Error: unknown command")) assertEquals(LeftoverEnd.UNKNOWN, AppLeftover.parse(reply))
    }
}
