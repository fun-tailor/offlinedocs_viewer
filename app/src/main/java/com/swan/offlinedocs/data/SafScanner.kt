package com.swan.offlinedocs.data

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import java.util.ArrayDeque

object SafScanner {
    private const val INDEX_FILE = "index.html"
    const val ROOT_LIBRARY_ID = "__root__"

    private data class Child(
        val documentId: String,
        val name: String,
        val mimeType: String
    ) {
        val isDirectory: Boolean
            get() = mimeType == DocumentsContract.Document.MIME_TYPE_DIR
    }

    private data class DirTask(
        val documentId: String,
        val prefix: String,
        val children: List<Child>? = null
    )

    fun scan(resolver: ContentResolver, treeUri: Uri, rootName: String): LibraryIndex {
        val rootDocumentId = DocumentsContract.getTreeDocumentId(treeUri)
        val rootChildren = listChildren(resolver, treeUri, rootDocumentId)
            ?: error("无法读取所选文件夹，请检查目录权限")

        val librariesById = LinkedHashMap<String, DocLibrary>()
        val rootHasIndex = rootChildren.any { !it.isDirectory && it.name == INDEX_FILE }

        if (rootHasIndex) {
            librariesById[ROOT_LIBRARY_ID] = DocLibrary(
                id = ROOT_LIBRARY_ID,
                name = rootName,
                files = scanLibrary(resolver, treeUri, rootDocumentId, rootChildren)
            )
        } else {
            rootChildren
                .asSequence()
                .filter { it.isDirectory && it.name.isNotBlank() }
                .sortedBy { it.name }
                .forEach { directory ->
                    val children = listChildren(resolver, treeUri, directory.documentId) ?: return@forEach
                    if (children.none { !it.isDirectory && it.name == INDEX_FILE }) return@forEach
                    librariesById[directory.name] = DocLibrary(
                        id = directory.name,
                        name = directory.name,
                        files = scanLibrary(resolver, treeUri, directory.documentId, children)
                    )
                }
        }

        return LibraryIndex(
            treeUri = treeUri.toString(),
            rootName = rootName,
            libraries = librariesById.values.toList()
        )
    }

    /**
     * 增量扫描：保留已有库的文件列表，只查找尚未收录的顶层库文件夹
     * （顶层目录或根目录本身，且其中包含 index.html）。
     * 已存在库内部新增/删除的文件不会在这里刷新，需要“完整重扫”。
     */
    fun scanIncremental(
        resolver: ContentResolver,
        treeUri: Uri,
        rootName: String,
        existing: LibraryIndex
    ): LibraryIndex {
        val rootDocumentId = DocumentsContract.getTreeDocumentId(treeUri)
        val rootChildren = listChildren(resolver, treeUri, rootDocumentId)
            ?: error("无法读取所选文件夹，请检查目录权限")

        val librariesById = LinkedHashMap<String, DocLibrary>()
        existing.libraries.forEach { librariesById[it.id] = it }

        val rootHasIndex = rootChildren.any { !it.isDirectory && it.name == INDEX_FILE }
        if (rootHasIndex && !librariesById.containsKey(ROOT_LIBRARY_ID)) {
            librariesById[ROOT_LIBRARY_ID] = DocLibrary(
                id = ROOT_LIBRARY_ID,
                name = rootName,
                files = scanLibrary(resolver, treeUri, rootDocumentId, rootChildren)
            )
        } else if (!rootHasIndex) {
            rootChildren
                .asSequence()
                .filter { it.isDirectory && it.name.isNotBlank() }
                .sortedBy { it.name }
                .forEach { directory ->
                    if (librariesById.containsKey(directory.name)) return@forEach
                    val children = listChildren(resolver, treeUri, directory.documentId)
                        ?: return@forEach
                    if (children.none { !it.isDirectory && it.name == INDEX_FILE }) {
                        return@forEach
                    }
                    librariesById[directory.name] = DocLibrary(
                        id = directory.name,
                        name = directory.name,
                        files = scanLibrary(resolver, treeUri, directory.documentId, children)
                    )
                }
        }

        return LibraryIndex(
            treeUri = treeUri.toString(),
            rootName = rootName,
            libraries = librariesById.values.toList()
        )
    }

    /** 只重建一个库的文件列表。 */
    fun rescanLibrary(
        resolver: ContentResolver,
        treeUri: Uri,
        library: DocLibrary
    ): DocLibrary {
        val rootDocumentId = DocumentsContract.getTreeDocumentId(treeUri)
        val rootChildren = listChildren(resolver, treeUri, rootDocumentId)
            ?: error("无法读取所选文件夹，请检查目录权限")

        if (library.id == ROOT_LIBRARY_ID) {
            return library.copy(
                files = scanLibrary(resolver, treeUri, rootDocumentId, rootChildren)
            )
        }

        val directory = rootChildren.firstOrNull {
            it.isDirectory && it.name == library.id
        } ?: error("库文件夹“${library.name}”已不存在")
        val children = listChildren(resolver, treeUri, directory.documentId)
            ?: error("无法读取库“${library.name}”")
        if (children.none { !it.isDirectory && it.name == INDEX_FILE }) {
            error("库“${library.name}”中未找到 index.html")
        }
        return library.copy(
            files = scanLibrary(resolver, treeUri, directory.documentId, children)
        )
    }

    private fun scanLibrary(
        resolver: ContentResolver,
        treeUri: Uri,
        rootDocumentId: String,
        initialChildren: List<Child>
    ): Map<String, String> {
        val files = HashMap<String, String>()
        val stack = ArrayDeque<DirTask>()
        val visitedDirectories = HashSet<String>()

        visitedDirectories.add(rootDocumentId)
        stack.addLast(
            DirTask(documentId = rootDocumentId, prefix = "", children = initialChildren)
        )

        while (stack.isNotEmpty()) {
            val task = stack.removeLast()
            val children = task.children
                ?: listChildren(resolver, treeUri, task.documentId)
                ?: continue

            for (child in children) {
                if (child.name.isBlank()) continue
                val path = if (task.prefix.isEmpty()) {
                    child.name
                } else {
                    "${task.prefix}/${child.name}"
                }

                if (child.isDirectory) {
                    if (visitedDirectories.add(child.documentId)) {
                        stack.addLast(DirTask(documentId = child.documentId, prefix = path))
                    }
                } else {
                    files[path] = DocumentsContract.buildDocumentUriUsingTree(
                        treeUri,
                        child.documentId
                    ).toString()
                }
            }
        }
        return files
    }

    private fun listChildren(
        resolver: ContentResolver,
        treeUri: Uri,
        documentId: String
    ): List<Child>? {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, documentId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE
        )

        return try {
            resolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                val idIndex = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameIndex = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeIndex = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                if (idIndex < 0 || nameIndex < 0) return@use emptyList<Child>()

                val result = ArrayList<Child>(cursor.count.coerceAtLeast(0))
                while (cursor.moveToNext()) {
                    val id = cursor.getString(idIndex) ?: continue
                    val name = cursor.getString(nameIndex) ?: continue
                    val mime = if (mimeIndex >= 0) cursor.getString(mimeIndex) ?: "" else ""
                    if (id.isNotBlank() && name.isNotBlank()) {
                        result.add(Child(id, name, mime))
                    }
                }
                result
            }
        } catch (_: Exception) {
            null
        }
    }
}
