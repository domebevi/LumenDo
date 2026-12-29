package dev.odinportal.lumen.privileged

/** LumenDo: what [PrivilegedGateway.endLeftover] found of an app. */
enum class LeftoverEnd {
    /** The app had no task: whatever process it had left is ended. */
    ENDED,

    /** The app has a task, so a game may be open in it: nothing was done. */
    OPEN,

    /** No root, or no clear answer: nothing is known, and nothing was done as far as LumenDo can tell. */
    UNKNOWN,
}

/**
 * LumenDo: ends the process an app keeps after its last screen has closed, through PServer. Eden keeps the state of the
 * game before in it, and the next game closed at once (user, 2026-12-29). One command looks and ends, so a game opened in
 * between is never lost, and a task list that can't be read ends nothing. The package name is checked against
 * [AppFreezePolicy]'s strict pattern, which leaves no character a shell reads as anything but a name.
 */
internal object AppLeftover {
    fun command(packageName: String): String {
        require(AppFreezePolicy.isValidPackageName(packageName)) { "invalid package name" }
        return "t=\$(am stack list) && case \"\$t\" in *': $packageName/'*) echo open;; *taskId=*) am force-stop $packageName && echo ended;; esac"
    }

    fun parse(reply: String?): LeftoverEnd = when (reply?.trim()) {
        "ended" -> LeftoverEnd.ENDED
        "open" -> LeftoverEnd.OPEN
        else -> LeftoverEnd.UNKNOWN
    }
}
