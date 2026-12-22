package org.clarestelle.cpython.chaquopy

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.clarestelle.cpython.api.PythonExecutionRequest
import org.clarestelle.cpython.api.RuntimeConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** 在 Android 裝置／模擬器上驗證真正的 Chaquopy Python 3.15 Runtime。 */
@RunWith(AndroidJUnit4::class)
class ChaquopyRuntimeInstrumentedTest {
    @Test
    fun startsExecutesImportsCapturesErrorsAndRestoresWorkingDirectory() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val runtimeHome = File(context.filesDir, "chaquopy-runtime-instrumented")
        val workingDirectory = File(runtimeHome, "work")
        assertTrue("Unable to create test working directory.", workingDirectory.mkdirs() || workingDirectory.isDirectory)

        val runtime = ChaquopyRuntime(context)
        try {
            runtime.initialize(
                RuntimeConfig(
                    runtimeHome = runtimeHome.absolutePath,
                    standardLibraryPath = File(runtimeHome, "stdlib-overlay").absolutePath,
                    sitePackagesPath = File(runtimeHome, "site-packages").absolutePath,
                    environment = mapOf("CPYTHON_ADAPTER_TEST" to "active")
                )
            )

            val smoke = runtime.execute(
                PythonExecutionRequest(
                    code = """
                        import hashlib
                        import json
                        import math
                        import os
                        import sqlite3
                        import ssl
                        import sys
                        import zlib

                        database = sqlite3.connect(":memory:")
                        database.execute("CREATE TABLE smoke (value INTEGER)")
                        database.execute("INSERT INTO smoke VALUES (42)")
                        with open("chaquopy-working-directory.txt", "w", encoding="utf-8") as output:
                            output.write("working-directory-ok")
                        payload = zlib.decompress(zlib.compress(b"chaquopy-android"))
                        print("CHAQUOPY_RUNTIME_SMOKE_OK")
                        print(f"{sys.version_info.major}.{sys.version_info.minor}")
                        print(json.dumps({
                            "sqrt": math.isqrt(81),
                            "sqlite": database.execute("SELECT value FROM smoke").fetchone()[0],
                            "sha256": hashlib.sha256(b"runtime").hexdigest()[:8],
                            "zlib": payload.decode(),
                            "ssl": ssl.OPENSSL_VERSION.split()[0],
                            "environment": os.environ["CPYTHON_ADAPTER_TEST"]
                        }))
                    """.trimIndent(),
                    sourceName = "chaquopy-smoke.py",
                    workingDirectory = workingDirectory.absolutePath
                )
            )

            assertEquals("Chaquopy smoke execution failed: ${smoke.standardError}", 0, smoke.exitCode)
            assertTrue(smoke.standardOutput, smoke.standardOutput.contains("CHAQUOPY_RUNTIME_SMOKE_OK"))
            assertTrue(smoke.standardOutput, smoke.standardOutput.contains("3.15"))
            assertTrue(smoke.standardOutput, smoke.standardOutput.contains("\"sqlite\": 42"))
            assertTrue(smoke.standardOutput, smoke.standardOutput.contains("\"environment\": \"active\""))
            assertEquals(
                "working-directory-ok",
                File(workingDirectory, "chaquopy-working-directory.txt").readText()
            )

            val expectedFailure = runtime.execute(
                PythonExecutionRequest("raise ValueError('EXPECTED_CHAQUOPY_TRACEBACK')")
            )
            assertEquals(1, expectedFailure.exitCode)
            assertTrue(
                expectedFailure.standardError,
                expectedFailure.standardError.contains("ValueError: EXPECTED_CHAQUOPY_TRACEBACK")
            )

            val afterFailure = runtime.execute(PythonExecutionRequest("print('CHAQUOPY_AFTER_EXCEPTION_OK')"))
            assertEquals(0, afterFailure.exitCode)
            assertTrue(afterFailure.standardOutput, afterFailure.standardOutput.contains("CHAQUOPY_AFTER_EXCEPTION_OK"))
        } finally {
            runtime.shutdown()
        }
    }
}
