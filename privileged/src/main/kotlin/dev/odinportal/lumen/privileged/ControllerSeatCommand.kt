package dev.odinportal.lumen.privileged

/**
 * LumenDo: starts the controller seat (`src/main/cpp/seat.c`) through PServer: an external controller plays as the
 * built-in controls. Its program is Lumen's own, unpacked by Android beside the APK, and [folder] is Lumen's own too; both
 * come from Android and are checked all the same, so nothing but plain paths reaches PServer (SECURITY.md principle 7).
 */
internal object ControllerSeatCommand {
    /** Lumen's own folders: the unpacked program's and the one the seat is watched through. */
    data class Paths(val libraries: String, val folder: String)

    private const val PROGRAM = "liblumenseat.so"
    private val PLAIN_PATH = Regex("/[A-Za-z0-9._=~/-]+")

    /** Null when a path isn't a plain one or the command is longer than PServer takes. */
    fun start(paths: Paths, pid: Int): String? {
        if (pid <= 1 || listOf(paths.libraries, paths.folder).any { !PLAIN_PATH.matches(it) || ".." in it }) return null
        return "${paths.libraries}/$PROGRAM $pid ${paths.folder}".takeIf { it.length <= DeviceQuickSettings.MAX_COMMAND_BYTES }
    }

    fun started(reply: String?): Boolean = reply?.trim() == "ok"
}
