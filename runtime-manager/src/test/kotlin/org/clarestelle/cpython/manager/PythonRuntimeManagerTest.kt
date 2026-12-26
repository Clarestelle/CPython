package org.clarestelle.cpython.manager

import org.clarestelle.cpython.api.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class PythonRuntimeManagerTest {
    private val config = RuntimeConfig("/runtime", "/runtime/lib", "/runtime/site-packages")

    @Test fun managerStartsExecutesAndStopsRuntime() {
        val runtime = FakeRuntime(RuntimeTarget.OFFICIAL_CPYTHON)
        val manager = PythonRuntimeManager(listOf(FakeFactory(runtime)))
        assertEquals(RuntimeManagerState.READY, manager.start(RuntimeTarget.OFFICIAL_CPYTHON, config).state)
        assertEquals("ok", manager.execute(PythonExecutionRequest("print('ok')")).standardOutput)
        assertEquals(RuntimeManagerState.STOPPED, manager.stop().state)
        assertEquals(1, runtime.initializeCount)
        assertEquals(1, runtime.shutdownCount)
    }


    @Test fun managerRecordsRuntimeLifecycleAndExecutionDiagnostics() {
        val runtime = FakeRuntime(RuntimeTarget.OFFICIAL_CPYTHON)
        val diagnostics = RecordingDiagnostics()
        val manager = PythonRuntimeManager(listOf(FakeFactory(runtime)), diagnostics)

        manager.start(RuntimeTarget.OFFICIAL_CPYTHON, config)
        manager.execute(PythonExecutionRequest("print('private source')"))
        manager.stop()

        assertTrue(diagnostics.events.contains("runtime-manager.start.requested"))
        assertTrue(diagnostics.events.contains("runtime-manager.factory.created"))
        assertTrue(diagnostics.events.contains("runtime-manager.start.completed"))
        assertTrue(diagnostics.events.contains("runtime-manager.execution.started"))
        assertTrue(diagnostics.events.contains("runtime-manager.execution.completed"))
        assertTrue(diagnostics.events.contains("runtime-manager.stop.completed"))
        assertFalse(diagnostics.messages.any { it.contains("private source") })
    }

    @Test fun managerCanRequestCancellationWhileExecutionIsRunning() {
        val runtime = CancellableRuntime()
        val manager = PythonRuntimeManager(listOf(FakeFactory(runtime)))
        manager.start(RuntimeTarget.OFFICIAL_CPYTHON, config)
        val executor = Executors.newSingleThreadExecutor()
        try {
            val execution = executor.submit<PythonExecutionResult> {
                manager.execute(PythonExecutionRequest("while True: pass"))
            }
            assertTrue(runtime.started.await(10, TimeUnit.SECONDS), "Execution must enter the runtime before cancellation.")
            assertTrue(manager.cancelCurrentExecution(), "Cancellation must be accepted while execute holds the manager monitor.")
            val result = execution.get(10, TimeUnit.SECONDS)
            assertTrue(result.wasCancelled)
            assertEquals(130, result.exitCode)
            assertEquals(RuntimeManagerState.READY, manager.snapshot().state)
            assertFalse(manager.cancelCurrentExecution(), "A completed execution must not be cancellable.")
        } finally {
            executor.shutdownNow()
        }
    }

    @Test fun managerRefusesSecondActiveRuntime() {
        val runtime = FakeRuntime(RuntimeTarget.OFFICIAL_CPYTHON)
        val manager = PythonRuntimeManager(listOf(FakeFactory(runtime)))
        manager.start(RuntimeTarget.OFFICIAL_CPYTHON, config)
        assertFailsWith<IllegalStateException> {
            manager.start(RuntimeTarget.OFFICIAL_CPYTHON, config)
        }
    }

    @Test fun managerCanRetryShutdownAfterFailure() {
        val runtime = RetryableShutdownRuntime()
        val manager = PythonRuntimeManager(listOf(FakeFactory(runtime)))

        manager.start(RuntimeTarget.OFFICIAL_CPYTHON, config)
        val failure = assertFailsWith<IllegalStateException> { manager.stop() }

        assertEquals("temporary shutdown failure", failure.message)
        assertEquals(RuntimeManagerState.FAILED, manager.snapshot().state)
        assertEquals(runtime.descriptor.id, manager.snapshot().runtimeId)
        assertEquals(RuntimeManagerState.STOPPED, manager.stop().state)
        assertEquals(2, runtime.shutdownAttempts)
    }

    @Test fun managerRecordsFactoryCreationFailure() {
        val factory = object : PythonRuntimeFactory {
            override val target = RuntimeTarget.OFFICIAL_CPYTHON
            override fun create(): PythonRuntime {
                throw IllegalStateException("factory creation failed")
            }
        }
        val manager = PythonRuntimeManager(listOf(factory))
        val failure = assertFailsWith<IllegalStateException> {
            manager.start(RuntimeTarget.OFFICIAL_CPYTHON, config)
        }
        assertEquals("factory creation failed", failure.message)
        assertEquals(RuntimeManagerState.FAILED, manager.snapshot().state)
        assertEquals("factory creation failed", manager.snapshot().lastFailure)
    }

    @Test fun managerRejectsFactoryReturningWrongTarget() {
        val runtime = FakeRuntime(RuntimeTarget.CHAQUOPY)
        val factory = object : PythonRuntimeFactory {
            override val target = RuntimeTarget.OFFICIAL_CPYTHON
            override fun create(): PythonRuntime = runtime
        }
        val manager = PythonRuntimeManager(listOf(factory))
        assertFailsWith<IllegalArgumentException> {
            manager.start(RuntimeTarget.OFFICIAL_CPYTHON, config)
        }
        assertEquals(RuntimeManagerState.FAILED, manager.snapshot().state)
        assertEquals(1, runtime.shutdownCount)
    }

    private class RecordingDiagnostics : RuntimeDiagnostics {
        val events = mutableListOf<String>()
        val messages = mutableListOf<String>()

        override fun record(
            level: RuntimeDiagnosticLevel,
            component: String,
            event: String,
            message: String,
            failure: Throwable?
        ) {
            events += "$component.$event"
            messages += message
        }
    }

    private class CancellableRuntime : PythonRuntime {
        override val descriptor = RuntimeDescriptor(
            "cancellable", RuntimeTarget.OFFICIAL_CPYTHON, "3.15.3", "test-abi", "test-arch"
        )
        val started = CountDownLatch(1)
        private val cancelled = CountDownLatch(1)
        override fun initialize(config: RuntimeConfig) = Unit
        override fun execute(request: PythonExecutionRequest): PythonExecutionResult {
            started.countDown()
            check(cancelled.await(10, TimeUnit.SECONDS)) { "Cancellation was not delivered." }
            return PythonExecutionResult("", "KeyboardInterrupt", 130, 1, wasCancelled = true)
        }
        override fun cancelExecution(): Boolean {
            cancelled.countDown()
            return true
        }
        override fun shutdown() = Unit
    }

    private class RetryableShutdownRuntime : PythonRuntime {
        override val descriptor = RuntimeDescriptor(
            "retryable-shutdown", RuntimeTarget.OFFICIAL_CPYTHON, "3.15.3", "test-abi", "test-arch"
        )
        var shutdownAttempts = 0
        override fun initialize(config: RuntimeConfig) = Unit
        override fun execute(request: PythonExecutionRequest) = PythonExecutionResult("", "", 0, 0)
        override fun shutdown() {
            shutdownAttempts++
            if (shutdownAttempts == 1) throw IllegalStateException("temporary shutdown failure")
        }
    }

    private class FakeFactory(private val runtime: PythonRuntime) : PythonRuntimeFactory {
        override val target = runtime.descriptor.target
        override fun create(): PythonRuntime = runtime
    }

    private class FakeRuntime(target: RuntimeTarget) : PythonRuntime {
        override val descriptor = RuntimeDescriptor(
            "test-${target.name.lowercase()}", target, "3.15.3", "test-abi", "test-arch"
        )
        var initializeCount = 0
        var shutdownCount = 0
        override fun initialize(config: RuntimeConfig) { initializeCount++ }
        override fun execute(request: PythonExecutionRequest) = PythonExecutionResult("ok", "", 0, 1)
        override fun shutdown() { shutdownCount++ }
    }
}
