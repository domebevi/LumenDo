package dev.odinportal.lumen.core.saves

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * LumenDo (user, 2026-12-20): one game's saves as they go to and come from RomM: the files of the platform's saves folder
 * that belong to it, by their path in that folder (`Card A/EUR/01-GALE-...gci`, `BISLPM-65880/...`, `Game.srm`), in one
 * zip. Emulators name saves by serial, by title or by ROM name, so a file belongs to a game when it changed while the
 * game was played ([changedDuring]).
 */
object SaveBundle {
    /** The name the bundle has on the server, in its own emulator folder there. */
    const val FILE_NAME = "lumendo-saves.zip"
    const val EMULATOR = "lumendo"

    /** RomM's own limit is far higher; a game's saves are kilobytes to a few megabytes (a PS2 folder card is 8 MB at most). */
    const val MAX_BYTES = 64 * 1024 * 1024

    /** A file in a saves folder: its path there and when it last changed. */
    data class SaveFile(val path: String, val modifiedMillis: Long)

    /**
     * The files that changed while a game ran from [startedAt] to [endedAt]; a little slack each side for file systems
     * that keep times to the second or two (FAT on a microSD).
     */
    fun changedDuring(files: List<SaveFile>, startedAt: Long, endedAt: Long): Set<String> =
        files.filter { it.modifiedMillis >= startedAt - SLACK_MS && it.modifiedMillis <= endedAt + SLACK_MS }.map { it.path }.toSet()

    /** A path kept as is only when it stays inside the saves folder: relative, no `..`, no empty parts. */
    fun safePath(path: String): String? {
        val parts = path.replace('\\', '/').split('/')
        if (path.startsWith("/") || parts.any { it.isEmpty() || it == "." || it == ".." }) return null
        return parts.joinToString("/")
    }

    fun zip(files: Map<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for ((path, bytes) in files.toSortedMap()) {
                val safe = safePath(path) ?: continue
                zip.putNextEntry(ZipEntry(safe).apply { time = 0L })
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    /** The files in [zip], by path; entries that would land outside the saves folder are left out. */
    fun unzip(zip: ByteArray, maxBytes: Int = MAX_BYTES): Map<String, ByteArray> {
        val files = sortedMapOf<String, ByteArray>()
        var total = 0L
        ZipInputStream(ByteArrayInputStream(zip)).use { input ->
            while (true) {
                val entry = input.nextEntry ?: break
                if (entry.isDirectory) continue
                val safe = safePath(entry.name) ?: continue
                val bytes = ByteArrayOutputStream()
                val buffer = ByteArray(16_384)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    total += n
                    require(total <= maxBytes) { "The saves are too big." }
                    bytes.write(buffer, 0, n)
                }
                files[safe] = bytes.toByteArray()
            }
        }
        return files
    }

    /** The same files with the same bytes give the same hash, whatever order they come in. */
    fun hash(files: Map<String, ByteArray>): String {
        val digest = MessageDigest.getInstance("SHA-256")
        for ((path, bytes) in files.toSortedMap()) {
            digest.update(path.toByteArray(Charsets.UTF_8))
            digest.update(0)
            digest.update(bytes)
            digest.update(0)
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private const val SLACK_MS = 2_000L
}
