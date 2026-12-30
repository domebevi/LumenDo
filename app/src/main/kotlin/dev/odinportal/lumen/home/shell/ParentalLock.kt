package dev.odinportal.lumen.home.shell

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.odinportal.lumen.home.sound.UiSound

/** The parent's PIN: asked before what only a parent may do, chosen, removed. */
@Stable
class ParentalLock(private val shell: ShellController) {
    private val deps get() = shell.deps

    /** The parent's PIN pad on screen; while it is up it takes every input. */
    var pad by mutableStateOf<PinPad?>(null)
        private set

    private val pinTries = PinTries()

    /** Bumped when the PIN is set or removed, so screens reading [hasParentalPin] see it at once. */
    private var pinChanges by mutableIntStateOf(0)

    val hasParentalPin: Boolean get() = pinChanges.let { deps.parentalPin.read() != null }

    /** [then] once the parent's PIN is entered ([title] says what for); at once while no PIN is set. */
    fun withParentalPin(title: String, then: () -> Unit) {
        if (deps.parentalPin.read() == null) {
            then()
            return
        }
        openPinPad(PinPad(title, PinPad.Mode.VERIFY, pinTries, check = { ParentalPin.verify(it, deps.parentalPin.read()) }, onVerified = then))
    }

    /** A new parent's PIN, entered twice; kept hashed. [then] runs once it is set. */
    fun chooseParentalPin(then: () -> Unit = {}) {
        openPinPad(
            PinPad("Parental PIN", PinPad.Mode.CREATE, pinTries, onCreated = { pin ->
                deps.parentalPin.write(ParentalPin.hash(pin))
                pinChanges++
                shell.showNotice("PIN set", "", NoticeKind.DONE)
                then()
            }),
        )
    }

    /** The PIN's hash from a backup, only where none is set: a restore never replaces the PIN in use. */
    fun restorePin(hash: String?) {
        if (deps.parentalPin.read() != null || !ParentalPin.isHash(hash)) return
        deps.parentalPin.write(hash)
        pinChanges++
    }

    /**
     * Removes the parent's PIN once it is entered again. Only offered while no profile is a kids' profile: a kids'
     * profile is never left without the PIN that keeps it.
     */
    fun removeParentalPin() {
        if (deps.parentalPin.read() == null || shell.profiles.book.profiles.any { it.kids != null }) return
        withParentalPin("Remove PIN") {
            if (shell.profiles.book.profiles.any { it.kids != null }) return@withParentalPin
            deps.parentalPin.write(null)
            pinChanges++
            shell.showNotice("PIN removed", "", NoticeKind.DONE)
        }
    }

    private fun openPinPad(pad: PinPad) {
        if (this.pad != null || shell.dialog != null) return
        this.pad = pad
        shell.sounds.play(UiSound.OPEN_PANEL)
    }

    fun handlePin(pad: PinPad, outcome: PinOutcome) {
        when (outcome) {
            PinOutcome.NONE -> Unit
            PinOutcome.MOVED -> shell.sounds.play(UiSound.MOVE)
            PinOutcome.TYPED -> shell.sounds.play(UiSound.KEY)
            PinOutcome.WRONG -> shell.sounds.play(UiSound.ALERT)
            PinOutcome.DONE, PinOutcome.CANCELLED -> {
                shell.sounds.play(if (outcome == PinOutcome.DONE) UiSound.SUCCESS else UiSound.BACK)
                if (this.pad === pad) this.pad = null
                pad.finish()
            }
        }
    }

    /** A tap on the PIN pad's key [index] (touch). */
    fun tapPinKey(index: Int) {
        val pad = pad ?: return
        handlePin(pad, pad.tap(index, deps.processes.now()))
    }
}
