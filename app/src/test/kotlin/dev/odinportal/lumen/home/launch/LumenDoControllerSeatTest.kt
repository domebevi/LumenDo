package dev.odinportal.lumen.home.launch

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dev.odinportal.lumen.privileged.DeviceSnapshot
import dev.odinportal.lumen.privileged.PrivilegedGateway
import dev.odinportal.lumen.privileged.PrivilegedState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** LumenDo: the seat runs only while the player wants it and a game is open. */
@RunWith(RobolectricTestRunner::class)
class LumenDoControllerSeatTest {
    @get:Rule
    val files = TemporaryFolder()

    private class Root(var answers: Boolean = true) : PrivilegedGateway {
        var starts = 0
        override val state = MutableStateFlow<PrivilegedState>(PrivilegedState.NotRunning)
        override fun start() = Unit
        override fun requestPermission() = Unit
        override suspend fun readSnapshot(): DeviceSnapshot? = null
        override fun stop() = Unit
        override suspend fun startControllerSeat(): Boolean {
            starts++
            return answers
        }
    }

    private val root = Root()
    private val prefs = ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("seat-test", Context.MODE_PRIVATE)
    private val on get() = File(files.root, "seat/on")

    private fun seat() = ControllerSeat(prefs, CoroutineScope(Dispatchers.Unconfined), root, File(files.root, "seat"))

    @Test
    fun offUntilThePlayerTurnsItOnAndOnlyWithAGameOpen() {
        val seat = seat()
        seat.gameOpen(true)
        assertFalse(seat.enabled)
        assertEquals(0, root.starts)

        seat.setEnabled(true)
        assertTrue(on.exists())
        assertEquals(1, root.starts)
        seat.gameOpen(true)
        assertEquals("the same game starts it once", 1, root.starts)

        seat.gameOpen(false)
        assertFalse(on.exists())
        seat.gameOpen(true)
        assertTrue(on.exists())
        seat.setEnabled(false)
        assertFalse(on.exists())
    }

    @Test
    fun aKilledRunsFileIsClearedAndNoRootIsSaid() {
        on.parentFile!!.mkdirs()
        on.createNewFile()
        val seat = seat()
        assertFalse(on.exists())
        root.answers = false
        seat.setEnabled(true)
        seat.gameOpen(true)
        assertEquals(SeatState.Failed("no root"), seat.state)
    }

    @Test
    fun theProgramsWordsAreRead() {
        assertEquals(SeatState.Seated("Xbox Wireless Controller"), SeatState.parse("seated\tXbox Wireless Controller\n"))
        assertEquals(SeatState.Unknown("Pad"), SeatState.parse("unknown\tPad\n"))
        assertEquals(SeatState.Failed("Permission denied"), SeatState.parse("error\tPermission denied\n"))
        assertEquals(SeatState.Idle, SeatState.parse("waiting\t\n"))
        assertEquals(SeatState.Idle, SeatState.parse(null))
    }
}
