package org.clarestelle.cpython.official

import android.content.Context
import android.os.Build
import android.system.Os
import org.clarestelle.cpython.api.PythonExecutionRequest
import org.clarestelle.cpython.api.PythonExecutionResult
import org.clarestelle.cpython.api.PythonRuntime
import org.clarestelle.cpython.api.RuntimeCapability
import org.clarestelle.cpython.api.RuntimeConfig
import org.clarestelle.cpython.api.RuntimeDescriptor
import org.clarestelle.cpython.api.RuntimeTarget
import java.io.File
import java.io.FileNotFoundException

/**
 * Official CPython 3.15.3 Android embedded runtime.
 *
 * The interpreter is process-scoped: CPython finalization is irreversible for
 * this adapter instance/process, so a stopped interpreter cannot be restarted
 * without restarting the Android process. Cancellation is cooperative and is delivered
 * at CPython evaluation checkpoints; blocking native extensions are not forcibly preempted.
 */
class OfficialCpythonRuntime(context: Context) : PythonRuntime {
    private val appContext = context.applicationContext
    @Volatile private var initialized = false
    @Volatile private var finalized = false

    override val descriptor: RuntimeDescriptor
        get() {
            val abi = Build.SUPPORTED_ABIS.firstOrNull { it in SUPPORTED_ABIS } ?: "unknown"
            return RuntimeDescriptor(
                id = "official-cpython-3.15.3",
                target = RuntimeTarget.OFFICIAL_CPYTHON,
                pythonVersion = "3.15.3",
                abi = abi,
                architecture = abi,
                capabilities = setOf(RuntimeCapability.NATIVE_EXTENSIONS, RuntimeCapability.HOST_CALLBACKS)
            )
        }

    @Synchronized
    override fun initialize(config: RuntimeConfig) {
        synchronized(PROCESS_LOCK) {
            initializeProcessLocked(config)
        }
    }

    private fun initializeProcessLocked(config: RuntimeConfig) {
        check(!initialized) { "Official CPython is already initialized." }
        check(!finalized) { "Official CPython was finalized; restart the Android process before reinitializing." }
        require(Build.SUPPORTED_ABIS.any { it in SUPPORTED_ABIS }) {
            "This Official CPython build supports arm64-v8a and x86_64 only."
        }
        require(config.isolated) { "Official CPython currently requires an isolated RuntimeConfig." }
        require(config.environment.isEmpty()) { "Runtime environment overrides are not supported by this adapter yet." }

        val home = File(config.runtimeHome).canonicalFile
        val standardLibrary = File(config.standardLibraryPath).canonicalFile
        val sitePackages = File(config.sitePackagesPath).canonicalFile
        require(isInside(home, standardLibrary)) {
            "Standard library must be inside runtimeHome."
        }
        require(isInside(home, sitePackages)) {
            "Site-packages must be inside runtimeHome."
        }

        Os.setenv("TMPDIR", appContext.cacheDir.absolutePath, false)
        if (!home.exists() && !home.mkdirs()) {
            throw IllegalStateException("Unable to create CPython runtime home: $home")
        }
        val standardLibraryParent = standardLibrary.parentFile
            ?: throw IllegalArgumentException("Standard library path has no parent directory.")
        if (!standardLibraryParent.exists() && !standardLibraryParent.mkdirs()) {
            throw IllegalStateException("Unable to create standard-library parent: $standardLibraryParent")
        }

        extractStandardLibraryIfNeeded(standardLibrary)
        if (!sitePackages.exists() && !sitePackages.mkdirs()) {
            throw IllegalStateException("Unable to create site-packages directory: $sitePackages")
        }
        requireNonEmpty(File(standardLibrary, "os.py"))
        requireNonEmpty(File(standardLibrary, "encodings/__init__.py"))

        OfficialCpythonNative.initialize(
            home.absolutePath,
            standardLibrary.absolutePath,
            sitePackages.absolutePath,
            config.hostCallbacks,
            config.pythonUtf8Mode,
            config.writeBytecode
        )
        initialized = true
    }

    @Synchronized
    override fun execute(request: PythonExecutionRequest): PythonExecutionResult =
        synchronized(PROCESS_LOCK) {
            executeProcessLocked(request)
        }

    private fun executeProcessLocked(request: PythonExecutionRequest): PythonExecutionResult {
        check(initialized && !finalized) { "Official CPython is not ready." }
        val startedAt = System.nanoTime()
        val values = OfficialCpythonNative.execute(
            request.code,
            request.sourceName,
            request.workingDirectory
        )
        check(values.size == 4) { "Native CPython returned an invalid execution result." }
        val duration = (System.nanoTime() - startedAt) / 1_000_000L
        return PythonExecutionResult(
            standardOutput = values[0],
            standardError = values[1],
            exitCode = values[2].toIntOrNull()
                ?: throw IllegalStateException("Native CPython returned a non-numeric exit code: ${values[2]}"),
            durationMillis = duration,
            wasCancelled = values[3].toBooleanStrictOrNull()
                ?: throw IllegalStateException("Native CPython returned an invalid cancellation status: ${values[3]}")
        )
    }

    // 不取得 PROCESS_LOCK：取消請求必須能在 execute() 持鎖期間送達 JNI。
    override fun cancelExecution(): Boolean =
        initialized && !finalized && OfficialCpythonNative.cancelExecution()

    @Synchronized
    override fun shutdown() {
        synchronized(PROCESS_LOCK) {
            shutdownProcessLocked()
        }
    }

    private fun shutdownProcessLocked() {
        if (!initialized || finalized) return
        OfficialCpythonNative.shutdown()
        initialized = false
        finalized = true
    }

