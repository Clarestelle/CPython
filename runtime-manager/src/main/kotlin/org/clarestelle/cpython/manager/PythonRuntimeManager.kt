package org.clarestelle.cpython.manager

import org.clarestelle.cpython.api.*

enum class RuntimeManagerState { IDLE, STARTING, READY, EXECUTING, STOPPING, STOPPED, FAILED }

data class RuntimeManagerSnapshot(
    val state: RuntimeManagerState,
    val target: RuntimeTarget?,
    val runtimeId: String?,
    val lastFailure: String?
)

interface PythonRuntimeFactory {
    val target: RuntimeTarget
    fun create(): PythonRuntime
}

/** Coordinates lifecycle; native and vendor-specific behavior stays in each adapter. */
class PythonRuntimeManager(
    factories: Iterable<PythonRuntimeFactory>,
    private val diagnostics: RuntimeDiagnostics = NoOpRuntimeDiagnostics
) {
    private val factoriesByTarget: Map<RuntimeTarget, PythonRuntimeFactory>
    @Volatile private var activeRuntime: PythonRuntime? = null
    @Volatile private var state = RuntimeManagerState.IDLE
    private var lastFailure: String? = null

    init {
        val supplied = factories.toList()
        val indexed = supplied.associateBy { it.target }
        require(indexed.size == supplied.size) {
            "Only one factory may be registered for each runtime target."
        }
        factoriesByTarget = indexed
    }

    @Synchronized
    @Throws(Exception::class)
    fun start(target: RuntimeTarget, config: RuntimeConfig): RuntimeManagerSnapshot {
        check(activeRuntime == null) { "A runtime is already active; stop it before starting another." }
        val factory = factoriesByTarget[target]
            ?: throw IllegalArgumentException("No runtime factory registered for $target.")

        state = RuntimeManagerState.STARTING
        lastFailure = null
        record(RuntimeDiagnosticLevel.INFO, "runtime-manager", "start.requested", "target=$target")
        var runtime: PythonRuntime? = null
        try {
            // 工廠建立也屬於啟動流程，失敗時必須更新管理器狀態。
            val createdRuntime = factory.create()
            runtime = createdRuntime
            record(
                RuntimeDiagnosticLevel.INFO,
                "runtime-manager",
                "factory.created",
                "target=$target, runtimeId=${createdRuntime.descriptor.id}, python=${createdRuntime.descriptor.pythonVersion}, abi=${createdRuntime.descriptor.abi}"
            )
            require(createdRuntime.descriptor.target == target) {
                "Factory for $target created ${createdRuntime.descriptor.target}."
            }
            createdRuntime.initialize(config)
            activeRuntime = createdRuntime
            state = RuntimeManagerState.READY
            record(RuntimeDiagnosticLevel.INFO, "runtime-manager", "start.completed", "runtimeId=${createdRuntime.descriptor.id}")
            return snapshot()
        } catch (failure: Exception) {
            // 已建立 Runtime 才執行清理；保留原始錯誤及清理錯誤。
            try {
                runtime?.shutdown()
            } catch (cleanupFailure: Exception) {
                failure.addSuppressed(cleanupFailure)
            }
            state = RuntimeManagerState.FAILED
            lastFailure = failure.message ?: failure.javaClass.name
            record(RuntimeDiagnosticLevel.ERROR, "runtime-manager", "start.failed", lastFailure.orEmpty(), failure)
            throw failure
        }
    }

    @Synchronized
    @Throws(Exception::class)
    fun execute(request: PythonExecutionRequest): PythonExecutionResult {
        val runtime = activeRuntime ?: throw IllegalStateException("No Python runtime is active.")
        check(state == RuntimeManagerState.READY) {
            "Runtime is not ready for execution (state=$state)."
        }
        state = RuntimeManagerState.EXECUTING
        record(
            RuntimeDiagnosticLevel.INFO,
            "runtime-manager",
            "execution.started",
            "sourceName=${request.sourceName}, sourceChars=${request.code.length}, hasWorkingDirectory=${request.workingDirectory != null}"
        )
        return try {
            runtime.execute(request).also { result ->
                state = RuntimeManagerState.READY
                record(
                    if (result.exitCode == 0) RuntimeDiagnosticLevel.INFO else RuntimeDiagnosticLevel.WARN,
                    "runtime-manager",
                    "execution.completed",
                    "exitCode=${result.exitCode}, durationMs=${result.durationMillis}, stdoutChars=${result.standardOutput.length}, stderrChars=${result.standardError.length}, cancelled=${result.wasCancelled}"
                )
            }
        } catch (failure: Exception) {
            state = RuntimeManagerState.FAILED
            lastFailure = failure.message ?: failure.javaClass.name
            record(RuntimeDiagnosticLevel.ERROR, "runtime-manager", "execution.failed", lastFailure.orEmpty(), failure)
            throw failure
        }
    }

    @Synchronized
    @Throws(Exception::class)
    fun stop(): RuntimeManagerSnapshot {
        val runtime = activeRuntime
        if (runtime == null) {
            if (state == RuntimeManagerState.IDLE) state = RuntimeManagerState.STOPPED
            return snapshot()
        }
        state = RuntimeManagerState.STOPPING
        record(RuntimeDiagnosticLevel.INFO, "runtime-manager", "stop.requested", "runtimeId=${runtime.descriptor.id}")
        return try {
            runtime.shutdown()
            activeRuntime = null
            state = RuntimeManagerState.STOPPED
            record(RuntimeDiagnosticLevel.INFO, "runtime-manager", "stop.completed", "runtimeId=${runtime.descriptor.id}")
            snapshot()
        } catch (failure: Exception) {
            // 保留 Runtime 參照，讓呼叫端能在修復暫時性錯誤後重試 shutdown。
            state = RuntimeManagerState.FAILED
            lastFailure = failure.message ?: failure.javaClass.name
            record(RuntimeDiagnosticLevel.ERROR, "runtime-manager", "stop.failed", lastFailure.orEmpty(), failure)
            throw failure
        }
    }

    /** Sends cancellation without acquiring the manager monitor held by execute(). */
    fun cancelCurrentExecution(): Boolean {
        if (state != RuntimeManagerState.EXECUTING) return false
        val runtime = activeRuntime ?: return false
        return runtime.cancelExecution().also { accepted ->
            record(
                if (accepted) RuntimeDiagnosticLevel.INFO else RuntimeDiagnosticLevel.WARN,
                "runtime-manager",
                "execution.cancel_requested",
                "accepted=$accepted"
            )
        }
    }

    private fun record(
        level: RuntimeDiagnosticLevel,
        component: String,
        event: String,
        message: String,
        failure: Throwable? = null
    ) {
        // 診斷儲存故障不得改變 Runtime 的啟停或執行結果。
        try {
            diagnostics.record(level, component, event, message, failure)
        } catch (_: Exception) {
            // Logger contract is best-effort; the original runtime operation remains authoritative.
        }
    }

    @Synchronized
    fun snapshot() = RuntimeManagerSnapshot(
        state = state,
        target = activeRuntime?.descriptor?.target,
        runtimeId = activeRuntime?.descriptor?.id,
        lastFailure = lastFailure
    )
}
