package dev.odinportal.lumen.privileged

/**
 * LumenDo: copies files between emulators' folders and Lumen's own as root, through PServer (RetroAchievements signed in
 * once for every emulator; user, 2026-12-29). The command is fixed: what to copy is read from [LIST] in Lumen's own
 * [PrivilegedGateway.EMULATOR_FOLDER], a line with the source and a line with the target for each file, so no path is ever
 * read as shell text and no login ever sits on a command line (SECURITY.md principle 7). A source that is missing or empty
 * is skipped, so it never empties its target. The target goes to its folder's owner, for the emulator to read it.
 */
internal object EmulatorFileCopy {
    const val LIST = "list"
    private val PLAIN_PATH = Regex("/[A-Za-z0-9._/-]+")

    /** Null when [folder] isn't a plain path or the command is longer than PServer takes. */
    fun command(folder: String): String? {
        if (!PLAIN_PATH.matches(folder) || ".." in folder) return null
        return (
            "cd $folder&&{ while read -r a&&read -r b;do [ -s \"\$a\" ]&&cat \"\$a\">\"\$b\"&&" +
                "chown \$(stat -c %u:%g \"\${b%/*}\") \"\$b\";done<$LIST;echo copied;} 2>/dev/null"
            ).takeIf { it.length <= DeviceQuickSettings.MAX_COMMAND_BYTES }
    }

    fun done(reply: String?): Boolean = reply?.trim() == "copied"
}
