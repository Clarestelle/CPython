package org.clarestelle.cpython

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.clarestelle.cpython.manager.RuntimeManagerState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Verifies the App-owned Runtime Manager reaches the real embedded CPython interpreter. */
@RunWith(AndroidJUnit4::class)
class CpythonApplicationInstrumentedTest {
    @Test
    fun applicationStartsOfficialCpythonAndExecutesPythonSource() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val application = context.applicationContext as CpythonApplication

        val started = application.ensureRuntime()
        assertEquals(RuntimeManagerState.READY, started.state)
        assertEquals("official-cpython-3.15.3", started.runtimeId)

        val result = application.executePython(
            """
                import sys
                print("CPYTHON_APP_EXECUTION_OK")
                print(sys.version.split()[0])
            """.trimIndent()
        )

        assertEquals("Python execution failed: ${result.standardError}", 0, result.exitCode)
        assertTrue(result.standardOutput, result.standardOutput.contains("CPYTHON_APP_EXECUTION_OK"))
        assertTrue(result.standardOutput, result.standardOutput.contains("3.15.3"))

        val expectedFailure = application.executePython(
            "raise ValueError('CPYTHON_APP_EXPECTED_ERROR')"
        )
        assertEquals(1, expectedFailure.exitCode)
        assertTrue(
            expectedFailure.standardError,
            expectedFailure.standardError.contains("ValueError: CPYTHON_APP_EXPECTED_ERROR")
        )

        val afterFailure = application.executePython("print('CPYTHON_APP_RECOVERY_OK')")
        assertEquals("Runtime must remain usable after a Python exception.", 0, afterFailure.exitCode)
        assertTrue(afterFailure.standardOutput, afterFailure.standardOutput.contains("CPYTHON_APP_RECOVERY_OK"))
    }
}
