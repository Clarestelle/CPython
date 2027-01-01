package org.clarestelle.cpython

import android.app.Application
import android.util.Log
import org.clarestelle.cpython.api.PythonExecutionRequest
import org.clarestelle.cpython.api.PythonExecutionResult
import org.clarestelle.cpython.api.RuntimeConfig
import org.clarestelle.cpython.api.RuntimeTarget
import org.clarestelle.cpython.manager.PythonRuntimeFactory
import org.clarestelle.cpython.manager.PythonRuntimeManager
import org.clarestelle.cpython.manager.RuntimeManagerSnapshot
import org.clarestelle.cpython.manager.RuntimeManagerState
import org.clarestelle.cpython.official.OfficialCpythonRuntime
import org.clarestelle.cpython.ui.CpythonDesignTokens as T
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * App-scoped owner of the process-scoped Official CPython interpreter.
 *
 * Activity recreation must not create or finalize another interpreter.
 */
class CpythonApplication : Application() {
    private val diagnosticsStorageRoot: File by lazy {
        // 優先寫入使用者可直接存取的共用內部儲存空間；權限不可用時退回 App 私有目錄。
        runCatching { SharedPythonWorkspace(this).ensureDirectory() }
            .onFailure { failure ->
                Log.w(TAG, "Shared storage unavailable; diagnostics will use app-private storage.", failure)
            }
            .getOrElse { filesDir }
    }

    internal val diagnosticsLogger: AppDiagnosticsLogger by lazy {
        AppDiagnosticsLogger(diagnosticsStorageRoot)
    }

    private val runtimeManager: PythonRuntimeManager by lazy {
        PythonRuntimeManager(
            listOf(
                object : PythonRuntimeFactory {
                    override val target = RuntimeTarget.OFFICIAL_CPYTHON
                    override fun create() = OfficialCpythonRuntime(this@CpythonApplication)
                }
            ),
            diagnosticsLogger
        )
    }

    /** Serializes initialization and script execution away from the Android UI thread. */
    val runtimeExecutor: ExecutorService by lazy {
        Executors.newSingleThreadExecutor { task ->
            Thread(task, "cpython-runtime-worker").apply { isDaemon = true }
        }
    }

    /** App-layer bridge to the independently testable Android wheel installer. */
    val packageService: CpythonPackageService by lazy {
        CpythonPackageService(this, createRuntimeConfig())
    }

    /** Keeps local Wheel installation alive across Activity recreation. */
    internal val wheelInstallCoordinator: WheelInstallCoordinator by lazy {
        WheelInstallCoordinator(this)
    }

    /** App-scoped PTY owner; changing Activities does not terminate the interactive Shell. */
    internal val terminalSessionCoordinator: TerminalSessionCoordinator by lazy {
        TerminalSessionCoordinator(diagnosticsLogger)
    }

    // Python 執行狀態由 Application 持有，避免 Activity 重建後重複啟動工作。
    private val pythonExecutionLock = Any()
    private val pythonExecutionListeners = LinkedHashSet<(Boolean) -> Unit>()
    @Volatile private var pythonExecutionActive = false

    internal fun beginPythonExecution(): Boolean = synchronized(pythonExecutionLock) {
        if (pythonExecutionActive) return@synchronized false
        pythonExecutionActive = true
        notifyPythonExecutionListeners(true)
        true
    }

    internal fun finishPythonExecution() = synchronized(pythonExecutionLock) {
        if (!pythonExecutionActive) return@synchronized
        pythonExecutionActive = false
        notifyPythonExecutionListeners(false)
    }

    internal fun isPythonExecutionActive(): Boolean = pythonExecutionActive

    /** 訂閱時立即回傳目前狀態；callback 應只排入 UI thread，不執行耗時工作。 */
    internal fun observePythonExecution(listener: (Boolean) -> Unit): AutoCloseable {
        synchronized(pythonExecutionLock) {
            pythonExecutionListeners.add(listener)
            runCatching { listener(pythonExecutionActive) }
                .onFailure { failure -> Log.e(TAG, "Python execution observer failed.", failure) }
        }
        return AutoCloseable {
            synchronized(pythonExecutionLock) {
                pythonExecutionListeners.remove(listener)
            }
        }
    }

