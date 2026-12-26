package org.clarestelle.cpython

import java.io.File

/**
 * App 私有 Python 專案檔案庫。
 * 專案檔案固定存放於 filesDir/projects/default，不要求廣泛儲存權限。
 */
internal class EditorProjectFileStore(
    filesDirectory: File,
    projectDirectory: File = File(filesDirectory, "projects/default")
) {
    private val root = projectDirectory.canonicalFile

    init {
        if (!root.isDirectory && !root.mkdirs()) {
            throw IllegalStateException("Unable to create Python project directory: ${root.absolutePath}")
        }
        check(root.isDirectory) { "Python project path is not a directory: ${root.absolutePath}" }
    }

    /** 僅列出根目錄內的 Python 檔案，避免掃描專案目錄以外的內容。 */
    fun listPythonFiles(): List<File> =
        root.listFiles()
            ?.filter { file ->
                file.isFile &&
                    file.extension.equals("py", ignoreCase = true) &&
                    file.canonicalFile.parentFile == root
            }
            ?.sortedBy { it.name.lowercase() }
            .orEmpty()

    fun createPythonFile(fileName: String): File {
        val normalizedName = fileName.trim()
        require(PYTHON_FILE_NAME.matches(normalizedName)) {
            "File name must use letters, numbers, dots, underscores, or hyphens and end with .py."
        }
        val target = resolveOwnedFile(File(root, normalizedName))
        check(!target.exists()) { "A project file with this name already exists: $normalizedName" }
        check(target.createNewFile()) { "Unable to create project file: ${target.absolutePath}" }
        check(target.isFile) { "Project file was not created: ${target.absolutePath}" }
        return target
    }

    fun read(file: File): String {
        val owned = resolveOwnedFile(file)
        check(owned.isFile) { "Project file does not exist: ${owned.absolutePath}" }
        return owned.readText(Charsets.UTF_8)
    }

    fun write(file: File, content: String) {
        val owned = resolveOwnedFile(file)
        check(owned.isFile) { "Project file does not exist: ${owned.absolutePath}" }
        owned.writeText(content, Charsets.UTF_8)
        check(owned.isFile && owned.readText(Charsets.UTF_8) == content) {
            "Project file verification failed after saving: ${owned.absolutePath}"
        }
    }

    /** 以檔名儲存至專案根目錄；不存在時建立，寫入後逐位元組讀回驗證。 */
    fun writeNamed(fileName: String, content: String): File {
        val normalizedName = fileName.trim()
        require(PYTHON_FILE_NAME.matches(normalizedName)) {
            "File name must use letters, numbers, dots, underscores, or hyphens and end with .py."
        }
        val target = resolveOwnedFile(File(root, normalizedName))
        if (!target.exists()) {
            check(target.createNewFile()) { "Unable to create project file: ${target.absolutePath}" }
        }
        write(target, content)
        check(target.isFile && target.readText(Charsets.UTF_8) == content) {
            "Project file final verification failed: ${target.absolutePath}"
        }
        return target
    }

    private fun resolveOwnedFile(file: File): File {
        val canonical = file.canonicalFile
        require(canonical.parentFile == root) {
            "Project file must remain directly inside ${root.absolutePath}"
        }
        return canonical
    }

    private companion object {
        val PYTHON_FILE_NAME = Regex("[A-Za-z0-9_.-]+\\.py", RegexOption.IGNORE_CASE)
    }
}
