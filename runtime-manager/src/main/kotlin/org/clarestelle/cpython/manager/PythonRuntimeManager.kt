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
class PythonRuntimeManager(factories: Iterable<PythonRuntimeFactory>) {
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
        var runtime: PythonRuntime? = null
        try {
            // 工廠建立也屬於啟動流程，失敗時必須更新管理器狀態。
            val createdRuntime = factory.create()
            runtime = createdRuntime
            require(createdRuntime.descriptor.target == target) {
                "Factory for $target created ${createdRuntime.descriptor.target}."
            }
            createdRuntime.initialize(config)
            activeRuntime = createdRuntime
            state = RuntimeManagerState.READY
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
        return try {
            runtime.execute(request).also { state = RuntimeManagerState.READY }
        } catch (failure: Exception) {
            state = RuntimeManagerState.FAILED
            lastFailure = failure.message ?: failure.javaClass.name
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
        return try {
            runtime.shutdown()
            activeRuntime = null
            state = RuntimeManagerState.STOPPED
            snapshot()
        } catch (failure: Exception) {
            // 保留 Runtime 參照，讓呼叫端能在修復暫時性錯誤後重試 shutdown。
            state = RuntimeManagerState.FAILED
            lastFailure = failure.message ?: failure.javaClass.name
            throw failure
        }
    }

    /** Sends cancellation without acquiring the manager monitor held by execute(). */
    fun cancelCurrentExecution(): Boolean {
        if (state != RuntimeManagerState.EXECUTING) return false
        val runtime = activeRuntime ?: return false
        return runtime.cancelExecution()
    }

    @Synchronized
    fun snapshot() = RuntimeManagerSnapshot(
        state = state,
        target = activeRuntime?.descriptor?.target,
        runtimeId = activeRuntime?.descriptor?.id,
        lastFailure = lastFailure
    )
}
