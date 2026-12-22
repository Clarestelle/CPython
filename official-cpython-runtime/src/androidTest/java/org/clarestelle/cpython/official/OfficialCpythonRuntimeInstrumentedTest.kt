package org.clarestelle.cpython.official

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.clarestelle.cpython.api.PythonExecutionRequest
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
    @Test
    fun initializesImportsNativeModulesCapturesOutputAndContinuesAfterPythonError() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val candidates = listOf(OfficialCpythonRuntime(context), OfficialCpythonRuntime(context))
        val runtimeHomes = listOf(
            File(context.filesDir, "official-cpython-instrumented-a"),
            File(context.filesDir, "official-cpython-instrumented-b")
        )
        val configs = runtimeHomes.map { home ->
            RuntimeConfig(
                runtimeHome = home.absolutePath,
                standardLibraryPath = File(home, "lib/python3.15").absolutePath,
                sitePackagesPath = File(home, "site-packages").absolutePath
            )
        }
        val ready = CountDownLatch(candidates.size)
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(candidates.size)

        try {
            val attempts = candidates.mapIndexed { index, candidate ->
                executor.submit<Result<OfficialCpythonRuntime>> {
                    ready.countDown()
                    check(start.await(10, TimeUnit.SECONDS)) {
                        "Timed out waiting to start concurrent CPython initialization."
                    }
                    runCatching {
                        candidate.initialize(configs[index])
                        candidate
                    }
                }
            }
            assertTrue("Both Runtime instances must reach the initialization barrier.", ready.await(10, TimeUnit.SECONDS))
            start.countDown()

            val results = attempts.map { it.get(90, TimeUnit.SECONDS) }
            val successfulRuntimes = results.mapNotNull { it.getOrNull() }
            val failures = results.mapNotNull { it.exceptionOrNull() }
            assertEquals("Only one process-wide CPython initialization may succeed.", 1, successfulRuntimes.size)
            assertEquals("The competing Runtime must be rejected.", 1, failures.size)
            assertTrue(
                "The competing Runtime must receive the process-wide initialization guard.",
                failures.single().message.orEmpty().contains("only be initialized once per Android process.")
            )

            val runtime = successfulRuntimes.single()
            val smoke = runtime.execute(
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

            val unicodeSource = runtime.execute(
                PythonExecutionRequest(
                    code = "label = '繁體中文🌸'; print('SOURCE_UNICODE:' + label)"
                )
            )
            assertEquals("Unicode source must compile and execute. stderr=${unicodeSource.standardError}", 0, unicodeSource.exitCode)
            assertTrue(
                unicodeSource.standardOutput,
                unicodeSource.standardOutput.contains("SOURCE_UNICODE:繁體中文🌸")
            )

            val expectedFailure = runtime.execute(
                PythonExecutionRequest("raise ValueError('EXPECTED_TRACEBACK')")
            )
            assertEquals(1, expectedFailure.exitCode)
            assertTrue(expectedFailure.standardError, expectedFailure.standardError.contains("ValueError: EXPECTED_TRACEBACK"))

            val afterFailure = runtime.execute(
                PythonExecutionRequest("print('AFTER_EXCEPTION_OK')")
            )
            assertEquals("Runtime should remain usable after a Python exception.", 0, afterFailure.exitCode)
            assertTrue(afterFailure.standardOutput, afterFailure.standardOutput.contains("AFTER_EXCEPTION_OK"))
        } finally {
            start.countDown()
            executor.shutdownNow()
            // 不論測試在哪個斷言失敗，都嘗試關閉已成功初始化的候選 Runtime。
            candidates.forEach { candidate ->
                runCatching { candidate.shutdown() }
            }
        }
    }
}
