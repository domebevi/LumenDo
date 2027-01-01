package dev.odinportal.lumen.privileged

/** LumenDo: where a recommended emulator keeps its data until its folders are set to SYSTEMS. */
enum class EmulatorOwnFolder(internal val base: String, internal vararg val inside: String) {
    RETROARCH_SAVES(STORAGE, "RetroArch/saves"),
    RETROARCH_STATES(STORAGE, "RetroArch/states"),
    RETROARCH_CONFIG(STORAGE, "RetroArch/config", "Android/data/com.retroarch.aarch64/files/config", "Android/data/com.retroarch/files/config"),

    /** Memory cards, the Wii games' own data, and states; not the files Dolphin makes as it starts. */
    DOLPHIN_CS("$STORAGE/Android/data/com.joeyos.dolphinemu/files", "GC", "Wii/title/00010000", "StateSaves"),
    ;

    val folders: List<String> get() = inside.map { "$base/$it" }
}

/** LumenDo: the recommended emulators that reach SYSTEMS only with Android's All files access. */
enum class AllFilesApp(val packageName: String) {
    RETROARCH("com.retroarch.aarch64"),
    RETROARCH_UNIVERSAL("com.retroarch"),
    DOLPHIN_CS("com.joeyos.dolphinemu"),
    ;

    companion object {
        fun of(packageName: String): AllFilesApp? = entries.firstOrNull { it.packageName == packageName }
    }
}

private const val STORAGE = "/storage/emulated/0"

/**
 * LumenDo (user, 2027-01-01): what has to be known of an emulator before its folders are set on a console where it is new:
 * that nothing was saved in the old ones, and that it may use the new ones. Read as root through PServer; fixed commands only.
 */
internal object EmulatorStart {
    fun holdsFilesCommand(folder: EmulatorOwnFolder): String = holdsFilesIn(folder.base, folder.inside.toList())

    /** From [base], so the whole fits in what PServer takes. */
    internal fun holdsFilesIn(base: String, folders: List<String>) = "echo files \$(cd $base 2>/dev/null&&find ${folders.joinToString(" ")} -type f 2>/dev/null|head -n 1|wc -l)"

    fun allFilesCommand(app: AllFilesApp): String = "echo allowed \$(appops get ${app.packageName} MANAGE_EXTERNAL_STORAGE 2>/dev/null|grep -c allow)"

    /** Null for an answer that is none. */
    fun parse(reply: String?): Boolean? {
        val words = reply?.trim()?.split(' ') ?: return null
        if (words.size != 2 || words[0] !in setOf("files", "allowed")) return null
        return words[1].toIntOrNull()?.let { it > 0 }
    }
}
