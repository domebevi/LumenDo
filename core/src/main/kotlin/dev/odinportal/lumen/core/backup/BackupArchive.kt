package dev.odinportal.lumen.core.backup

import java.io.Closeable
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipFile

/**
 * LumenDo: a backup with art, a zip on this device. It is read by its list of files, as any zip app does: their order, a
 * folder around them or who packed them doesn't matter (user, 2027-01-02: a good backup was refused). Throws [IOException]
 * when [file] isn't a whole zip.
 */
class BackupArchive(file: File) : Closeable {
    private val zip = ZipFile(file)
    private val root: String = zip.entries().asSequence().filter { !it.isDirectory }.map { it.name }
        .filter { it == TEXT || it.endsWith("/$TEXT") }.minByOrNull { it.length }?.removeSuffix(TEXT).orEmpty()

    /** Every file in the backup, by its name in it. */
    val files: Map<String, ZipEntry> = zip.entries().asSequence().filter { !it.isDirectory && it.name.startsWith(root) }
        .associateBy { it.name.removePrefix(root) }

    /** [name]'s text; null when it isn't there. Throws when it is damaged or longer than [max] bytes. */
    fun text(name: String, max: Int): String? {
        val entry = files[name] ?: return null
        val bytes = zip.getInputStream(entry).use { it.readNBytes(max + 1) }
        if (bytes.size > max) throw IOException("$name is too long")
        if (entry.crc != -1L && CRC32().apply { update(bytes) }.value != entry.crc) throw ZipException("$name is damaged")
        return String(bytes, Charsets.UTF_8)
    }

    /** [entry] written to [out]; false when it is damaged. An error of [out]'s (no space left) is thrown. */
    fun copy(entry: ZipEntry, out: OutputStream): Boolean {
        val crc = CRC32()
        val buffer = ByteArray(1 shl 16)
        val input: InputStream = try {
            zip.getInputStream(entry)
        } catch (_: ZipException) {
            return false
        }
        input.use {
            while (true) {
                val read = try {
                    it.read(buffer)
                } catch (_: ZipException) {
                    return false
                } catch (_: EOFException) {
                    return false
                }
                if (read < 0) break
                crc.update(buffer, 0, read)
                out.write(buffer, 0, read)
            }
        }
        return entry.crc == -1L || crc.value == entry.crc
    }

    override fun close() = zip.close()

    companion object {
        /** The backup's settings and lists, as a backup without art is on its own. */
        const val TEXT = "backup.json"
    }
}
