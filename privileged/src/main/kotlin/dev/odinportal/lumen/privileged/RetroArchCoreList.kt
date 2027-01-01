package dev.odinportal.lumen.privileged

/** LumenDo: the 64-bit RetroArch apps. */
enum class RetroArchApp(val packageName: String) {
    AARCH64("com.retroarch.aarch64"),
    UNIVERSAL("com.retroarch"),
    ;

    companion object {
        fun of(packageName: String): RetroArchApp? = entries.firstOrNull { it.packageName == packageName }
    }
}

/**
 * LumenDo: the cores RetroArch has and how large each is, read as root through PServer: they are in its own data, where
 * only it can look (user, 2027-01-01). Only the apps of [RetroArchApp] can be asked about: no text gets there.
 */
internal object RetroArchCoreList {
    fun command(app: RetroArchApp): String = commandIn("/data/user/0/${app.packageName}/cores")

    internal fun commandIn(folder: String) = "{ cd $folder&&echo cores \$(stat -c %n:%s *.so);} 2>/dev/null"

    /** Each file's name to its size; null when the folder isn't there: RetroArch makes it when it is first opened. */
    fun parse(reply: String?): Map<String, Long>? = parse(reply, "cores")

    internal fun parse(reply: String?, first: String): Map<String, Long>? {
        val words = reply?.trim()?.split(' ') ?: return null
        if (words.first() != first) return null
        return words.drop(1).mapNotNull { word -> word.substringAfterLast(':').toLongOrNull()?.let { word.substringBeforeLast(':') to it } }.toMap()
    }
}
