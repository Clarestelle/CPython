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
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * App-scoped owner of the process-scoped Official CPython interpreter.
 *
 * Activity recreation must not create or finalize another interpreter.
 */
class CpythonApplication : Application() {
    internal val diagnosticsLogger: AppDiagnosticsLogger by lazy {
        AppDiagnosticsLogger(filesDir)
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

    override fun onCreate() {
        super.onCreate()
        // Application 啟動時先恢復診斷日誌，再讓各模組寫入同一個日誌入口。
        val logger = diagnosticsLogger
        val terminal = terminalSessionCoordinator
        logger.setSink(terminal::appendDiagnosticLog)
        try {
            logger.restoreExisting()?.let(terminal::restoreDiagnosticLog)
        } catch (failure: Exception) {
            Log.e(TAG, "Unable to restore persisted diagnostics.", failure)
            logger.record(
                org.clarestelle.cpython.api.RuntimeDiagnosticLevel.WARN,
                "diagnostics",
                "restore.failed",
                failure.message ?: failure.javaClass.name,
                failure
            )
        }
        logger.record(
            org.clarestelle.cpython.api.RuntimeDiagnosticLevel.INFO,
            "app",
            "process.started",
            "sdk=${android.os.Build.VERSION.SDK_INT}, supportedAbis=${android.os.Build.SUPPORTED_ABIS.joinToString()}"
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
        return RuntimeConfig(
            runtimeHome = home.absolutePath,
            standardLibraryPath = File(home, "lib/python3.15").absolutePath,
            sitePackagesPath = File(home, "site-packages").absolutePath
        )
    }

    companion object {
        private const val TAG = "CPythonApp"
    }
}
