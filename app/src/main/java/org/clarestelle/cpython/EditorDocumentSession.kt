package org.clarestelle.cpython

import java.io.File

/** Editor 文件分頁的不可變快照；UI 不直接修改底層文件狀態。 */
internal data class EditorDocumentSnapshot(
    val key: String,
    val name: String,
    val content: String,
    val isProjectFile: Boolean,
    val isDirty: Boolean
)

/**
 * 管理 Editor 的暫存分頁與專案文件。
 * 此類別不依賴 Android View、Activity 或 Python Runtime，可獨立測試。
 */
internal class EditorDocumentSession(
    private val projectStore: EditorProjectFileStore,
    initialContent: String
) {
    private data class Document(
        val key: String,
        val name: String,
        val file: File?,
        var content: String,
        var savedContent: String?
    )

    private val documents = linkedMapOf<String, Document>()
    private var activeKey = "scratch:main.py"

    init {
        documents[activeKey] = Document(
            key = activeKey,
            name = "main.py",
            file = null,
            content = initialContent,
            savedContent = null
        )
    }

    fun documentKeys(): List<String> = documents.keys.toList()

    fun activeDocument(): EditorDocumentSnapshot = snapshot(
        documents[activeKey] ?: error("Active Editor document is missing: $activeKey")
    )

    fun document(key: String): EditorDocumentSnapshot? = documents[key]?.let(::snapshot)

    fun select(key: String): EditorDocumentSnapshot {
        val selected = documents[key]
            ?: throw IllegalArgumentException("Editor document does not exist: $key")
        activeKey = key
        return snapshot(selected)
    }

    fun updateActiveContent(content: String) {
        val active = documents[activeKey]
            ?: error("Active Editor document is missing: $activeKey")
        active.content = content
    }

    fun createScratchDocument(): EditorDocumentSnapshot {
        var index = documents.size + 1
        while (documents.containsKey("scratch:script$index.py")) index++
        val key = "scratch:script$index.py"
        val document = Document(
            key = key,
            name = "script$index.py",
            file = null,
            content = "",
            savedContent = null
        )
        documents[key] = document
        activeKey = key
        return snapshot(document)
    }

    fun openProjectFile(file: File): EditorDocumentSnapshot {
        val canonical = file.canonicalFile
        val content = projectStore.read(canonical)
        val key = "project:${canonical.path}"
        val document = documents[key] ?: Document(
            key = key,
            name = canonical.name,
            file = canonical,
            content = content,
            savedContent = content
        ).also { documents[key] = it }
        activeKey = key
        return snapshot(document)
    }

    fun createProjectFile(fileName: String): EditorDocumentSnapshot {
        val file = projectStore.createPythonFile(fileName)
        val content = projectStore.read(file)
        val key = "project:${file.canonicalPath}"
        val document = Document(
            key = key,
            name = file.name,
            file = file.canonicalFile,
            content = content,
            savedContent = content
        )
        documents[key] = document
        activeKey = key
        return snapshot(document)
    }

    fun saveActive(content: String): File {
        val active = documents[activeKey]
            ?: error("Active Editor document is missing: $activeKey")
        val file = active.file
            ?: throw IllegalStateException("The active document is a temporary tab, not a project file.")
        projectStore.write(file, content)
        active.content = content
        active.savedContent = content
        return file
    }

    fun listProjectFiles(): List<File> = projectStore.listPythonFiles()

    private fun snapshot(document: Document) = EditorDocumentSnapshot(
        key = document.key,
        name = document.name,
        content = document.content,
        isProjectFile = document.file != null,
        isDirty = document.savedContent?.let { it != document.content } ?: true
    )
}
