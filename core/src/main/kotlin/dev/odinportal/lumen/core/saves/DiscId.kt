package dev.odinportal.lumen.core.saves

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import dev.odinportal.lumen.core.library.Emulation
import dev.odinportal.lumen.core.library.GameEntry
import dev.odinportal.lumen.core.library.SwitchExtras
import java.nio.ByteBuffer
import java.util.zip.Inflater
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** [size] bytes of a game's file at an offset; null when it has fewer. */
fun interface DiscReader {
    fun read(offset: Long, size: Int): ByteArray?
}

/**
 * LumenDo (user, 2027-01-01): the code a game's disc carries, which its saves are named with, and which [disc] of the game
 * it is. Every format is checked by its own marks; one that Lumen can't read (CHD, GCZ) gives nothing.
 */
data class DiscId(val code: String, val disc: Int = 0) {
    companion object {
        private const val SECTOR = 2048
        private val PSP_CODE = Regex("^[A-Z]{4}-\\d{5}")
        private val PS2_CODE = Regex("BOOT2\\s*=\\s*cdrom0:\\\\?([A-Z]{4})_(\\d{3})\\.(\\d{2})")

        suspend fun of(context: Context, game: GameEntry): DiscId? = withContext(Dispatchers.IO) {
            val system = game.launchExtras[Emulation.EXTRA_SYSTEM] ?: return@withContext null
            val uri = game.launchExtras[Emulation.EXTRA_DOCUMENT_URI] ?: return@withContext null
            try {
                context.contentResolver.openFileDescriptor(Uri.parse(uri), "r")?.let { ParcelFileDescriptor.AutoCloseInputStream(it) }?.use { stream ->
                    val channel = stream.channel
                    val code = of(system) { offset, size ->
                        val buffer = ByteBuffer.allocate(size)
                        while (buffer.hasRemaining() && channel.read(buffer, offset + buffer.position()) > 0) Unit
                        buffer.array().takeIf { !buffer.hasRemaining() }
                    }
                    // a Peanuts entry (.nutshell) has its title ID in its name alone
                    code ?: game.launchExtras[Emulation.EXTRA_DOCUMENT_ID]?.takeIf { system == "switch" }
                        ?.let(Emulation::fileNameOf)?.let(SwitchExtras::gameTitleId)?.let { DiscId(it) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        }

        fun of(system: String, file: DiscReader): DiscId? = when (system) {
            "gc", "wii" -> nintendo(file)
            "psp" -> volume(file)?.let { ascii(it, 883, 10) }?.takeIf(PSP_CODE::matches)?.let { DiscId(it.replace("-", "")) }
            "ps2" -> bootOf(file)?.let(PS2_CODE::find)?.groupValues?.let { (_, maker, a, b) -> DiscId("$maker-$a$b") }
            "switch" -> nup(file)
            else -> null
        }

        /** Whether the file at [path], in [system]'s saves folder, is under [code]. */
        fun owns(system: String, code: String, path: String): Boolean {
            val parts = path.split('/')
            val folders = parts.dropLast(1)
            return when (system) {
                // Dolphin's `USA/Card A/01-GALE-Name.gci`: the maker, then the game
                "gc" -> parts.last().startsWith("${code.drop(4)}-${code.take(4)}-", ignoreCase = true)
                // `00010000/52534245/data/...`: the game's letters in hexadecimal
                "wii" -> folders.getOrNull(1).equals(code.take(4).toByteArray(Charsets.US_ASCII).joinToString("") { "%02x".format(it) }, ignoreCase = true)
                "psp" -> folders.firstOrNull()?.startsWith(code) == true
                // a folder memory card's `Mcd001.ps2/BASLUS-21168NAME/...`
                "ps2" -> folders.any { it.length > 2 && it.drop(2).startsWith(code) }
                // Peanuts' `<title ID>/...`, and `<title ID>_device` beside it
                "switch" -> folders.firstOrNull()?.startsWith(code, ignoreCase = true) == true
                else -> false
            }
        }

        /** The title ID of the one game in Peanuts Native's `.nup` (its `Nup.java`); null for a collection's, as its games share one. */
        private fun nup(file: DiscReader): DiscId? {
            val head = file.read(0, 0x80)?.takeIf { ascii(it, 0, 4) == "NUP\u0001" } ?: return null
            val packages = int(head, 0x48).takeIf { it in 1..4096 } ?: return null
            val toc = file.read(long(head, 8), 0x30 + 0x40 * packages)?.takeIf { ascii(it, 0, 4) == "TOC\u0001" } ?: return null
            val records = (0 until packages).map { 0x30 + 0x40 * it }
            fun ids(kind: Int) = records.filter { toc[it + 0x18].toInt() == kind }.map { long(toc, it) }
            // a game, or an update that holds all of it (0x800 over the game's)
            val id = ids(0).ifEmpty { ids(1).map { it and 0x800L.inv() } }.distinct().singleOrNull() ?: return null
            return DiscId("%016X".format(id))
        }

        /** The disc header's six letters, from a plain image or inside RVZ, WIA, WBFS or CISO. */
        private fun nintendo(file: DiscReader): DiscId? {
            val start = file.read(0, 16) ?: return null
            val at = when (ascii(start, 0, 4)) {
                "RVZ\u0001", "WIA\u0001" -> 0x58L
                "WBFS" -> 1L shl start[8].toInt().coerceIn(9, 16)
                "CISO" -> if (start[8].toInt() == 1) 0x8000L else return null
                else -> 0L
            }
            val head = file.read(at, 0x20) ?: return null
            val wii = ByteBuffer.wrap(head).getInt(0x18) == 0x5D1C9EA3
            val gameCube = ByteBuffer.wrap(head).getInt(0x1C) == 0xC2339F3D.toInt()
            if (!wii && !gameCube) return null
            return ascii(head, 0, 6).takeIf { id -> id.all { it in 'A'..'Z' || it in '0'..'9' } }?.let { DiscId(it, head[6].toInt()) }
        }

        /** An ISO 9660 disc's first volume descriptor. */
        private fun volume(file: DiscReader): ByteArray? = sector(file, 16)?.takeIf { ascii(it, 1, 5) == "CD001" }

        /** A PlayStation 2 disc's `SYSTEM.CNF`, which names the game's program. */
        private fun bootOf(file: DiscReader): String? {
            val volume = volume(file) ?: return null
            val root = int(volume, 156 + 2)
            val sectors = (int(volume, 156 + 10) / SECTOR).coerceIn(1, 16)
            for (i in 0 until sectors) {
                val folder = sector(file, root + i) ?: return null
                var at = 0
                while (at + 33 < SECTOR) {
                    val length = folder[at].toInt() and 0xFF
                    if (length == 0) break
                    val name = folder[at + 32].toInt() and 0xFF
                    if (at + 33 + name <= SECTOR && ascii(folder, at + 33, name).substringBefore(';').equals("SYSTEM.CNF", ignoreCase = true)) {
                        return sector(file, int(folder, at + 2))?.let { ascii(it, 0, int(folder, at + 10).coerceIn(0, SECTOR)) }
                    }
                    at += length
                }
            }
            return null
        }

        /** Sector [n] of a plain image or a CSO. */
        private fun sector(file: DiscReader, n: Int): ByteArray? {
            val head = file.read(0, 24) ?: return null
            if (ascii(head, 0, 4) != "CISO") return file.read(n.toLong() * SECTOR, SECTOR)
            if (int(head, 16) != SECTOR) return null
            val index = file.read(24L + 4L * n, 8) ?: return null
            val align = head[21].toInt()
            fun offset(at: Int) = (int(index, at).toLong() and 0x7FFFFFFF) shl align
            if (int(index, 0) < 0) return file.read(offset(0), SECTOR)
            val packed = file.read(offset(0), (offset(4) - offset(0)).toInt().coerceIn(0, 2 * SECTOR)) ?: return null
            val inflater = Inflater(true)
            return try {
                inflater.setInput(packed)
                val out = ByteArray(SECTOR)
                var done = 0
                while (done < SECTOR) {
                    val got = inflater.inflate(out, done, SECTOR - done)
                    if (got == 0) return null
                    done += got
                }
                out
            } finally {
                inflater.end()
            }
        }

        private fun int(bytes: ByteArray, at: Int): Int =
            (0..3).fold(0) { value, i -> value or ((bytes[at + i].toInt() and 0xFF) shl (8 * i)) }

        private fun long(bytes: ByteArray, at: Int): Long = (int(bytes, at).toLong() and 0xFFFFFFFFL) or (int(bytes, at + 4).toLong() shl 32)

        private fun ascii(bytes: ByteArray, at: Int, size: Int) = String(bytes, at, size, Charsets.ISO_8859_1)
    }
}
