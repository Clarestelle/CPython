package org.clarestelle.cpython.packages

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class PyPiWheelSelectorTest {
    @Test
    fun selectsNewestVersionAndPrefersMostSpecificCompatibleAndroidWheel() = withTarget { target ->
        val project = project(
            releases = mapOf(
                "2.0.0" to listOf(
                    wheel("demo-2.0.0-cp314-cp314-android_21_arm64_v8a.whl")
                ),
                "1.9.0" to listOf(
                    wheel("demo-1.9.0-py3-none-any.whl"),
                    wheel("demo-1.9.0-cp315-cp315-android_21_arm64_v8a.whl")
                )
            )
        )

        val selected = PyPiWheelSelector(target).select(
            project,
            PythonRequirementParser.parse("demo>=1.0,<2.0")
        )

        assertEquals("demo-1.9.0-cp315-cp315-android_21_arm64_v8a.whl", selected.filename)
    }

    @Test
    fun strictAbiModeSkipsAbi3NativeWheelButKeepsPurePythonWheelEligible() = withTarget { target ->
        val project = project(
            releases = mapOf(
                "2.0.0" to listOf(wheel("demo-2.0.0-cp315-abi3-android_21_arm64_v8a.whl")),
                "1.0.0" to listOf(wheel("demo-1.0.0-cp315-cp315-android_21_arm64_v8a.whl"))
            )
        )

        val selected = PyPiWheelSelector(target, strictAbi = true).select(
            project,
            PythonRequirementParser.parse("demo")
        )

        assertEquals("demo-1.0.0-cp315-cp315-android_21_arm64_v8a.whl", selected.filename)
        val pureOnly = project(
            releases = mapOf("1.0.0" to listOf(wheel("demo-1.0.0-py3-none-any.whl")))
        )
        assertEquals(
            "demo-1.0.0-py3-none-any.whl",
            PyPiWheelSelector(target, strictAbi = true)
                .select(pureOnly, PythonRequirementParser.parse("demo")).filename
        )
    }

    @Test
    fun skipsYankedWheelsAndWheelsRequiringANewerPython() = withTarget { target ->
        val project = project(
            releases = mapOf(
                "3.0.0" to listOf(wheel("demo-3.0.0-py3-none-any.whl", yanked = true)),
                "2.0.0" to listOf(wheel("demo-2.0.0-py3-none-any.whl", requiresPython = ">=3.16")),
                "1.0.0" to listOf(wheel("demo-1.0.0-py3-none-any.whl"))
            )
        )

        val selected = PyPiWheelSelector(target).select(
            project,
            PythonRequirementParser.parse("demo")
        )

        assertEquals("demo-1.0.0-py3-none-any.whl", selected.filename)
    }

    @Test
    fun rejectsSourceOnlyAndWrongAbiReleasesWithExplicitReason() = withTarget { target ->
        val sourceOnly = project(
            releases = mapOf(
                "1.0.0" to listOf(
                    wheel("demo-1.0.0.tar.gz", packageType = "sdist")
                )
            )
        )
        val failure = assertFailsWith<IllegalArgumentException> {
            PyPiWheelSelector(target).select(sourceOnly, PythonRequirementParser.parse("demo"))
        }
        assertTrue(failure.message.orEmpty().contains("source distributions are not built"))

        val wrongAbi = project(
            releases = mapOf(
                "1.0.0" to listOf(wheel("demo-1.0.0-cp315-cp315-android_21_x86_64.whl"))
            )
        )
        assertFailsWith<IllegalArgumentException> {
            PyPiWheelSelector(target).select(wrongAbi, PythonRequirementParser.parse("demo"))
        }
    }

    @Test
    fun reportsUnsatisfiedVersionAndRejectsProjectMismatchAndDirectUrl() = withTarget { target ->
        val project = project(releases = mapOf("1.0.0" to listOf(wheel("demo-1.0.0-py3-none-any.whl"))))

        val versionFailure = assertFailsWith<IllegalArgumentException> {
            PyPiWheelSelector(target).select(project, PythonRequirementParser.parse("demo>=2.0"))
        }
        assertTrue(versionFailure.message.orEmpty().contains("satisfies version requirement"))

        assertFailsWith<IllegalArgumentException> {
            PyPiWheelSelector(target).select(
                project.copy(info = project.info.copy(name = "other")),
                PythonRequirementParser.parse("demo")
            )
        }
        assertFailsWith<IllegalArgumentException> {
            PyPiWheelSelector(target).select(
                project,
                PythonRequirementParser.parse("demo @ https://example.invalid/demo.whl")
            )
        }
    }

    private fun project(releases: Map<String, List<PyPiReleaseFile>>) = PyPiProjectMetadata(
        info = PyPiProjectInfo(
            name = "demo",
            version = releases.keys.maxByOrNull { PythonVersion.parse(it) } ?: "1.0.0",
            summary = null,
            requiresPython = null,
            requiresDist = emptyList(),
            projectUrls = emptyMap()
        ),
        latestFiles = emptyList(),
        releases = releases
    )

    private fun wheel(
        filename: String,
        packageType: String = "bdist_wheel",
        requiresPython: String? = null,
        yanked: Boolean = false
    ) = PyPiReleaseFile(
        filename = filename,
        packageType = packageType,
        pythonVersion = "py3",
        url = "https://files.pythonhosted.org/packages/$filename",
        sha256 = "a".repeat(64),
        size = 128L,
        requiresPython = requiresPython,
        yanked = yanked
    )

    private inline fun withTarget(block: (AndroidWheelTarget) -> Unit) {
        val home = Files.createTempDirectory("pypi-wheel-selector-").toFile()
        try {
            val target = AndroidWheelTarget(
                pythonVersion = "3.15.3",
                abi = "arm64-v8a",
                minAndroidApi = 35,
                runtimeHome = home,
                sitePackages = File(home, "site-packages")
            )
            block(target)
        } finally {
            home.deleteRecursively()
        }
    }
}
