package dev.odinportal.lumen.privileged

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** LumenDo: why an emulator's process ended, from Android's own record. */
class AppExitLookupTest {
    private val eden = "dev.eden.eden_emulator.nightly"

    // as AppExitInfoTracker and ApplicationExitInfo.dump write it on Android 13
    private val dump = """
        |ACTIVITY MANAGER PROCESS EXIT INFO (dumpsys activity exit-info)
        |Last Timestamp of Persistence Into Persistent Storage: 2026-12-30 08:00:00.000
        |  package: $eden
        |    Historical Process Exit for uid=10200
        |        ApplicationExitInfo #0:
        |          timestamp=2026-12-30 08:20:01.250 pid=9001 realUid=10200 packageUid=10200 definingUid=10200 user=0
        |          process=$eden reason=5 (APP CRASH(NATIVE)) subreason=0 (UNKNOWN) status=11
        |          importance=100 pss=0.00 rss=1.2GB description=crash state=empty trace=null
        |        ApplicationExitInfo #1:
        |          timestamp=2026-12-30 08:19:00.000 pid=8000 realUid=10200 packageUid=10200 definingUid=10200 user=0
        |          process=$eden reason=10 (USER REQUESTED) subreason=21 (FORCE STOP) status=0
    """.trimMargin()

    /** The command itself in a shell, `dumpsys` answering [text]. */
    private fun run(text: String): String {
        val process = ProcessBuilder("sh", "-c", "dumpsys() { printf '%s\\n' \"\$DUMP\"; }; " + AppExitLookup.command(eden))
            .apply { environment()["DUMP"] = text }
            .start()
        return process.inputStream.bufferedReader().readText().also { process.waitFor() }
    }

    @Test
    fun theNewestExitIsReadOnOneLine() {
        val reply = run(dump)
        assertFalse(reply.contains('\n'))
        val exit = AppExitLookup.parse(reply)!!
        assertEquals(AppExit.CRASH_NATIVE, exit.reason)
        assertTrue(exit.crashed)
        assertEquals(AppExitLookup.parse("timestamp=2026-12-30 08:20:01.250  reason=3")!!.atMillis, exit.atMillis)
        assertNull("never ended", AppExitLookup.parse(run("ACTIVITY MANAGER PROCESS EXIT INFO (dumpsys activity exit-info)")))
        assertNull(AppExitLookup.parse(null))
    }

    @Test
    fun onlyAPlainNameReachesTheShell() {
        for (name in listOf("a.b; reboot", "a", "a.$(id)")) {
            assertThrows(name, IllegalArgumentException::class.java) { AppExitLookup.command(name) }
        }
        assertTrue(AppExitLookup.command(eden).length <= DeviceQuickSettings.MAX_COMMAND_BYTES)
    }
}