    /**
     * 標準庫資產在同一個 App 版本內不會改變；有效標記可避免每次啟動重複解壓數千個檔案。
     * 標記先失效、成功解壓後再原子發布，避免中斷後誤判為完整。
     */
    private fun extractStandardLibraryIfNeeded(destination: File) {
        val parent = destination.parentFile
            ?: throw IllegalArgumentException("Standard library path has no parent directory.")
        val marker = File(parent, "${destination.name}.extracted-version")
        val markerTemp = File(parent, "${marker.name}.tmp")
        val expected = standardLibraryAssetVersion()
        val requiredFiles = listOf(
            "os.py",
            "codecs.py",
            "site.py",
            "encodings/__init__.py",
            "importlib/__init__.py"
        )
        val upToDate = marker.isFile &&
            runCatching { marker.readText() }.getOrNull() == expected &&
            requiredFiles.all { relativePath ->
                File(destination, relativePath).let { it.isFile && it.length() > 0L }
            }

        if (upToDate) return

        if (marker.exists() && !marker.delete()) {
            throw IllegalStateException("Unable to clear stale standard-library marker: $marker")
        }
        if (markerTemp.exists() && !markerTemp.delete()) {
            throw IllegalStateException("Unable to clear temporary standard-library marker: $markerTemp")
        }

        try {
            extractStandardLibrary(destination)
            requiredFiles.forEach { relativePath ->
                requireNonEmpty(File(destination, relativePath))
            }

            markerTemp.writeText(expected)
            check(markerTemp.isFile && markerTemp.length() > 0L) {
                "Standard-library version marker was not written: $markerTemp"
            }
            check(markerTemp.readText() == expected) {
                "Standard-library version marker verification failed: $markerTemp"
            }
            if (!markerTemp.renameTo(marker)) {
                throw IllegalStateException("Unable to publish standard-library version marker: $marker")
            }
        } catch (failure: Exception) {
            markerTemp.delete()
            throw failure
        }
    }

    /** App 更新後 versionCode 或 lastUpdateTime 改變時，強制重新解壓標準庫。 */
    @Suppress("DEPRECATION")
    private fun standardLibraryAssetVersion(): String {
        val info = appContext.packageManager.getPackageInfo(appContext.packageName, 0)
        val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode
        } else {
            info.versionCode.toLong()
        }
        return "3.15.3:$code:${info.lastUpdateTime}"
    }

    private fun extractStandardLibrary(destination: File) {
        val staging = File(destination.parentFile, "${destination.name}.staging")
        if (staging.exists() && !staging.deleteRecursively()) {
            throw IllegalStateException("Unable to clear stale CPython staging directory: $staging")
        }
        if (!staging.mkdirs()) {
            throw IllegalStateException("Unable to create CPython staging directory: $staging")
        }

        try {
            copyAssetDirectory("python/lib/python3.15", staging)
            requireNonEmpty(File(staging, "os.py"))
            requireNonEmpty(File(staging, "encodings/__init__.py"))

            val backup = File(destination.parentFile, "${destination.name}.previous")
            if (backup.exists() && !backup.deleteRecursively()) {
                throw IllegalStateException("Unable to clear previous CPython standard-library backup: $backup")
            }
            val hadPrevious = destination.exists()
            if (hadPrevious && !destination.renameTo(backup)) {
                throw IllegalStateException("Unable to preserve existing CPython standard library: $destination")
            }
            if (!staging.renameTo(destination)) {
                if (hadPrevious) backup.renameTo(destination)
                throw IllegalStateException("Unable to publish extracted CPython standard library: $destination")
            }
            if (backup.exists() && !backup.deleteRecursively()) {
                throw IllegalStateException("New CPython standard library is active, but backup cleanup failed: $backup")
            }
        } catch (failure: Exception) {
            staging.deleteRecursively()
            throw failure
        }
    }

    private fun copyAssetDirectory(assetPath: String, destination: File) {
        val children = appContext.assets.list(assetPath)
            ?: throw IllegalStateException("Unable to list CPython asset directory: $assetPath")

        if (children.isNotEmpty()) {
            if (!destination.exists() && !destination.mkdirs()) {
                throw IllegalStateException("Unable to create CPython directory: $destination")
            }
            for (child in children) {
                val restoredName = child.removeSuffix("-")
                copyAssetDirectory("$assetPath/$child", File(destination, restoredName))
            }
            return
        }

        try {
            appContext.assets.open(assetPath).use { input ->
                destination.parentFile?.let { parent ->
                    if (!parent.exists() && !parent.mkdirs()) {
                        throw IllegalStateException("Unable to create CPython asset parent: $parent")
                    }
                }
                destination.outputStream().use { output -> input.copyTo(output) }
            }
        } catch (missing: FileNotFoundException) {
            // Android assets omit empty directories; create the directory explicitly.
            if (!destination.exists() && !destination.mkdirs()) {
                throw IllegalStateException("Unable to create empty CPython directory: $destination", missing)
            }
        }

        if (!destination.exists()) {
            throw IllegalStateException("CPython asset extraction produced no file: $destination")
        }
    }

    private fun requireNonEmpty(file: File) {
        check(file.isFile && file.length() > 0L) {
            "Required CPython runtime file is missing or empty: $file"
        }
    }

    private fun isInside(parent: File, child: File): Boolean =
        child.path.startsWith(parent.path + File.separator)

    companion object {
        // CPython 與 JNI 狀態屬於整個 Android process，不能只鎖單一 Runtime 物件。
        private val PROCESS_LOCK = Any()
        private val SUPPORTED_ABIS = setOf("arm64-v8a", "x86_64")
    }

}
