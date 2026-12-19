package org.celestia.estoile

import android.content.res.AssetFileDescriptor
import android.database.MatrixCursor
import android.graphics.Point
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document as Doc
import android.provider.DocumentsContract.Root
import android.provider.DocumentsProvider
import android.system.Os
import android.system.OsConstants.*
import android.webkit.MimeTypeMap
import java.io.File
import java.io.FileNotFoundException

/** Only the current daily HOME. A change of generation or consent invalidates old IDs. */
class HomeProvider : DocumentsProvider() {
    private val ctx get() = requireNotNull(context)
    private val authority get() = ctx.packageName + ".documents"
    private val protected = setOf(".ssh", ".gnupg", ".config", ".local", ".cache", ".mozilla",
        ".pki", ".aws", ".kube", ".docker", ".password-store", ".git", ".git-credentials",
        ".netrc", ".env", ".npmrc", ".profile", ".bashrc", ".bash_history", ".zshrc",
        ".zprofile", ".zlogin", ".zshenv", ".zsh_history", ".gitconfig", ".cargo", ".android")
    private val columns = arrayOf(Doc.COLUMN_DOCUMENT_ID, Doc.COLUMN_DISPLAY_NAME,
        Doc.COLUMN_MIME_TYPE, Doc.COLUMN_SIZE, Doc.COLUMN_LAST_MODIFIED, Doc.COLUMN_FLAGS)

    override fun onCreate() = true
    private fun deny(): Nothing = throw FileNotFoundException("此文件不可共享")
    private fun allowed(name: String, share: Sharing.Export) =
        name.isNotEmpty() && name != "." && name != ".." && '/' !in name && '\u0000' !in name &&
            !name.startsWith(".env.") && name !in protected && (share.hidden || !name.startsWith('.'))

    private fun valid(file: File): Boolean {
        val stat = Os.lstat(file.path)
        return S_ISDIR(stat.st_mode) || (S_ISREG(stat.st_mode) && stat.st_nlink == 1L)
    }

    // Hold each parent open while descending. A guest symlink swap cannot redirect
    // an open/create/truncate operation into a different directory.
    private fun <T> access(id: String, block: (File, Sharing.Export) -> T): T {
        val share = Sharing.export(ctx) ?: deny()
        val parts = id.split('/')
        if (parts.first() != share.id || parts.drop(1).any { !allowed(it, share) }) deny()
        val handles = mutableListOf<ParcelFileDescriptor>()
        try {
            var file = ctx.filesDir.canonicalFile
            val names = share.home.relativeTo(file).path.split('/') + parts.drop(1)
            for (name in names) {
                val fd = Os.open(file.path, O_RDONLY or O_NONBLOCK or O_NOFOLLOW or O_CLOEXEC, 0)
                val handle = try {
                    if (!S_ISDIR(Os.fstat(fd).st_mode)) deny()
                    ParcelFileDescriptor.dup(fd)
                } finally { Os.close(fd) }
                handles.add(handle)
                file = File("/proc/self/fd/${handle.fd}", name)
            }
            if (!valid(file)) deny()
            return block(file, share)
        } catch (e: android.system.ErrnoException) {
            throw FileNotFoundException(e.message).apply { initCause(e) }
        } finally {
            handles.asReversed().forEach { it.close() }
        }
    }

    private fun MatrixCursor.row(vararg pairs: Pair<String, Any?>) {
        val values = pairs.toMap()
        addRow(columnNames.map { values[it] }.toTypedArray())
    }

    override fun queryRoots(projection: Array<String>?) = MatrixCursor(projection ?: arrayOf(
        Root.COLUMN_ROOT_ID, Root.COLUMN_DOCUMENT_ID, Root.COLUMN_TITLE, Root.COLUMN_FLAGS,
        Root.COLUMN_ICON, Root.COLUMN_MIME_TYPES, Root.COLUMN_AVAILABLE_BYTES)).apply {
        val share = runCatching { Sharing.export(ctx) }.getOrNull() ?: return@apply
        row(Root.COLUMN_ROOT_ID to share.id, Root.COLUMN_DOCUMENT_ID to share.id,
            Root.COLUMN_TITLE to "Celestia-Estoile", Root.COLUMN_ICON to android.R.drawable.ic_menu_agenda,
            Root.COLUMN_MIME_TYPES to "*/*", Root.COLUMN_AVAILABLE_BYTES to share.home.usableSpace,
            Root.COLUMN_FLAGS to (Root.FLAG_SUPPORTS_CREATE or Root.FLAG_SUPPORTS_SEARCH or Root.FLAG_SUPPORTS_IS_CHILD))
    }