    private fun notifyPythonExecutionListeners(active: Boolean) {
        pythonExecutionListeners.toList().forEach { listener ->
            runCatching { listener(active) }
                .onFailure { failure -> Log.e(TAG, "Python execution observer failed.", failure) }
        }
    }

    override fun onCreate() {
        super.onCreate()
        // Application 啟動時建立新日誌工作階段；舊檔已在 logger 初始化時截斷。
        val logger = diagnosticsLogger
        val terminal = terminalSessionCoordinator
        logger.setSink(terminal::appendDiagnosticLog)
        logger.record(
            org.clarestelle.cpython.api.RuntimeDiagnosticLevel.INFO,
            "app",
            "diagnostics.storage.ready",
            "path=${File(diagnosticsStorageRoot, "diagnostics/app-diagnostics.log").absolutePath}"
        )
        logger.record(
            org.clarestelle.cpython.api.RuntimeDiagnosticLevel.INFO,
            "app",
            "process.started",
            "versionCode=${BuildConfig.VERSION_CODE}, sdk=${android.os.Build.VERSION.SDK_INT}, supportedAbis=${android.os.Build.SUPPORTED_ABIS.joinToString()}"
        )
    }

    /** 清空操作同步清除持久化診斷與 UI 鏡像，避免下次啟動復活。 */
    fun clearDiagnosticsLog() {
        diagnosticsLogger.clear()
        terminalSessionCoordinator.clearLog()
    }

    @Synchronized
    fun ensureRuntime(): RuntimeManagerSnapshot {
        val current = runtimeManager.snapshot()
        if (current.state == RuntimeManagerState.READY) return current
        check(current.state == RuntimeManagerState.IDLE) {
            "Official CPython cannot be started from Runtime Manager state ${current.state}: ${current.lastFailure.orEmpty()}"
        }

        Log.i(TAG, "Starting Official CPython 3.15.3.")
        return try {
            runtimeManager.start(RuntimeTarget.OFFICIAL_CPYTHON, createRuntimeConfig()).also { snapshot ->
                Log.i(TAG, "Official CPython ready: id=${snapshot.runtimeId}, state=${snapshot.state}.")
            }
        } catch (failure: Exception) {
            Log.e(TAG, "Official CPython initialization failed.", failure)
            throw failure
        }
    }

    fun executePython(source: String, workingDirectory: String? = null): PythonExecutionResult {
        require(source.isNotBlank()) { "Python source code must not be blank." }
        val verifiedWorkingDirectory = workingDirectory?.let { path ->
            val directory = File(path).canonicalFile
            check(directory.isDirectory && directory.canRead() && directory.canWrite()) {
                "Python working directory is missing or not readable/writable: ${directory.absolutePath}"
            }
            directory.absolutePath
        }
        val result = runtimeManager.execute(
            PythonExecutionRequest(
                code = source,
                sourceName = "<android-editor>",
                workingDirectory = verifiedWorkingDirectory
            )
        )
        Log.i(
            TAG,
            "Python execution completed: exitCode=${result.exitCode}, durationMs=${result.durationMillis}, stdoutChars=${result.standardOutput.length}, stderrChars=${result.standardError.length}."
        )
        if (result.exitCode != 0) {
            Log.w(TAG, "Python execution returned a non-zero exit code: ${result.exitCode}.")
        }
        return result
    }

    fun cancelPythonExecution(): Boolean {
        val accepted = runtimeManager.cancelCurrentExecution()
        Log.i(TAG, "Python cancellation request accepted=$accepted.")
        return accepted
    }

    private fun createRuntimeConfig(): RuntimeConfig {
        val home = File(filesDir, "official-cpython")
        // 與 Settings 使用相同的 SharedPreferences 與預設值。
        val preferences = getSharedPreferences(T.EDITOR_PREFERENCES, MODE_PRIVATE)
        return RuntimeConfig(
            runtimeHome = home.absolutePath,
            standardLibraryPath = File(home, "lib/python3.15").absolutePath,
            sitePackagesPath = File(home, "site-packages").absolutePath,
            pythonUtf8Mode = preferences.getBoolean(T.ENV_PYTHON_UTF8, true),
            writeBytecode = !preferences.getBoolean(T.ENV_DONT_WRITE_BYTECODE, true)
        )
    }

    companion object {
        private const val TAG = "CPythonApp"
    }
}
