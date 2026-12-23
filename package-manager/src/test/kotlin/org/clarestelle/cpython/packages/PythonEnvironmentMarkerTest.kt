package org.clarestelle.cpython.packages

import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PythonEnvironmentMarkerTest {
    private fun environment(vararg values: Pair<String, String>) =
        PythonMarkerEnvironment(values.toMap())

    @Test
    fun comparesPythonVersionsUsingPep440Ordering() {
        val target = environment("python_version" to "3.11", "python_full_version" to "3.11.0rc1")

        assertTrue(PythonEnvironmentMarker.evaluate("python_version >= '3.10'", target))
        assertTrue(PythonEnvironmentMarker.evaluate("python_full_version < '3.11'", target))
        assertFalse(PythonEnvironmentMarker.evaluate("python_full_version >= '3.11'", target))
    }

    @Test
    fun evaluatesBooleanPrecedenceAndParentheses() {
        val target = environment(
            "sys_platform" to "android",
            "python_version" to "3.11",
            "os_name" to "posix"
        )

        assertTrue(
            PythonEnvironmentMarker.evaluate(
                "sys_platform == 'android' or python_version < '3.10' and os_name == 'nt'",
                target
            )
        )
        assertFalse(
            PythonEnvironmentMarker.evaluate(
                "(sys_platform == 'android' or python_version < '3.10') and os_name == 'nt'",
                target
            )
        )
    }

    @Test
    fun supportsMembershipAndExtraEvaluation() {
        val target = environment(
            "sys_platform" to "linux",
            "extra" to "docs"
        )

        assertTrue(PythonEnvironmentMarker.evaluate("'linux' in sys_platform", target))
        assertTrue(PythonEnvironmentMarker.evaluate("extra == 'docs'", target))
        assertTrue(PythonEnvironmentMarker.evaluate("extra not in 'test,dev'", target))
        assertFalse(PythonEnvironmentMarker.evaluate("'win' in sys_platform", target))
    }

    @Test
    fun supportsVersionSpecifierOperatorsAndStringFallback() {
        val target = environment(
            "python_full_version" to "3.12.1",
            "platform_system" to "Android"
        )

        assertTrue(PythonEnvironmentMarker.evaluate("python_full_version ~= '3.12'", target))
        assertTrue(PythonEnvironmentMarker.evaluate("platform_system >= 'Android'", target))
        assertFalse(PythonEnvironmentMarker.evaluate("platform_system == 'android'", target))
        assertTrue(PythonEnvironmentMarker.evaluate("python_full_version === '3.12.1'", target))
    }

    @Test
    fun rejectsUnknownVariablesMissingValuesAndMalformedExpressions() {
        assertFailsWith<IllegalArgumentException> {
            PythonEnvironmentMarker.evaluate("unknown_platform == 'android'", environment())
        }
        assertFailsWith<IllegalArgumentException> {
            PythonEnvironmentMarker.evaluate("sys_platform == 'android'", environment())
        }
        assertFailsWith<IllegalArgumentException> {
            PythonEnvironmentMarker.evaluate("sys_platform == 'android' and", environment("sys_platform" to "android"))
        }
        assertFailsWith<IllegalArgumentException> {
            PythonEnvironmentMarker.evaluate("(sys_platform == 'android'", environment("sys_platform" to "android"))
        }
        assertFailsWith<IllegalArgumentException> {
            PythonEnvironmentMarker.evaluate("sys_platform === 'android' extra", environment("sys_platform" to "android"))
        }
        assertFailsWith<IllegalArgumentException> {
            PythonEnvironmentMarker.evaluate(" ", environment())
        }
    }

    @Test
    fun rejectsUnsupportedEnvironmentKeys() {
        assertFailsWith<IllegalArgumentException> {
            environment("unsupported" to "value")
        }
    }
}
