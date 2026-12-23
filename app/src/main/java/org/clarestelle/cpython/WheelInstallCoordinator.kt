package org.clarestelle.cpython

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.util.Log
import org.clarestelle.cpython.packages.WheelArchiveCache
import org.clarestelle.cpython.packages.WheelInstallResult
import java.io.File
import java.util.UUID

internal enum class WheelInstallStatus {
    IDLE,
    INSTALLING,
    SUCCEEDED,
    FAILED,
    INTERRUPTED
}

internal data class WheelInstallSnapshot(
    val status: WheelInstallStatus,
    val result: WheelInstallResult? = null,
    val errorMessage: String? = null,
    val errorStackTrace: String? = null
)

/**
 * Owns Wheel installation independently of Activity instances.
 *
 * In-memory listeners survive configuration changes through the Application owner.
 * A persisted state record detects process death and never retries an interrupted install.
 */
internal class WheelInstallCoordinator(
    private val application: CpythonApplication
) {
    private val preferences = application.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val lock = Any()
    private val listeners = mutableSetOf<(WheelInstallSnapshot) -> Unit>()

    @Volatile
    private var snapshot: WheelInstallSnapshot = restoreSnapshot()

    init {
        if (snapshot.status == WheelInstallStatus.INTERRUPTED) {
            persist(snapshot)
            try {
                application.runtimeExecutor.execute { cleanupInterruptedTemporaryFiles() }
            } catch (failure: Exception) {
                Log.e(TAG, "Unable to schedule interrupted Wheel temporary-file cleanup.", failure)
            }
        }
    }

    fun currentSnapshot(): WheelInstallSnapshot = synchronized(lock) { snapshot }

    /** 僅供 Instrumentation 清理測試產生的終態；禁止重設仍在執行的安裝工作。 */
    internal fun resetForTesting() {
        val idle = WheelInstallSnapshot(WheelInstallStatus.IDLE)
        synchronized(lock) {
            check(snapshot.status != WheelInstallStatus.INSTALLING) {
                "Cannot reset Wheel installation state while a task is running."
            }
            check(persist(idle)) {
                "Unable to persist the reset Wheel installation state."
            }
            snapshot = idle
        }
        dispatch(idle)
    }

    /** 訂閱後續狀態變化；[emitCurrent] 控制是否先回傳目前快照。 */
    fun observe(
        listener: (WheelInstallSnapshot) -> Unit,
        emitCurrent: Boolean = true
    ): AutoCloseable {
        val current = synchronized(lock) {
            listeners.add(listener)
            snapshot
        }
        if (emitCurrent) {
            mainHandler.post {
                val stillRegistered = synchronized(lock) { listener in listeners }
                if (stillRegistered) listener(current)
            }
        }
        return AutoCloseable {
            synchronized(lock) {
                listeners.remove(listener)
            }
        }
    }

    fun start(uri: Uri): Boolean {
        val installing = WheelInstallSnapshot(WheelInstallStatus.INSTALLING)
        synchronized(lock) {
            if (snapshot.status == WheelInstallStatus.INSTALLING) return false
            check(persist(installing)) {
                "Unable to persist Wheel installation state before starting the task."
            }
            snapshot = installing
        }
        dispatch(installing)

        try {
            application.runtimeExecutor.execute { performInstall(uri) }
        } catch (failure: Exception) {
            Log.e(TAG, "Unable to schedule local Wheel installation.", failure)
            complete(
                WheelInstallSnapshot(
                    status = WheelInstallStatus.FAILED,
                    errorMessage = failure.message ?: failure.javaClass.simpleName,
                    errorStackTrace = failure.stackTraceToString()
                )
            )
        }
        return true
    }

    private fun performInstall(uri: Uri) {
        val temporaryDirectory = File(application.cacheDir, "wheel-import-${UUID.randomUUID()}")
        val result = runCatching {
            check(temporaryDirectory.mkdirs()) {
                "Unable to create wheel import directory: ${temporaryDirectory.absolutePath}"
            }

            val displayName = queryDisplayName(uri)
            require(
                displayName.endsWith(".whl", ignoreCase = true) &&
                    !displayName.contains('/') &&
                    !displayName.contains('\\')
            ) {
                "Selected file is not a valid .whl filename: $displayName"
            }

            val wheelFile = File(temporaryDirectory, displayName)
            val input = application.contentResolver.openInputStream(uri)
                ?: throw IllegalStateException("Unable to open selected wheel URI: $uri")
            input.use { source ->
                WheelArchiveCache.copy(
                    source,
                    wheelFile,
                    WheelArchiveCache.MAX_ARCHIVE_BYTES
                )
            }

            application.packageService.installWheel(wheelFile)
        }

        // 成功與失敗都清除暫存；清理失敗保留完整日誌，不覆蓋安裝結果。
        runCatching {
            if (temporaryDirectory.exists() && !temporaryDirectory.deleteRecursively()) {
                throw IllegalStateException(
                    "Unable to remove temporary wheel directory: ${temporaryDirectory.absolutePath}"
                )
            }
        }.onFailure { cleanupFailure ->
            Log.w(TAG, "Wheel import temporary-file cleanup failed.", cleanupFailure)
        }

        val completed = result.fold(
            onSuccess = { installResult ->
                WheelInstallSnapshot(
                    status = WheelInstallStatus.SUCCEEDED,
                    result = installResult
                )
            },
            onFailure = { failure ->
                Log.e(TAG, "Local wheel installation failed.", failure)
                WheelInstallSnapshot(
                    status = WheelInstallStatus.FAILED,
                    errorMessage = failure.message ?: failure.javaClass.simpleName,
                    errorStackTrace = failure.stackTraceToString()
                )
            }
        )
        complete(completed)
    }

    /** 進程遭回收後只清理明確屬於未完成 Wheel 任務的暫存目錄。 */
    private fun cleanupInterruptedTemporaryFiles() {
        val cacheDirectories = application.cacheDir.listFiles(java.io.FileFilter { file ->
            file.isDirectory && file.name.startsWith("wheel-import-")
        }).orEmpty()
        val runtimeHome = File(application.filesDir, "official-cpython")
        val stagingDirectories = runtimeHome.listFiles(java.io.FileFilter { file ->
            file.isDirectory && file.name.startsWith(".wheel-staging-")
        }).orEmpty()

        // 分別清理兩個獨立目錄來源，避免陣列合併造成 Kotlin 型別推斷歧義。
        cacheDirectories.forEach { directory ->
            if (!directory.deleteRecursively()) {
                Log.w(TAG, "Unable to remove interrupted Wheel cache directory: ${directory.absolutePath}")
            }
        }
        stagingDirectories.forEach { directory ->
            if (!directory.deleteRecursively()) {
                Log.w(TAG, "Unable to remove interrupted Wheel staging directory: ${directory.absolutePath}")
            }
        }
    }

    private fun queryDisplayName(uri: Uri): String {
        val projection = arrayOf(OpenableColumns.DISPLAY_NAME)
        val displayName = application.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
            val nameColumn = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (nameColumn >= 0 && cursor.moveToFirst()) cursor.getString(nameColumn) else null
        }
        return displayName?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("The selected document provider did not supply a filename.")
    }

    private fun complete(completed: WheelInstallSnapshot) {
        synchronized(lock) {
            // 若持久化失敗，當前程序仍可顯示真實結果；重啟時會保守地回報中斷。
            if (!persist(completed)) {
                Log.e(TAG, "Unable to persist completed Wheel installation state: ${completed.status}.")
            }
            snapshot = completed
        }
        dispatch(completed)
    }

    private fun restoreSnapshot(): WheelInstallSnapshot {
        return when (preferences.getString(KEY_STATUS, WheelInstallStatus.IDLE.name)) {
            WheelInstallStatus.INSTALLING.name -> WheelInstallSnapshot(
                status = WheelInstallStatus.INTERRUPTED,
                errorMessage = "The app process stopped before Wheel installation completed."
            )
            WheelInstallStatus.SUCCEEDED.name -> {
                val distribution = preferences.getString(KEY_DISTRIBUTION, null)
                val version = preferences.getString(KEY_VERSION, null)
                if (distribution != null && version != null) {
                    WheelInstallSnapshot(
                        status = WheelInstallStatus.SUCCEEDED,
                        result = WheelInstallResult(
                            distribution = distribution,
                            version = version,
                            installedFiles = preferences.getInt(KEY_INSTALLED_FILES, 0),
                            alreadyPresentFiles = preferences.getInt(KEY_PRESENT_FILES, 0)
                        )
                    )
                } else {
                    WheelInstallSnapshot(
                        status = WheelInstallStatus.INTERRUPTED,
                        errorMessage = "The previous Wheel installation result was incomplete."
                    )
                }
            }
            WheelInstallStatus.FAILED.name -> WheelInstallSnapshot(
                status = WheelInstallStatus.FAILED,
                errorMessage = preferences.getString(KEY_ERROR_MESSAGE, "Wheel installation failed."),
                errorStackTrace = preferences.getString(KEY_ERROR_STACK_TRACE, null)
            )
            WheelInstallStatus.INTERRUPTED.name -> WheelInstallSnapshot(
                status = WheelInstallStatus.INTERRUPTED,
                errorMessage = preferences.getString(
                    KEY_ERROR_MESSAGE,
                    "The previous Wheel installation was interrupted."
                )
            )
            else -> WheelInstallSnapshot(WheelInstallStatus.IDLE)
        }
    }

    private fun persist(value: WheelInstallSnapshot): Boolean {
        val editor = preferences.edit()
            .putString(KEY_STATUS, value.status.name)
            .remove(KEY_DISTRIBUTION)
            .remove(KEY_VERSION)
            .remove(KEY_INSTALLED_FILES)
            .remove(KEY_PRESENT_FILES)
            .remove(KEY_ERROR_MESSAGE)
            .remove(KEY_ERROR_STACK_TRACE)

        value.result?.let { result ->
            editor.putString(KEY_DISTRIBUTION, result.distribution)
                .putString(KEY_VERSION, result.version)
                .putInt(KEY_INSTALLED_FILES, result.installedFiles)
                .putInt(KEY_PRESENT_FILES, result.alreadyPresentFiles)
        }
        value.errorMessage?.let { editor.putString(KEY_ERROR_MESSAGE, it) }
        value.errorStackTrace?.let { editor.putString(KEY_ERROR_STACK_TRACE, it) }
        return editor.commit()
    }

    private fun dispatch(value: WheelInstallSnapshot) {
        mainHandler.post {
            val currentListeners = synchronized(lock) { listeners.toList() }
            currentListeners.forEach { listener -> listener(value) }
        }
    }

    companion object {
        internal const val PREFERENCES_NAME = "wheel_install_state"
        internal const val KEY_STATUS = "status"
        private const val KEY_DISTRIBUTION = "distribution"
        private const val KEY_VERSION = "version"
        private const val KEY_INSTALLED_FILES = "installed_files"
        private const val KEY_PRESENT_FILES = "already_present_files"
        private const val KEY_ERROR_MESSAGE = "error_message"
        private const val KEY_ERROR_STACK_TRACE = "error_stack_trace"
        private const val TAG = "CPythonWheelTask"
    }
}
