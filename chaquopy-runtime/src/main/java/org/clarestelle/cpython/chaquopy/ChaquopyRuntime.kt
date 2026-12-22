package org.clarestelle.cpython.chaquopy

import android.content.Context
import android.os.Build
import com.chaquo.python.PyObject
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import org.clarestelle.cpython.api.PythonExecutionRequest
import org.clarestelle.cpython.api.PythonExecutionResult
import org.clarestelle.cpython.api.PythonRuntime
import org.clarestelle.cpython.api.RuntimeCapability
import org.clarestelle.cpython.api.RuntimeConfig
import org.clarestelle.cpython.api.RuntimeDescriptor
import org.clarestelle.cpython.api.RuntimeTarget
import java.io.File

/**
 * Chaquopy 17.2 / Python 3.15 adapter.
 *
 * Chaquopy owns its interpreter and standard library. RuntimeConfig paths are
 * mapped to an app-private HOME and additional import directories; they do not
 * replace Chaquopy's bundled interpreter or standard library.
 *
 * Chaquopy has no interpreter shutdown API. shutdown() releases this adapter's
 * lifecycle handle only; the process-scoped interpreter remains available.
 */
class ChaquopyRuntime(context: Context) : PythonRuntime {
    private val appContext = context.applicationContext
    private var python: Python? = null
    private var executor: PyObject? = null
    private var initialized = false

    override val descriptor: RuntimeDescriptor
        get() {
            val abi = Build.SUPPORTED_ABIS.firstOrNull { it in SUPPORTED_ABIS } ?: "unknown"
            return RuntimeDescriptor(
                id = "chaquopy-3.15",
                target = RuntimeTarget.CHAQUOPY,
                pythonVersion = PYTHON_VERSION,
                abi = abi,
                architecture = abi,
                capabilities = setOf(RuntimeCapability.NATIVE_EXTENSIONS)
            )
        }

    @Synchronized
    override fun initialize(config: RuntimeConfig) {
        check(!initialized) { "Chaquopy Runtime Adapter is already initialized." }
        require(config.isolated) { "Chaquopy Runtime currently requires an isolated RuntimeConfig." }
        require(Build.SUPPORTED_ABIS.any { it in SUPPORTED_ABIS }) {
            "This Chaquopy build supports arm64-v8a and x86_64 only."
        }
        require(config.environment.keys.none { it in RESERVED_ENVIRONMENT_KEYS }) {
            "Chaquopy manages HOME, TMPDIR, PYTHONHOME and PYTHONPATH."
        }
        require(config.environment.all { (key, value) ->
            key.isNotBlank() && !key.contains('=') && !key.contains('\u0000') && !value.contains('\u0000')
        }) {
            "Runtime environment contains an invalid variable name or value."
        }

        val home = File(config.runtimeHome).canonicalFile
        val standardLibraryOverlay = File(config.standardLibraryPath).canonicalFile
        val sitePackages = File(config.sitePackagesPath).canonicalFile
        require(isInside(home, standardLibraryOverlay)) {
            "Standard-library overlay must be inside runtimeHome."
        }
        require(isInside(home, sitePackages)) {
            "Site-packages must be inside runtimeHome."
        }
        ensureDirectory(home)
        ensureDirectory(standardLibraryOverlay)
        ensureDirectory(sitePackages)

        val fingerprint = buildConfigFingerprint(
            home,
            standardLibraryOverlay,
            sitePackages,
            config.environment
        )

        synchronized(PROCESS_LOCK) {
            if (!Python.isStarted()) {
                Python.start(AndroidPlatform(appContext))
                processConfigFingerprint = fingerprint
            } else {
                check(Python.getPlatform() is AndroidPlatform) {
                    "Chaquopy was started with a non-Android platform before this adapter."
                }
                check(processConfigFingerprint == fingerprint) {
                    "The process-scoped Chaquopy interpreter is already bound to another or external configuration."
                }
            }

            val activePython = Python.getInstance()
            configurePython(activePython, home, standardLibraryOverlay, sitePackages, config)
            python = activePython
            executor = installExecutor(activePython)
            initialized = true
        }
    }

    @Synchronized
    override fun execute(request: PythonExecutionRequest): PythonExecutionResult {
        check(initialized) { "Chaquopy Runtime is not ready." }
        val activeExecutor = checkNotNull(executor) { "Chaquopy execution bridge is unavailable." }
        val workingDirectory = request.workingDirectory?.let { path ->
            File(path).canonicalFile.also { directory ->
                require(directory.isDirectory) {
                    "Python working directory does not exist or is not a directory: $directory"
                }
            }
        }

        val startedAt = System.nanoTime()
        val result = synchronized(PROCESS_LOCK) {
            activeExecutor.call(request.code, request.sourceName, workingDirectory?.absolutePath).asList()
        }
        check(result.size == 3) { "Chaquopy returned an invalid execution result." }
        return PythonExecutionResult(
            standardOutput = result[0].toString(),
            standardError = result[1].toString(),
            exitCode = result[2].toInt(),
            durationMillis = (System.nanoTime() - startedAt) / 1_000_000L
        )
    }

