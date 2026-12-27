package dev.odinportal.lumen.privileged

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ControllerSeatCommandTest {
    private val libraries = "/data/app/~~AbCdEfGhIjKlMnOpQrStUv==/dev.odinportal.lumen.home.dev-AbCdEfGhIjKlMnOpQrStUv==/lib/arm64"
    private val folder = "/data/user/0/dev.odinportal.lumen.home.dev/files/seat"

    @Test
    fun aRealInstallsCommandFitsPServer() {
        val command = ControllerSeatCommand.start(ControllerSeatCommand.Paths(libraries, folder), 32_000)
        assertEquals("$libraries/liblumenseat.so 32000 $folder", command)
    }

    @Test
    fun onlyPlainPathsReachPServer() {
        for (bad in listOf("/data/x; reboot", "/data/\$(id)", "relative", "/data/../system", "/data/a b", "")) {
            assertNull(bad, ControllerSeatCommand.start(ControllerSeatCommand.Paths(libraries, bad), 32_000))
            assertNull(bad, ControllerSeatCommand.start(ControllerSeatCommand.Paths(bad, folder), 32_000))
        }
        assertNull(ControllerSeatCommand.start(ControllerSeatCommand.Paths(libraries, folder), 0))
    }

    @Test
    fun onlyItsOwnWordMeansStarted() {
        assertTrue(ControllerSeatCommand.started("ok\n"))
        assertFalse(ControllerSeatCommand.started("/system/bin/sh: can't execute: Permission denied"))
        assertFalse(ControllerSeatCommand.started(null))
    }
}
