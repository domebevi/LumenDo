package dev.odinportal.lumen.core.saves

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import dev.odinportal.lumen.core.library.SafLocation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * LumenDo: a platform's saves folder through the Storage Access Framework: [location] (a granted tree or a folder in
 * one) and paths inside it. Listing walks [maxDepth] folders down (`Card A/EUR/x.gci` is three).
 */
class AndroidSavesFolder(private val context: Context, location: Uri, private val maxDepth: Int = MAX_DEPTH) : SavesFolder {
    private val tree: Uri = SafLocation.grantUri(location)
    private val rootId: String = SafLocation.documentId(location)

    private data class Child(val id: String, val name: String, val isDirectory: Boolean, val modified: Long)

    private fun children(parentId: String): List<Child> {
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        )
        val cursor = context.contentResolver.query(uri, projection, null, null, null) ?: return emptyList()
        return cursor.use {
            buildList {
                while (it.moveToNext()) {
                    add(
                        Child(
                            id = it.getString(0),
                            name = it.getString(1) ?: "",
                            isDirectory = it.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR,
                            modified = if (it.isNull(3)) 0L else it.getLong(3),
                        ),
                    )
                }
            }
        }
    }

    override suspend fun list(): List<SaveBundle.SaveFile> = withContext(Dispatchers.IO) {
        val out = mutableListOf<SaveBundle.SaveFile>()
        fun walk(id: String, prefix: String, depth: Int) {
            for (child in children(id)) {
                if (child.name.isEmpty() || child.name.startsWith(".")) continue
                val path = prefix + child.name
                if (child.isDirectory) {
                    if (depth < maxDepth) walk(child.id, "$path/", depth + 1)
                } else if (out.size < MAX_FILES) {
                    out += SaveBundle.SaveFile(path, child.modified)
                }
            }
        }
        walk(rootId, "", 1)
        out
    }

    /** The document at [path], walking down by name; null when a part isn't there. */
    private fun find(path: String, makeFolders: Boolean = false): Pair<String, String?>? {
        val parts = (SaveBundle.safePath(path) ?: return null).split('/')
        var parent = rootId
        for (folder in parts.dropLast(1)) {
            parent = children(parent).firstOrNull { it.isDirectory && it.name == folder }?.id
                ?: if (makeFolders) createIn(parent, folder, DocumentsContract.Document.MIME_TYPE_DIR) ?: return null else return null
        }
        val file = children(parent).firstOrNull { !it.isDirectory && it.name == parts.last() }?.id
        return parent to file
    }

    private fun createIn(parentId: String, name: String, mime: String): String? =
        DocumentsContract.createDocument(context.contentResolver, DocumentsContract.buildDocumentUriUsingTree(tree, parentId), mime, name)
            ?.let(DocumentsContract::getDocumentId)

    override suspend fun read(path: String): ByteArray? = withContext(Dispatchers.IO) {
        runCatching {
            val id = find(path)?.second ?: return@runCatching null
            context.contentResolver.openInputStream(DocumentsContract.buildDocumentUriUsingTree(tree, id))?.use { it.readNBytes(SaveBundle.MAX_BYTES + 1) }
        }.getOrNull()
    }

    override suspend fun write(path: String, bytes: ByteArray): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val (parent, existing) = find(path, makeFolders = true) ?: return@runCatching false
            // the provider may add an extension for a typed file: a save's name stays as it was
            val id = existing ?: createIn(parent, path.substringAfterLast('/'), "application/octet-stream") ?: return@runCatching false
            val out = context.contentResolver.openOutputStream(DocumentsContract.buildDocumentUriUsingTree(tree, id), "wt") ?: return@runCatching false
            out.use { it.write(bytes) }
            true
        }.getOrDefault(false)
    }

    companion object {
        const val MAX_DEPTH = 5
        const val MAX_FILES = 5_000
    }
}
