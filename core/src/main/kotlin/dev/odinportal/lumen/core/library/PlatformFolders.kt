package dev.odinportal.lumen.core.library

/**
 * LumenDo (user, 2026-12-20): where each platform's games are. With [auto] on, a platform's folder is the one named for it
 * inside the ROMs folder (`gc`, `ps2`...); a folder chosen for a platform ([chosen], system id to tree URI) wins over it,
 * whatever its name, and is the only one read for that platform.
 */
data class PlatformFolders(
    val auto: Boolean = true,
    val chosen: Map<String, String> = emptyMap(),
) {
    /** The folders to read: the ROMs folder (when [auto]), each with the system it stands for (null: found by name). */
    fun trees(romsTreeUri: String?): List<PlatformTree> =
        listOfNotNull(romsTreeUri?.takeIf { auto }?.let { PlatformTree(it, null) }) +
            chosen.entries.sortedBy { it.key }.map { (system, uri) -> PlatformTree(uri, system) }

    companion object {
        /** `system=uri` entries (a system id has no `=`; a URI may). */
        fun encode(map: Map<String, String>): Set<String> = map.map { (system, uri) -> "$system=$uri" }.toSet()

        fun decode(entries: Set<String>?): Map<String, String> = entries.orEmpty().mapNotNull { entry ->
            val split = entry.indexOf('=')
            if (split <= 0 || split == entry.lastIndex) null else entry.substring(0, split) to entry.substring(split + 1)
        }.toMap()
    }
}

/** A folder read for ROMs: [system] set when it is one platform's own folder, null for a folder with a folder per system. */
data class PlatformTree(val treeUri: String, val system: String?)
