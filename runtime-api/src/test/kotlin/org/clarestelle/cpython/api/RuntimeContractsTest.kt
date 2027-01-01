package org.clarestelle.cpython.api

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class RuntimeContractsTest {
    @Test fun descriptorRejectsBlankIdentityFields() {
        assertFailsWith<IllegalArgumentException> {
            RuntimeDescriptor(" ", RuntimeTarget.OFFICIAL_CPYTHON, "3.15.3", "cp315", "arm64-v8a")
        }
    }

    @Test fun configDefaultsToIsolatedEnvironment() {
        val config = RuntimeConfig("/runtime", "/runtime/lib", "/runtime/site-packages")
        assertEquals(true, config.isolated)
        assertEquals(emptyMap(), config.environment)
        assertEquals(true, config.pythonUtf8Mode)
        assertEquals(false, config.writeBytecode)
    }

    @Test fun configPreservesExplicitInterpreterFlags() {
        val config = RuntimeConfig(
            "/runtime",
            "/runtime/lib",
            "/runtime/site-packages",
            pythonUtf8Mode = false,
            writeBytecode = true
        )
        assertEquals(false, config.pythonUtf8Mode)
        assertEquals(true, config.writeBytecode)
    }

    @Test fun requestRejectsBlankSource() {
        assertFailsWith<IllegalArgumentException> { PythonExecutionRequest("  ") }
    }

    @Test fun resultRejectsNegativeDuration() {
        assertFailsWith<IllegalArgumentException> { PythonExecutionResult("", "", 0, -1) }
    }
}
