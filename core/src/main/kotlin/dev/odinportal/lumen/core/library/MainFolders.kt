package dev.odinportal.lumen.core.library

/**
 * LumenDo (user, 2026-12-30): the storage's order: a main folder with `Roms` (a folder per system), `Systems` (a folder
 * per emulator, `Saves` before) and `BIOS` inside. They are only recognised: nothing is made, moved or renamed.
 */
object MainFolders {
    const val ROMS = "roms"
    const val SYSTEMS = "systems"

    /** What Systems was called before; read as well as it. */
    const val SAVES = "saves"
    const val BIOS = "bios"

    /** The document ids of the folders found; null for each that isn't there. */
    data class Found(val roms: String?, val systems: String?, val bios: String?) {
        val any: Boolean get() = roms != null || systems != null || bios != null
    }

    /** The folders among the main folder's [subfolders], in any case; Systems wins over an older Saves. */
    fun find(subfolders: List<LibraryFolders.Folder>): Found {
        fun named(name: String) = subfolders.firstOrNull { it.name.equals(name, ignoreCase = true) }?.id
        return Found(roms = named(ROMS), systems = named(SYSTEMS) ?: named(SAVES), bios = named(BIOS))
    }

    /** The folder that holds [documentId] (`primary:Games/Roms` is in `primary:Games`); null for a storage's top. */
    fun parentOf(documentId: String): String? {
        val volume = documentId.substringBefore(':')
        val path = documentId.substringAfter(':', "").trim('/')
        return if (path.isEmpty()) null else "$volume:${path.substringBeforeLast('/', "")}"
    }

    /** The folder [name] in the folder [parentId]. */
    fun inside(parentId: String, name: String): String = if (parentId.endsWith(":")) parentId + name else "$parentId/$name"
}

/** LumenDo: the folders found in the main folder just chosen. */
data class MainFolderSetup(val roms: Boolean, val systems: Boolean, val bios: Boolean) {
    val any: Boolean get() = roms || systems || bios
}