    @Synchronized
    override fun shutdown() {
        // Chaquopy 不提供停止解譯器的 API；只解除目前 Adapter 的使用狀態。
        initialized = false
        executor = null
        python = null
    }

    private fun configurePython(
        activePython: Python,
        home: File,
        standardLibraryOverlay: File,
        sitePackages: File,
        config: RuntimeConfig
    ) {
        // Chaquopy 的 getModule/get 回傳可空 PyObject，逐層驗證避免空值一路傳入 JNI。
        val osModule = requireNotNull(activePython.getModule("os")) {
            "Chaquopy could not load the os module."
        }
        val environmentObject = requireNotNull(osModule.get("environ")) {
            "Chaquopy os.environ is unavailable."
        }
        val environment = environmentObject.asMap()
        config.environment.forEach { (key, value) ->
            environment[PyObject.fromJava(key)] = PyObject.fromJava(value)
        }
        environment[PyObject.fromJava("HOME")] = PyObject.fromJava(home.absolutePath)
        environment[PyObject.fromJava("TMPDIR")] = PyObject.fromJava(appContext.cacheDir.absolutePath)

        val sysModule = requireNotNull(activePython.getModule("sys")) {
            "Chaquopy could not load the sys module."
        }
        val pythonPath = requireNotNull(sysModule.get("path")) {
            "Chaquopy sys.path is unavailable."
        }
        appendPathIfMissing(pythonPath, standardLibraryOverlay.absolutePath)
        appendPathIfMissing(pythonPath, sitePackages.absolutePath)
    }

    private fun installExecutor(activePython: Python): PyObject {
        val mainModule = requireNotNull(activePython.getModule("__main__")) {
            "Chaquopy __main__ module is unavailable."
        }
        val globals = requireNotNull(mainModule.get("__dict__")) {
            "Chaquopy __main__.__dict__ is unavailable."
        }
        val builtins = requireNotNull(activePython.getBuiltins()) {
            "Chaquopy builtins are unavailable."
        }
        builtins.callAttr("exec", EXECUTOR_SOURCE, globals, globals)
        return requireNotNull(mainModule.get(EXECUTOR_NAME)) {
            "Chaquopy execution bridge was not installed."
        }
    }

    private fun appendPathIfMissing(pathList: PyObject, path: String) {
        if (pathList.asList().none { it.toString() == path }) {
            pathList.callAttr("append", path)
        }
    }

    private fun ensureDirectory(directory: File) {
        if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) {
            throw IllegalStateException("Unable to create Chaquopy Runtime directory: $directory")
        }
        check(directory.isDirectory) {
            "Chaquopy Runtime path is not a directory: $directory"
        }
    }

    private fun isInside(parent: File, child: File): Boolean =
        child.path.startsWith(parent.path + File.separator)

    private fun buildConfigFingerprint(
        home: File,
        standardLibraryOverlay: File,
        sitePackages: File,
        environment: Map<String, String>
    ): String = buildString {
        append(home.path).append('|')
        append(standardLibraryOverlay.path).append('|')
        append(sitePackages.path)
        environment.toSortedMap().forEach { (key, value) ->
            append('|').append(key.length).append(':').append(key)
            append('=').append(value.length).append(':').append(value)
        }
    }

    companion object {
        private const val PYTHON_VERSION = "3.15"
        private const val EXECUTOR_NAME = "__cpython_chaquopy_execute_internal__"
        private val SUPPORTED_ABIS = setOf("arm64-v8a", "x86_64")
        private val RESERVED_ENVIRONMENT_KEYS = setOf(
            "HOME",
            "TMPDIR",
            "PYTHONHOME",
            "PYTHONPATH"
        )
        private val PROCESS_LOCK = Any()

        @Volatile
        private var processConfigFingerprint: String? = null

        private val EXECUTOR_SOURCE = """
            def __cpython_chaquopy_execute_internal__(source, source_name, working_directory):
                import contextlib
                import io
                import os
                import traceback

                stdout_capture = io.StringIO()
                stderr_capture = io.StringIO()
                exit_code = 0
                previous_cwd = None

                try:
                    previous_cwd = os.getcwd()
                    with contextlib.redirect_stdout(stdout_capture), contextlib.redirect_stderr(stderr_capture):
                        try:
                            if working_directory is not None:
                                os.chdir(working_directory)
                            namespace = globals()
                            namespace["__file__"] = source_name
                            exec(compile(source, source_name, "exec"), namespace, namespace)
                        except BaseException:
                            exit_code = 1
                            traceback.print_exc(file=stderr_capture)
                        finally:
                            if working_directory is not None and previous_cwd is not None:
                                try:
                                    os.chdir(previous_cwd)
                                except BaseException:
                                    exit_code = 1
                                    traceback.print_exc(file=stderr_capture)
                except BaseException:
                    exit_code = 1
                    traceback.print_exc(file=stderr_capture)

                return (stdout_capture.getvalue(), stderr_capture.getvalue(), exit_code)
        """.trimIndent()
    }
}
