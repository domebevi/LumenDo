package dev.odinportal.lumen.privileged

/** LumenDo (user, 2027-01-01): the firmware files Eden has and how large each is, read as root through PServer. */
internal object EdenFirmware {
    const val COMMAND = "{ cd /storage/emulated/0/Android/data/dev.eden.eden_emulator/files/nand/system/Contents/registered&&echo nca \$(stat -c %n:%s *.nca);} 2>/dev/null"

    /** Null when the folder isn't there: Eden makes it when it is first opened. */
    fun parse(reply: String?): Map<String, Long>? = RetroArchCoreList.parse(reply, "nca")
}
