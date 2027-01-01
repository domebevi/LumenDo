package dev.odinportal.lumen.privileged

/**
 * LumenDo: the cores RetroArch has and how large each is, read as root through PServer: they are in its own data, where
 * only it can look (user, 2027-01-01). The package name is checked against [AppFreezePolicy]'s strict pattern.
 */
internal object RetroArchCoreList {
    fun command(packageName: String): String {
        require(AppFreezePolicy.isValidPackageName(packageName)) { "invalid package name" }
        return commandIn("/data/user/0/$packageName/cores")
    }

    internal fun commandIn(folder: String) = "{ cd $folder&&echo cores \$(stat -c %n:%s *.so);} 2>/dev/null"

    /** Each file's name to its size; null when the folder isn't there: RetroArch makes it when it is first opened. */
    fun parse(reply: String?): Map<String, Long>? {
        val words = reply?.trim()?.split(' ') ?: return null
        if (words.first() != "cores") return null
        return words.drop(1).mapNotNull { word -> word.substringAfterLast(':').toLongOrNull()?.let { word.substringBeforeLast(':') to it } }.toMap()
    }
}
