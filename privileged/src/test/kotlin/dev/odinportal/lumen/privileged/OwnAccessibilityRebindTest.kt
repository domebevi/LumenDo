package dev.odinportal.lumen.privileged

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** LumenDo: only Lumen's own entry leaves Android's list of accessibility services, and it comes back. */
class OwnAccessibilityRebindTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val own = "dev.odinportal.lumen.home"
    private val me = "$own/${PrivilegedApi.OWN_ACCESSIBILITY_SERVICE}"

    /** Runs [command] with Android's setting being [list]; the list after it. */
    private fun run(command: String, list: String, reads: Boolean = true): String {
        val setting = folder.newFile().apply { writeText(list) }
        val fake = "settings() { [ \"\$2 \$3\" = 'secure enabled_accessibility_services' ]||return 1;" +
            "case \$1 in get)${if (reads) "cat $setting;echo" else "return 1"};;put)printf %s \"\$4\">$setting;;esac; };"
        val process = ProcessBuilder("sh", "-c", fake + command).start()
        val reply = process.inputStream.bufferedReader().readText()
        process.waitFor()
        assertEquals(reads, OwnAccessibilityRebind.done(reply))
        return setting.readText()
    }

    @Test
    fun offTakesOnlyLumensEntry() {
        val off = OwnAccessibilityRebind.offCommand(own)
        assertEquals("a.b/.C:d.e/f.G\$H", run(off, "a.b/.C:$me:d.e/f.G\$H"))
        assertEquals("the short form too", "a.b/.C", run(off, "$own/.launch.GameScreenService:a.b/.C"))
        assertEquals("", run(off, me))
        assertEquals("a.b/.C", run(off, "a.b/.C"))
        assertEquals("null", run(off, "null"))
    }

    @Test
    fun onPutsItLast() {
        val on = OwnAccessibilityRebind.onCommand(own)
        assertEquals("a.b/.C:$me", run(on, "a.b/.C"))
        assertEquals(me, run(on, ""))
        assertEquals(me, run(on, "null"))
        assertEquals("$me:a.b/.C", run(on, "$me:a.b/.C"))
    }

    @Test
    fun aListThatCantBeReadIsLeftAlone() {
        assertEquals("a.b/.C", run(OwnAccessibilityRebind.offCommand(own), "a.b/.C", reads = false))
        assertEquals("a.b/.C", run(OwnAccessibilityRebind.onCommand(own), "a.b/.C", reads = false))
    }

    @Test
    fun theCommandsFitPServer() {
        for (command in listOf(OwnAccessibilityRebind.offCommand(own), OwnAccessibilityRebind.onCommand(own), OwnAccessibilityRebind.SWITCH_COMMAND)) {
            assertTrue("${command.length}: $command", command.length <= DeviceQuickSettings.MAX_COMMAND_BYTES)
            assertFalse(command.contains('\n'))
        }
    }
}
