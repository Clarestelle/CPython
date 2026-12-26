package org.clarestelle.cpython.packages

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PythonVersionSpecifiersTest {
    @Test
    fun ordersReleasePrePostDevAndLocalVersions() {
        val ordered = listOf(
            "1.0.dev1",
            "1.0a1",
            "1.0a2",
            "1.0b1",
            "1.0rc1",
            "1.0",
            "1.0+abc",
            "1.0.post1",
            "1.1"
        ).map(PythonVersion::parse)

        assertEquals(ordered.sorted(), ordered)
        assertEquals(PythonVersion.parse("1.0.0"), PythonVersion.parse("1.0"))
        assertEquals(0, PythonVersion.parse("1.0").compareTo(PythonVersion.parse("1.0.0")))
    }

    @Test
    fun supportsEpochsAndNormalizedPrereleaseAliases() {
        assertTrue(PythonVersion.parse("1!1.0") > PythonVersion.parse("9999.0"))
        assertEquals(PythonVersion.parse("2.0a1"), PythonVersion.parse("2.0-alpha-1"))
        assertEquals(PythonVersion.parse("2.0rc1"), PythonVersion.parse("2.0-c1"))
    }

    @Test
    fun normalizesOmittedDevelopmentReleaseNumberToZero() {
        val explicit = PythonVersion.parse("2026.12.22.232701.dev0")
        assertEquals(explicit, PythonVersion.parse("2026.12.22.232701.dev"))
        assertEquals(explicit, PythonVersion.parse("2026.12.22.232701dev"))
        assertEquals(explicit, PythonVersion.parse("2026.12.22.232701-dev"))
        assertTrue(PythonVersion.parse("2026.12.22.232701.dev1") > explicit)
        assertFailsWith<IllegalArgumentException> {
            PythonVersion.parse("2026.12.22.232701.devx")
        }
    }

    @Test
    fun evaluatesCombinedComparisonAndCompatibleReleaseClauses() {
        val specifier = PythonVersionSpecifiers.parse(">=1.4.2,<2.0,!=1.5.0")
        assertTrue(specifier.contains("1.4.2"))
        assertTrue(specifier.contains("1.9.9"))
        assertFalse(specifier.contains("1.5.0"))
        assertFalse(specifier.contains("2.0"))

        val compatible = PythonVersionSpecifiers.parse("~=1.4.5")
        assertTrue(compatible.contains("1.4.9"))
        assertFalse(compatible.contains("1.5.0"))
        assertFalse(PythonVersionSpecifiers.parse("~=1.4").contains("2.0"))
        assertTrue(PythonVersionSpecifiers.parse("~=1.4").contains("1.9"))
        val postRelease = PythonVersionSpecifiers.parse("~=1.4.5.post1")
        assertTrue(postRelease.contains("1.4.9"))
        assertFalse(postRelease.contains("1.5.0"))
        assertTrue(PythonVersionSpecifiers.parse("~=1!1.4").contains("1!1.9"))
        assertFalse(PythonVersionSpecifiers.parse("~=1!1.4").contains("2!0.0"))
    }

    @Test
    fun supportsWildcardAndArbitraryEqualitySpecifiers() {
        assertTrue(PythonVersionSpecifiers.parse("==2.4.*").contains("2.4.9"))
        assertFalse(PythonVersionSpecifiers.parse("==2.4.*").contains("2.5.0"))
        assertTrue(PythonVersionSpecifiers.parse("!=2.4.*").contains("2.5.0"))
        assertFalse(PythonVersionSpecifiers.parse("!=2.4.*").contains("2.4.1"))
        assertTrue(PythonVersionSpecifiers.parse("===vendor-build").contains("vendor-build"))
        assertFalse(PythonVersionSpecifiers.parse("===vendor-build").contains("Vendor-Build"))
    }

    @Test
    fun rejectsMalformedVersionsAndUnsupportedWildcardOperators() {
        assertFailsWith<IllegalArgumentException> { PythonVersion.parse("not a version") }
        assertFailsWith<IllegalArgumentException> { PythonVersionSpecifiers.parse(">1.*") }
        assertFailsWith<IllegalArgumentException> { PythonVersionSpecifiers.parse("~=1") }
        assertFailsWith<IllegalArgumentException> { PythonVersionSpecifiers.parse(">=1.0,,<2.0") }
    }
}
