package org.clarestelle.cpython.packages

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class PythonRequirementParserTest {
    @Test
    fun parsesNameExtrasAndCombinedVersionSpecifiers() {
        val requirement = PythonRequirementParser.parse("Requests[security,socks] (>=2.28, <3.0, !=2.29.0)")

        assertEquals("Requests", requirement.name)
        assertEquals("requests", requirement.normalizedName)
        assertEquals(setOf("security", "socks"), requirement.extras)
        assertEquals(">=2.28, <3.0, !=2.29.0", requirement.versionSpecifier)
        assertNull(requirement.directUrl)
        assertNull(requirement.marker)
    }

    @Test
    fun normalizesDistributionAndExtraNames() {
        val requirement = PythonRequirementParser.parse("zope.interface[PDF_Render] >= 1.0")

        assertEquals("zope-interface", requirement.normalizedName)
        assertEquals(setOf("pdf-render"), requirement.extras)
        assertEquals(">= 1.0", requirement.versionSpecifier)
    }

    @Test
    fun preservesEnvironmentMarkerForLaterEvaluation() {
        val requirement = PythonRequirementParser.parse(
            "importlib-metadata; python_version < \"3.10\" and (sys_platform == 'win32' or extra == 'docs')"
        )

        assertEquals("importlib-metadata", requirement.normalizedName)
        assertEquals("python_version < \"3.10\" and (sys_platform == 'win32' or extra == 'docs')", requirement.marker)
        assertNull(requirement.versionSpecifier)
    }

    @Test
    fun parsesDirectUrlsAndMarkers() {
        val requirement = PythonRequirementParser.parse(
            "demo_pkg[fast] @ git+https://github.com/example/demo.git@main ; python_version >= '3.11'"
        )

        assertEquals("demo-pkg", requirement.normalizedName)
        assertEquals(setOf("fast"), requirement.extras)
        assertEquals("git+https://github.com/example/demo.git@main", requirement.directUrl)
        assertEquals("python_version >= '3.11'", requirement.marker)
        assertNull(requirement.versionSpecifier)
    }

    @Test
    fun acceptsBareProjectNameAndUnparenthesizedSpecifier() {
        assertNull(PythonRequirementParser.parse("idna").versionSpecifier)
        assertEquals("~=1.4.5", PythonRequirementParser.parse("idna~=1.4.5").versionSpecifier)
    }

    @Test
    fun rejectsMalformedRequirementDeclarations() {
        listOf(
            "",
            " bad name ",
            "demo[]",
            "demo[extra,,other]",
            "demo[extra,EXTRA]",
            "demo(>=1.0",
            "demo( )",
            "demo @",
            "demo @ relative/path",
            "demo; ",
            "demo; python_version == '3.11"
        ).forEach { invalid ->
            assertFailsWith<IllegalArgumentException>(invalid) {
                PythonRequirementParser.parse(invalid)
            }
        }
    }
}
