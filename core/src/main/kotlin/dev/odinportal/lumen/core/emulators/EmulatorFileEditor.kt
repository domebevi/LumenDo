package dev.odinportal.lumen.core.emulators

import dev.odinportal.lumen.core.retro.EmulatorFiles
import dev.odinportal.lumen.privileged.LeftoverEnd
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** LumenDo: how a change to an emulator's files went. */
enum class EmulatorEdit {
    DONE,

    /** The emulator is open: it would write its own settings over the change when it closes. */
    OPEN,

    /** It was never opened, or hasn't chosen its folder: there are no settings to write in. */
    NOT_SET_UP,

    /** It couldn't be read or written; its settings are as they were. */
    FAILED,
}

/**
 * LumenDo: changes an emulator's own files without ever risking them: only with the emulator closed ([endLeftover]), after a
 * copy of each beside it (`.lumendo.bak`), then read back: files that don't read as written go back to what they were.
 */
class EmulatorFileEditor(private val files: EmulatorFiles, private val endLeftover: suspend (String) -> LeftoverEnd) {
    /** [paths]' texts, byte by byte (ISO 8859-1) so whatever else they hold comes back as it was; null when root can't read. */
    suspend fun read(paths: List<String>): List<String?>? = files.read(paths)?.map { it?.toString(Charsets.ISO_8859_1) }

    /**
     * Writes what [change] makes of [paths]' texts (null when missing), by path; a text that stays the same isn't written.
     * The first path must be there: it is once the emulator has been opened.
     */
    suspend fun edit(packageName: String, paths: List<String>, change: (Map<String, String?>) -> Map<String, String>): EmulatorEdit = oneAtATime.withLock {
        // never left half done by a screen that closes
        withContext(NonCancellable) {
            val seen = read(paths) ?: return@withContext EmulatorEdit.FAILED
            if (seen.first() == null) return@withContext EmulatorEdit.NOT_SET_UP
            if (changes(paths, seen, change).isEmpty()) return@withContext EmulatorEdit.DONE
            when (endLeftover(packageName)) {
                LeftoverEnd.ENDED -> Unit
                LeftoverEnd.OPEN -> return@withContext EmulatorEdit.OPEN
                LeftoverEnd.UNKNOWN -> return@withContext EmulatorEdit.FAILED
            }
            // again, now that it can't write them any more
            val before = read(paths) ?: return@withContext EmulatorEdit.FAILED
            if (before.first() == null) return@withContext EmulatorEdit.FAILED
            val wanted = changes(paths, before, change).map { (path, text) -> path to text.toByteArray(Charsets.ISO_8859_1) }
            if (wanted.isEmpty()) return@withContext EmulatorEdit.DONE
            val originals = wanted.mapNotNull { (path, _) -> before[paths.indexOf(path)]?.let { path to it.toByteArray(Charsets.ISO_8859_1) } }
            if (!backUp(originals)) return@withContext EmulatorEdit.FAILED
            files.write(wanted)
            if (reads(wanted)) return@withContext EmulatorEdit.DONE
            if (originals.isNotEmpty()) files.write(originals)
            EmulatorEdit.FAILED
        }
    }

    private fun changes(paths: List<String>, texts: List<String?>, change: (Map<String, String?>) -> Map<String, String>): Map<String, String> {
        val before = paths.zip(texts).toMap()
        return change(before).filter { (path, text) -> before[path] != text }
    }

    private suspend fun backUp(originals: List<Pair<String, ByteArray>>): Boolean {
        if (originals.isEmpty()) return true
        return files.copy(originals.map { (path, _) -> path to path + BACKUP }) && reads(originals.map { (path, bytes) -> path + BACKUP to bytes })
    }

    private suspend fun reads(wanted: List<Pair<String, ByteArray>>): Boolean {
        val found = files.read(wanted.map { it.first }) ?: return false
        return wanted.indices.all { wanted[it].second.contentEquals(found[it]) }
    }

    private companion object {
        /** For every editor: a sign-in and a setting may change the same file. */
        val oneAtATime = Mutex()

        const val BACKUP = ".lumendo.bak"
    }
}
