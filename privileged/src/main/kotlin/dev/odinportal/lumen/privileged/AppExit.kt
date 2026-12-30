package dev.odinportal.lumen.privileged

import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.Locale

/** LumenDo: how an app's process last ended, as Android keeps it: `ApplicationExitInfo`'s [reason], [atMillis]. */
data class AppExit(val reason: Int, val atMillis: Long) {
    val outOfMemory: Boolean get() = reason == LOW_MEMORY

    /** An uncaught exception, a native crash, a signal, or it stopped answering. */
    val crashed: Boolean get() = reason in setOf(SIGNALED, CRASH, CRASH_NATIVE, ANR)

    companion object {
        const val SIGNALED = 2
        const val LOW_MEMORY = 3
        const val CRASH = 4
        const val CRASH_NATIVE = 5
        const val ANR = 6
    }
}

/**
 * LumenDo: reads an app's last [AppExit] through PServer, for the notice of a game that closed at once. `dumpsys` lists the
 * newest first, its time on one line and its reason on the next (`ApplicationExitInfo.dump`, Android 13 and 14).
 */
internal object AppExitLookup {
    fun command(packageName: String): String {
        require(AppFreezePolicy.isValidPackageName(packageName)) { "invalid package name" }
        return "dumpsys activity exit-info $packageName | grep -m2 -oE 'timestamp=[0-9: .-]+| reason=[0-9]+' | tr '\\n' ' '"
    }

    fun parse(reply: String?): AppExit? {
        val (time, reason) = LINE.find(reply.orEmpty())?.destructured ?: return null
        // the device's own time zone, as dumpsys writes it
        val at = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).parse(time, ParsePosition(0)) ?: return null
        return AppExit(reason.toIntOrNull() ?: return null, at.time)
    }

    private val LINE = Regex("""timestamp=(\d{4}-\d\d-\d\d \d\d:\d\d:\d\d\.\d{3})\s+reason=(\d+)""")
}