    private fun MatrixCursor.entry(file: File, id: String) {
        val dir = file.isDirectory
        val type = if (dir) Doc.MIME_TYPE_DIR else
            MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase()) ?: "application/octet-stream"
        var flags = if (dir) Doc.FLAG_DIR_SUPPORTS_CREATE else Doc.FLAG_SUPPORTS_WRITE or Doc.FLAG_SUPPORTS_COPY
        if ('/' in id) flags = flags or Doc.FLAG_SUPPORTS_DELETE or Doc.FLAG_SUPPORTS_RENAME or Doc.FLAG_SUPPORTS_MOVE
        if (type.startsWith("image/")) flags = flags or Doc.FLAG_SUPPORTS_THUMBNAIL
        row(Doc.COLUMN_DOCUMENT_ID to id, Doc.COLUMN_DISPLAY_NAME to file.name, Doc.COLUMN_MIME_TYPE to type,
            Doc.COLUMN_FLAGS to flags, Doc.COLUMN_SIZE to if (dir) null else file.length(),
            Doc.COLUMN_LAST_MODIFIED to file.lastModified())
    }

    override fun queryDocument(documentId: String, projection: Array<String>?) =
        MatrixCursor(projection ?: columns).apply { access(documentId) { file, _ -> entry(file, documentId) } }

    override fun queryChildDocuments(parentDocumentId: String, projection: Array<String>?, sortOrder: String?) =
        MatrixCursor(projection ?: columns).apply {
            access(parentDocumentId) { parent, share ->
                for (child in parent.listFiles() ?: deny()) {
                    if (allowed(child.name, share) && runCatching { valid(child) }.getOrDefault(false))
                        entry(child, "$parentDocumentId/${child.name}")
                }
            }
            setNotificationUri(ctx.contentResolver, DocumentsContract.buildChildDocumentsUri(authority, parentDocumentId))
        }

    override fun querySearchDocuments(rootId: String, query: String, projection: Array<String>?) =
        MatrixCursor(projection ?: columns).apply {
            if ('/' in rootId) deny()
            val queue = ArrayDeque<String>()
            queue.add(rootId)
            var remaining = 10000
            while (queue.isNotEmpty() && count < 64 && remaining > 0) {
                val id = queue.removeFirst()
                access(id) { parent, share ->
                    for (f in parent.listFiles().orEmpty()) {
                        if (--remaining < 0 || count >= 64) break
                        if (!allowed(f.name, share) || !runCatching { valid(f) }.getOrDefault(false)) continue
                        val child = "$id/${f.name}"
                        if (f.isDirectory) queue.add(child)
                        if (f.name.contains(query, ignoreCase = true)) entry(f, child)
                    }
                }
            }
        }

    override fun isChildDocument(parentDocumentId: String, documentId: String) =
        documentId.startsWith("$parentDocumentId/") && runCatching { access(documentId) { _, _ -> true } }.getOrDefault(false)

    override fun findDocumentPath(parentDocumentId: String?, childDocumentId: String): DocumentsContract.Path {
        val root = access(childDocumentId) { _, share -> share.id }
        val parent = parentDocumentId ?: root
        if (parent != childDocumentId && !childDocumentId.startsWith("$parent/")) deny()
        val ids = generateSequence(childDocumentId) { if (it == parent) null else it.substringBeforeLast('/') }
        return DocumentsContract.Path(if (parentDocumentId == null) root else null, ids.toList().asReversed())
    }

    override fun openDocument(documentId: String, mode: String, signal: CancellationSignal?) =
        access(documentId) { file, _ ->
            signal?.throwIfCanceled()
            val flags = when (mode) {
                "r" -> O_RDONLY
                "w", "wt" -> O_WRONLY
                "wa" -> O_WRONLY or O_APPEND
                "rw", "rwt" -> O_RDWR
                else -> deny()
            }
            val fd = Os.open(file.path, flags or O_NOFOLLOW or O_CLOEXEC or O_NONBLOCK, 0)
            try {
                val st = Os.fstat(fd)
                if (!S_ISREG(st.st_mode) || st.st_nlink != 1L) deny()
                if (mode in listOf("w", "wt", "rwt")) Os.ftruncate(fd, 0)
                ParcelFileDescriptor.dup(fd)
            } finally { Os.close(fd) }
        }

    override fun openDocumentThumbnail(documentId: String, sizeHint: Point?, signal: CancellationSignal?) =
        AssetFileDescriptor(openDocument(documentId, "r", signal), 0, AssetFileDescriptor.UNKNOWN_LENGTH)

    private fun changed(parent: String) {
        ctx.contentResolver.notifyChange(DocumentsContract.buildChildDocumentsUri(authority, parent), null)
    }

    @Synchronized override fun createDocument(parentDocumentId: String, mimeType: String, displayName: String): String =
        access(parentDocumentId) { parent, share ->
            if (!allowed(displayName, share)) deny()
            val dir = mimeType == Doc.MIME_TYPE_DIR
            val original = File(displayName)
            var name = displayName
            var i = 2
            while (true) {
                val file = File(parent, name)
                if (if (dir) file.mkdir() else file.createNewFile()) break
                if (!file.exists() || i > 1000) deny()
                name = if (dir || original.extension.isEmpty()) "$displayName (${i++})"
                    else "${original.nameWithoutExtension} (${i++}).${original.extension}"
            }
            changed(parentDocumentId)
            "$parentDocumentId/$name"
        }

    @Synchronized override fun copyDocument(sourceDocumentId: String, targetParentDocumentId: String): String {
        val src = openDocument(sourceDocumentId, "r", null)
        return ParcelFileDescriptor.AutoCloseInputStream(src).use { input ->
            val id = createDocument(targetParentDocumentId, "application/octet-stream", sourceDocumentId.substringAfterLast('/'))
            try {
                ParcelFileDescriptor.AutoCloseOutputStream(openDocument(id, "w", null)).use { input.copyTo(it) }
                id
            } catch (e: Exception) {
                runCatching { deleteDocument(id) }
                throw e
            }
        }
    }

    private fun parent(id: String) = id.substringBeforeLast('/', "").ifEmpty { deny() }

    @Synchronized override fun renameDocument(documentId: String, displayName: String) =
        move(documentId, parent(documentId), displayName)

    @Synchronized override fun moveDocument(sourceDocumentId: String, sourceParentDocumentId: String, targetParentDocumentId: String): String {
        if (parent(sourceDocumentId) != sourceParentDocumentId) deny()
        return move(sourceDocumentId, targetParentDocumentId, sourceDocumentId.substringAfterLast('/'))
    }

    private fun move(id: String, dest: String, name: String): String = access(id) { source, _ ->
        val from = parent(id)
        access(dest) { folder, share ->
            if (!allowed(name, share)) deny()
            val target = File(folder, name)
            if (java.nio.file.Files.exists(target.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) deny()
            java.nio.file.Files.move(source.toPath(), target.toPath())
            changed(from)
            changed(dest)
            "$dest/$name"
        }
    }

    @Synchronized override fun deleteDocument(documentId: String) {
        val from = parent(documentId)
        // Validate the whole tree before removing anything, including hidden descendants.
        val pending = mutableListOf(documentId)
        var i = 0
        while (i < pending.size) {
            val id = pending[i++]
            access(id) { file, _ ->
                if (file.isDirectory) for (name in file.list() ?: deny()) pending.add("$id/$name")
            }
        }
        for (id in pending.asReversed()) access(id) { file, _ -> if (!file.delete()) deny() }
        changed(from)
    }
}
