package org.clarestelle.cpython.official

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.clarestelle.cpython.api.PythonExecutionRequest
import org.clarestelle.cpython.api.PythonHostCallbacks
import org.clarestelle.cpython.api.RuntimeConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 真正透過 Android Instrumentation 啟動官方 CPython，不以 JVM 假物件代替原生 Runtime。
 * 單一測試流程只初始化一次，符合 CPython process-scoped lifecycle 限制。
 */
@RunWith(AndroidJUnit4::class)
class OfficialCpythonRuntimeInstrumentedTest {
    companion object {
        private const val TAG = "OfficialCpythonRuntimeTest"
    }

    @Test
    fun initializesImportsNativeModulesCapturesOutputAndContinuesAfterPythonError() {
        Log.i(TAG, "stage=test-start")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val candidates = listOf(OfficialCpythonRuntime(context), OfficialCpythonRuntime(context))
        val runtimeHomes = listOf(
            File(context.filesDir, "official-cpython-instrumented-a"),
            File(context.filesDir, "official-cpython-instrumented-b")
        )
        val cancellationStarted = CountDownLatch(1)
        val configs = runtimeHomes.map { home ->
            RuntimeConfig(
                runtimeHome = home.absolutePath,
                standardLibraryPath = File(home, "lib/python3.15").absolutePath,
                sitePackagesPath = File(home, "site-packages").absolutePath,
                hostCallbacks = PythonHostCallbacks { method, payload ->
                    when (method) {
                        "echo" -> payload
                        "uppercase" -> payload.uppercase()
                        "fail" -> throw IllegalArgumentException("HOST_CALLBACK_EXPECTED_FAILURE")
                        "started" -> cancellationStarted.countDown().let { "started" }
                        else -> throw IllegalArgumentException("Unknown host callback: $method")
                    }
                }
            )
        }
        val ready = CountDownLatch(candidates.size)
        val start = CountDownLatch(1)
        val executors = candidates.map { Executors.newSingleThreadExecutor() }
        var initializedRuntime: OfficialCpythonRuntime? = null
        var interpreterExecutor: java.util.concurrent.ExecutorService? = null

        try {
            Log.i(TAG, "stage=initialization-barrier-wait")
            val attempts = candidates.mapIndexed { index, candidate ->
                executors[index].submit<Result<OfficialCpythonRuntime>> {
                    ready.countDown()
                    check(start.await(10, TimeUnit.SECONDS)) {
                        "Timed out waiting to start concurrent CPython initialization."
                    }
                    Log.i(TAG, "stage=initialize-start index=$index")
                    runCatching {
                        candidate.initialize(configs[index])
                        Log.i(TAG, "stage=initialize-complete index=$index")
                        candidate
                    }.onFailure { failure ->
                        Log.e(TAG, "stage=initialize-failed index=$index", failure)
                    }
                }
            }
            assertTrue("Both Runtime instances must reach the initialization barrier.", ready.await(10, TimeUnit.SECONDS))
            start.countDown()

            Log.i(TAG, "stage=initialization-barrier-released")
            val results = attempts.map { it.get(90, TimeUnit.SECONDS) }
            Log.i(TAG, "stage=initialization-results-collected")
            val successfulRuntimes = results.mapNotNull { it.getOrNull() }
            val failures = results.mapNotNull { it.exceptionOrNull() }
            val successfulIndex = results.indexOfFirst { it.isSuccess }
            if (successfulIndex >= 0) {
                initializedRuntime = successfulRuntimes.firstOrNull()
                interpreterExecutor = executors[successfulIndex]
            }
            assertEquals("Only one process-wide CPython initialization may succeed.", 1, successfulRuntimes.size)
            assertEquals("The competing Runtime must be rejected.", 1, failures.size)
            assertTrue(
                "The competing Runtime must receive the process-wide initialization guard.",
                failures.single().message.orEmpty().contains("only be initialized once per Android process.")
            )

            val runtime = successfulRuntimes.single()
            val ownerExecutor = executors[successfulIndex]
            fun executeOnInterpreter(request: PythonExecutionRequest): org.clarestelle.cpython.api.PythonExecutionResult =
                ownerExecutor.submit<org.clarestelle.cpython.api.PythonExecutionResult> { runtime.execute(request) }
                    .get(90, TimeUnit.SECONDS)

            Log.i(TAG, "stage=smoke-execution-start")
            val smoke = executeOnInterpreter(
                PythonExecutionRequest(
                    code = """
                        import hashlib
                        import json
                        import math
                        import sqlite3
                        import ssl
                        import sys
                        import zlib

                        database = sqlite3.connect(":memory:")
                        database.execute("CREATE TABLE smoke (value INTEGER)")
                        database.execute("INSERT INTO smoke VALUES (42)")
                        payload = zlib.decompress(zlib.compress(b"android-cpython"))
                        print("CPYTHON_RUNTIME_SMOKE_OK")
                        print("UNICODE_OUTPUT: 雪🌸")
                        print("NUL_OUTPUT:" + "A" + chr(0) + "B")
                        print(sys.version.split()[0])
                        print(json.dumps({
                            "sqrt": math.isqrt(81),
                            "sqlite": database.execute("SELECT value FROM smoke").fetchone()[0],
                            "sha256": hashlib.sha256(b"runtime").hexdigest()[:8],
                            "zlib": payload.decode(),
                            "ssl": ssl.OPENSSL_VERSION.split()[0]
                        }))
                    """.trimIndent()
                )
            )

            assertEquals("Python smoke execution must succeed. stderr=${smoke.standardError}", 0, smoke.exitCode)
            assertTrue(smoke.standardOutput, smoke.standardOutput.contains("CPYTHON_RUNTIME_SMOKE_OK"))
            assertTrue(smoke.standardOutput, smoke.standardOutput.contains("UNICODE_OUTPUT: 雪🌸"))
            assertTrue(smoke.standardOutput, smoke.standardOutput.contains("NUL_OUTPUT:A\u0000B"))
            assertTrue(smoke.standardOutput, smoke.standardOutput.contains("3.15.3"))
            assertTrue(smoke.standardOutput, smoke.standardOutput.contains("\"sqlite\": 42"))
            assertTrue(smoke.standardOutput, smoke.standardOutput.contains("\"zlib\": \"android-cpython\""))
            Log.i(TAG, "stage=smoke-execution-complete")

            Log.i(TAG, "stage=host-callbacks-start")
            val hostCallback = executeOnInterpreter(
                PythonExecutionRequest(
                    code = """
                        import _android
                        import threading

                        print("HOST_CALLBACK_ECHO:" + _android.call("echo", '{"message":"雪🌸"}'))
                        print("HOST_CALLBACK_UPPER:" + _android.call("uppercase", "hello"))
                        responses = []
                        worker = threading.Thread(
                            target=lambda: responses.append(_android.call("echo", "PYTHON_THREAD_OK"))
                        )
                        worker.start()
                        worker.join()
                        print("HOST_CALLBACK_THREAD:" + responses[0])
                        try:
                            _android.call("fail", "")
                        except RuntimeError as failure:
                            print("HOST_CALLBACK_EXCEPTION:" + str(failure))
                    """.trimIndent()
                )
            )
            assertEquals("Python-to-Kotlin callbacks must succeed. stderr=${hostCallback.standardError}", 0, hostCallback.exitCode)
            assertTrue(hostCallback.standardOutput, hostCallback.standardOutput.contains("""HOST_CALLBACK_ECHO:{"message":"雪🌸"}"""))
            assertTrue(hostCallback.standardOutput, hostCallback.standardOutput.contains("HOST_CALLBACK_UPPER:HELLO"))
            assertTrue(hostCallback.standardOutput, hostCallback.standardOutput.contains("HOST_CALLBACK_THREAD:PYTHON_THREAD_OK"))
            assertTrue(hostCallback.standardOutput, hostCallback.standardOutput.contains("HOST_CALLBACK_EXCEPTION:Android host callback failed: java.lang.IllegalArgumentException: HOST_CALLBACK_EXPECTED_FAILURE"))
            Log.i(TAG, "stage=host-callbacks-complete")

            // 兩個 Java 執行緒同時送出工作，驗證 process lock 保護 cwd 與 stdout/stderr。
            Log.i(TAG, "stage=parallel-execution-start")
            val parallelDirectories = listOf(
                File(context.cacheDir, "cpython-parallel-a"),
                File(context.cacheDir, "cpython-parallel-b")
            )
            parallelDirectories.forEach { directory ->
                check(directory.isDirectory || directory.mkdirs()) {
                    "Unable to create parallel execution directory: $directory"
                }
            }
            val executionReady = CountDownLatch(parallelDirectories.size)
            val executionStart = CountDownLatch(1)
            val parallelAttempts = parallelDirectories.mapIndexed { index, directory ->
                executors[index].submit<org.clarestelle.cpython.api.PythonExecutionResult> {
                    executionReady.countDown()
                    check(executionStart.await(10, TimeUnit.SECONDS)) {
                        "Timed out waiting to start concurrent Python execution."
                    }
                    runtime.execute(
                        PythonExecutionRequest(
                            code = "import os; print('PARALLEL_MARKER_$index'); print('PARALLEL_CWD:' + os.getcwd())",
                            workingDirectory = directory.absolutePath
                        )
                    )
                }
            }
            assertTrue(
                "Both Python executions must reach the concurrency barrier.",
                executionReady.await(10, TimeUnit.SECONDS)
            )
            executionStart.countDown()
            val parallelResults = parallelAttempts.map { it.get(90, TimeUnit.SECONDS) }
            parallelResults.forEachIndexed { index, result ->
                assertEquals("Concurrent Python execution $index failed: ${result.standardError}", 0, result.exitCode)
                assertTrue(result.standardOutput, result.standardOutput.contains("PARALLEL_MARKER_$index"))
                assertTrue(
                    result.standardOutput,
                    result.standardOutput.contains("PARALLEL_CWD:${parallelDirectories[index].canonicalPath}")
                )
                assertTrue(
                    "Execution $index must not capture the other execution's output: ${result.standardOutput}",
                    !result.standardOutput.contains("PARALLEL_MARKER_${1 - index}")
                )
            }

            Log.i(TAG, "stage=parallel-execution-complete")
            val unicodeSource = executeOnInterpreter(
                PythonExecutionRequest(
                    code = "label = '繁體中文🌸'; print('SOURCE_UNICODE:' + label)"
                )
            )
            assertEquals("Unicode source must compile and execute. stderr=${unicodeSource.standardError}", 0, unicodeSource.exitCode)
            assertTrue(
                unicodeSource.standardOutput,
                unicodeSource.standardOutput.contains("SOURCE_UNICODE:繁體中文🌸")
            )

            val expectedFailure = executeOnInterpreter(
                PythonExecutionRequest("raise ValueError('EXPECTED_TRACEBACK')")
            )
            assertEquals(1, expectedFailure.exitCode)
            assertTrue(expectedFailure.standardError, expectedFailure.standardError.contains("ValueError: EXPECTED_TRACEBACK"))

            // sys.exit() 只能結束這次執行，不能結束整個 Android 行程。
            val scriptExit = executeOnInterpreter(
                PythonExecutionRequest("import sys\\nprint('BEFORE_EXIT')\\nsys.exit(3)\\nprint('NEVER_PRINTED')")
            )
            assertEquals("sys.exit(3) must become exit code 3.", 3, scriptExit.exitCode)
            assertTrue(scriptExit.standardOutput, scriptExit.standardOutput.contains("BEFORE_EXIT"))
            assertTrue(scriptExit.standardOutput, !scriptExit.standardOutput.contains("NEVER_PRINTED"))
            val messageExit = executeOnInterpreter(PythonExecutionRequest("raise SystemExit('EXIT_MESSAGE')"))
            assertEquals(1, messageExit.exitCode)
            assertTrue(messageExit.standardError, messageExit.standardError.contains("EXIT_MESSAGE"))

            val afterSystemExit = executeOnInterpreter(
                PythonExecutionRequest("print('AFTER_SYSTEM_EXIT_OK')")
            )
            assertEquals("Runtime must remain usable after SystemExit.", 0, afterSystemExit.exitCode)
            assertTrue(afterSystemExit.standardOutput, afterSystemExit.standardOutput.contains("AFTER_SYSTEM_EXIT_OK"))

            val afterFailure = executeOnInterpreter(
                PythonExecutionRequest("print('AFTER_EXCEPTION_OK')")
            )
            assertEquals("Runtime should remain usable after a Python exception.", 0, afterFailure.exitCode)
            assertTrue(afterFailure.standardOutput, afterFailure.standardOutput.contains("AFTER_EXCEPTION_OK"))

            // Python 位元碼迴圈應能在外部 Java 執行緒提出取消後安全中斷。
            Log.i(TAG, "stage=cancellation-start")
            val cancellation = ownerExecutor.submit<org.clarestelle.cpython.api.PythonExecutionResult> {
                runtime.execute(
                    PythonExecutionRequest(
                        code = "import _android\n_android.call('started', '')\nwhile True:\n    pass"
                    )
                )
            }
            assertTrue(
                "Python must reach the cancellation checkpoint before cancellation is requested.",
                cancellationStarted.await(10, TimeUnit.SECONDS)
            )
            assertTrue("Native cancellation request must be accepted.", runtime.cancelExecution())
            Log.i(TAG, "stage=cancellation-request-accepted")
            val cancelled = cancellation.get(30, TimeUnit.SECONDS)
            assertTrue("Python execution must report cooperative cancellation.", cancelled.wasCancelled)
            assertEquals(130, cancelled.exitCode)
            Log.i(TAG, "stage=cancellation-complete")

            val afterCancellation = executeOnInterpreter(
                PythonExecutionRequest("print('AFTER_CANCELLATION_OK')")
            )
            assertEquals("Runtime must remain usable after cancellation.", 0, afterCancellation.exitCode)
            assertTrue(afterCancellation.standardOutput, afterCancellation.standardOutput.contains("AFTER_CANCELLATION_OK"))
            Log.i(TAG, "stage=test-assertions-complete")
        } finally {
            Log.i(TAG, "stage=cleanup-start")
            start.countDown()
            val activeRuntime = initializedRuntime
            val owner = interpreterExecutor
            if (activeRuntime != null && owner != null) {
                runCatching { owner.submit { activeRuntime.shutdown() }.get(30, TimeUnit.SECONDS) }
            }
            executors.forEach { it.shutdownNow() }
            // 競爭初始化失敗的 Runtime 不需要 shutdown；避免清理時再次等待 PROCESS_LOCK。
            Log.i(TAG, "stage=cleanup-complete")
        }
    }
}
