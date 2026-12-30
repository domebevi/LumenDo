package dev.odinportal.lumen.home.shell

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class IdleControllerTest {
    private fun TestScope.idle(): IdleController =
        IdleController(backgroundScope, clock = { testScheduler.currentTime }).also { it.start() }

    private fun TestScope.advance(millis: Long) {
        advanceTimeBy(millis)
        runCurrent()
    }

    @Test
    fun hintsHideTwoAndAHalfSecondsAfterTheLastInput() = runTest {
        val idle = idle()
        advance(2_499)
        assertTrue(idle.state.value.hintsVisible)
        advance(1)
        assertFalse(idle.state.value.hintsVisible)
    }

    @Test
    fun hintsStayWhenAutoHideIsOff() = runTest {
        val idle = idle()
        advance(3_000)
        assertFalse(idle.state.value.hintsVisible)
        idle.setButtonGuide(dev.odinportal.lumen.core.settings.ButtonGuide.ALWAYS)
        assertTrue(idle.state.value.hintsVisible)
        advance(60_000)
        assertTrue(idle.state.value.hintsVisible)
        idle.setButtonGuide(dev.odinportal.lumen.core.settings.ButtonGuide.AUTO_HIDE)
        idle.onInput()
        advance(2_500)
        assertFalse(idle.state.value.hintsVisible)
    }

    @Test
    fun offNeverShowsTheGuideEvenOnInput() = runTest {
        val idle = idle()
        assertTrue(idle.state.value.hintsVisible)
        idle.setButtonGuide(dev.odinportal.lumen.core.settings.ButtonGuide.OFF)
        assertFalse(idle.state.value.hintsVisible)
        idle.onInput()
        assertFalse(idle.state.value.hintsVisible)
        idle.setButtonGuide(dev.odinportal.lumen.core.settings.ButtonGuide.AUTO_HIDE)
        assertTrue("just after input it shows again", idle.state.value.hintsVisible)
    }

    @Test
    fun theGuideStillHidesWhilePausedButSeen() = runTest {
        val idle = idle()
        idle.pause()
        idle.onInput()
        assertTrue(idle.state.value.hintsVisible)
        advance(2_500)
        assertFalse("paused under an overlay, the guide still goes", idle.state.value.hintsVisible)
    }

    @Test
    fun inputShowsHintsAndRestartsTheTimer() = runTest {
        val idle = idle()
        advance(10_000)
        assertFalse(idle.state.value.hintsVisible)

        val wasAsleep = idle.onInput()
        assertFalse("hidden hints alone do not swallow input", wasAsleep)
        assertTrue(idle.state.value.hintsVisible)

        advance(2_499)
        assertTrue(idle.state.value.hintsVisible)
        advance(1)
        assertFalse(idle.state.value.hintsVisible)
    }

    @Test
    fun inputLongAfterTheLastThresholdStillRestartsFromZero() = runTest {
        val idle = idle()
        advance(30_000)
        idle.onInput()
        advance(8_000)
        assertFalse(idle.state.value.hintsVisible)
    }

    @Test
    fun calmAndDimFollowTheirThresholds() = runTest {
        val idle = idle()
        advance(45_000)
        assertFalse(idle.state.value.ambientActive)
        assertTrue(idle.state.value.chromeDimmed)
        assertFalse(idle.state.value.screenDimmed)

        advance(75_000)
        assertTrue(idle.state.value.screenDimmed)

        assertTrue("waking input is swallowed", idle.onInput())
        assertEquals(true, idle.state.value.hintsVisible)
        assertFalse(idle.state.value.screenDimmed)
    }

    @Test
    fun dimmingAdvancesThePixelOrbit() = runTest {
        val idle = idle()
        val before = idle.state.value.orbitStep
        advance(120_000)
        assertEquals(before + 1, idle.state.value.orbitStep)
    }

    @Test
    fun pausedControllerDoesNoWork() = runTest {
        val idle = idle()
        idle.pause()
        advance(60_000)
        // nothing calms or dims (only the button guide still goes: theGuideStillHidesWhilePausedButSeen)
        val state = idle.state.value
        assertFalse(state.chromeDimmed || state.screenDimmed)
    }

    @Test
    fun pauseTurnsAmbientOffAndResumeRestoresIt() = runTest {
        val idle = idle()
        assertTrue(idle.state.value.ambientActive)
        idle.pause()
        assertFalse(idle.state.value.ambientActive)
        assertTrue(idle.state.value.hintsVisible)

        advance(60_000)
        assertFalse(idle.state.value.ambientActive)

        idle.start()
        assertTrue(idle.state.value.ambientActive)
    }

}
