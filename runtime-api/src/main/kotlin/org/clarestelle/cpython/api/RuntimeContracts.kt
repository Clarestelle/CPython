package org.clarestelle.cpython.api

enum class RuntimeTarget { OFFICIAL_CPYTHON, CHAQUOPY }

enum class RuntimeCapability {
    NATIVE_EXTENSIONS, PACKAGE_INSTALLATION, HOST_CALLBACKS, ASYNC_EXECUTION
}

/**
 * Synchronous calls from Python into the Android host.
 *
 * The callback runs on the calling CPython thread. Implementations must be thread-safe,
 * must not re-enter the same Runtime, and must not synchronously wait for work posted
 * to the Android main thread.
 */
fun interface PythonHostCallbacks {
    @Throws(Exception::class)
    fun invoke(method: String, payload: String): String
}

data class RuntimeDescriptor(
    val id: String,
    val target: RuntimeTarget,
    val pythonVersion: String,
    val abi: String,
    val architecture: String,
    val capabilities: Set<RuntimeCapability> = emptySet()
) {
    init {
        require(id.isNotBlank()) { "Runtime id must not be blank." }
        require(pythonVersion.isNotBlank()) { "Python version must not be blank." }
        require(abi.isNotBlank()) { "Runtime ABI must not be blank." }
        require(architecture.isNotBlank()) { "Runtime architecture must not be blank." }
    }
}

/** String paths keep this contract compatible with Android API levels below 26. */
data class RuntimeConfig(
    val runtimeHome: String,
    val standardLibraryPath: String,
    val sitePackagesPath: String,
    val environment: Map<String, String> = emptyMap(),
    val isolated: Boolean = true,
    val hostCallbacks: PythonHostCallbacks? = null,
    // CPython 啟動旗標；放在尾端以保留既有位置參數相容性。
    val pythonUtf8Mode: Boolean = true,
    val writeBytecode: Boolean = false
) {
    init {
        require(runtimeHome.isNotBlank()) { "Runtime home must not be blank." }
        require(standardLibraryPath.isNotBlank()) { "Standard library path must not be blank." }
        require(sitePackagesPath.isNotBlank()) { "Site-packages path must not be blank." }
        require(environment.keys.none(String::isBlank)) { "Environment variable names must not be blank." }
    }
}

data class PythonExecutionRequest(
    val code: String,
    val sourceName: String = "<embedded>",
    val workingDirectory: String? = null
) {
    init {
        require(code.isNotBlank()) { "Python source code must not be blank." }
        require(sourceName.isNotBlank()) { "Source name must not be blank." }
        require(workingDirectory == null || workingDirectory.isNotBlank()) {
            "Working directory must be null or non-blank."
        }
    }
}

data class PythonExecutionResult(
    val standardOutput: String,
    val standardError: String,
    val exitCode: Int,
    val durationMillis: Long,
    val wasCancelled: Boolean = false
) {
    init { require(durationMillis >= 0) { "Execution duration must not be negative." } }
}

interface PythonRuntime {
    val descriptor: RuntimeDescriptor
    @Throws(Exception::class) fun initialize(config: RuntimeConfig)
    @Throws(Exception::class) fun execute(request: PythonExecutionRequest): PythonExecutionResult
    /**
     * Requests cancellation of the active request without waiting for execute() to return.
     * True means the request was accepted, not that execution has already stopped.
     * Runtime implementations may only deliver cancellation at safe interpreter checkpoints;
     * a blocking native extension may delay it until that native call returns.
     */
    fun cancelExecution(): Boolean = false
    @Throws(Exception::class) fun shutdown()
}

class PythonRuntimeException(message: String, cause: Throwable? = null) : Exception(message, cause)


/** Structured, privacy-conscious diagnostics shared across runtime modules. */
enum class RuntimeDiagnosticLevel { DEBUG, INFO, WARN, ERROR }

interface RuntimeDiagnostics {
    /** Implementations must be thread-safe, bounded, and must never throw into runtime operations. */
    fun record(
        level: RuntimeDiagnosticLevel,
        component: String,
        event: String,
        message: String,
        failure: Throwable? = null
    )
}

object NoOpRuntimeDiagnostics : RuntimeDiagnostics {
    override fun record(
        level: RuntimeDiagnosticLevel,
        component: String,
        event: String,
        message: String,
        failure: Throwable?
    ) = Unit
}
