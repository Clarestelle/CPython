package org.clarestelle.cpython.packages

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class PythonDependencyResolverTest {
    private val target = PythonMarkerEnvironment(
        mapOf(
            "implementation_name" to "cpython",
            "implementation_version" to "3.15.3",
            "os_name" to "posix",
            "platform_machine" to "aarch64",
            "platform_python_implementation" to "CPython",
            "platform_release" to "6.1",
            "platform_system" to "Android",
            "platform_version" to "Android",
            "python_full_version" to "3.15.3",
            "python_version" to "3.15",
            "sys_platform" to "android",
            "extra" to ""
        )
    )

    @Test
    fun resolvesRecursiveDependenciesAndVersionConstraints() {
        val source = FakeMetadata(
            project(
                "demo",
                mapOf(
                    "2.0.0" to listOf("alpha", "beta"),
                    "1.5.0" to listOf("alpha", "beta")
                )
            ),
            project("alpha", mapOf("1.0.0" to listOf("shared>=1,<2"))),
            project("beta", mapOf("1.0.0" to listOf("shared>=1.5"))),
            project("shared", mapOf("2.0.0" to emptyList(), "1.8.0" to emptyList()))
        )

        val plan = PythonDependencyResolver(source, target).resolve("demo>=1")
        assertEquals(
            listOf("alpha", "beta", "demo", "shared"),
            plan.packages.map { it.name }
        )
        assertEquals("1.8.0", plan.packages.single { it.name == "shared" }.version)
    }

    @Test
    fun activatesOnlyRequestedExtrasAndMatchingPlatformMarkers() {
        val source = FakeMetadata(
            project(
                "demo",
                mapOf(
                    "1.0.0" to listOf(
                        "base>=1",
                        "feature-lib>=2; extra == 'feature'",
                        "windows-only; sys_platform == 'win32'"
                    )
                )
            ),
            project("base", mapOf("1.0.0" to emptyList())),
            project("feature-lib", mapOf("2.1.0" to emptyList())),
            project("windows-only", mapOf("1.0.0" to emptyList()))
        )

        val plan = PythonDependencyResolver(source, target).resolve("demo[feature]")
        assertEquals(
            listOf("base", "demo", "feature-lib"),
            plan.packages.map { it.name }
        )
        assertEquals(setOf("feature"), plan.packages.single { it.name == "demo" }.extras)
    }

    @Test
    fun skipsNewestCandidateWhenTargetHasNoCompatibleWheel() {
        val source = FakeMetadata(
            project(
                "demo",
                mapOf(
                    "2.0.0" to emptyList(),
                    "1.0.0" to emptyList()
                )
            )
        )

        val plan = PythonDependencyResolver(
            metadata = source,
            environment = target,
            candidateFilter = { release, _ -> release.info.version != "2.0.0" }
        ).resolve("demo")

        assertEquals("1.0.0", plan.packages.single().version)
    }

    @Test
    fun detectsUnsatisfiableVersionConstraints() {
        val source = FakeMetadata(
            project("demo", mapOf("1.0.0" to listOf("left", "right"))),
            project("left", mapOf("1.0.0" to listOf("shared<2"))),
            project("right", mapOf("1.0.0" to listOf("shared>=2"))),
            project("shared", mapOf("2.0.0" to emptyList(), "1.0.0" to emptyList()))
        )

        val failure = assertFailsWith<IllegalArgumentException> {
            PythonDependencyResolver(source, target).resolve("demo")
        }
        assertTrue(failure.message.orEmpty().contains("Unable to resolve"))
    }

    @Test
    fun terminatesOnCircularDependencies() {
        val source = FakeMetadata(
            project("demo", mapOf("1.0.0" to listOf("alpha"))),
            project("alpha", mapOf("1.0.0" to listOf("beta"))),
            project("beta", mapOf("1.0.0" to listOf("alpha")))
        )

        val plan = PythonDependencyResolver(source, target).resolve("demo")
        assertEquals(listOf("alpha", "beta", "demo"), plan.packages.map { it.name })
    }

    @Test
    fun rejectsDirectUrlAndUnsatisfiedRootMarker() {
        val source = FakeMetadata(project("demo", mapOf("1.0.0" to emptyList())))
        assertFailsWith<IllegalArgumentException> {
            PythonDependencyResolver(source, target).resolve("demo @ https://example.invalid/demo.whl")
        }
        assertFailsWith<IllegalArgumentException> {
            PythonDependencyResolver(source, target).resolve("demo; sys_platform == 'win32'")
        }
    }

    private fun project(
        name: String,
        releases: Map<String, List<String>>
    ): PyPiProjectMetadata {
        val releaseFiles = releases.mapValues { (version, _) ->
            listOf(
                PyPiReleaseFile(
                    filename = "$name-$version-py3-none-any.whl",
                    packageType = "bdist_wheel",
                    pythonVersion = "py3",
                    url = "https://files.pythonhosted.org/packages/$name-$version.whl",
                    sha256 = "a".repeat(64),
                    size = 128,
                    requiresPython = null,
                    yanked = false
                )
            )
        }
        val latest = releases.keys.maxByOrNull { PythonVersion.parse(it) } ?: "1.0.0"
        return PyPiProjectMetadata(
            info = PyPiProjectInfo(
                name = name,
                version = latest,
                summary = null,
                requiresPython = null,
                requiresDist = releases[latest].orEmpty(),
                projectUrls = emptyMap()
            ),
            latestFiles = releaseFiles[latest].orEmpty(),
            releases = releaseFiles
        ).let { metadata ->
            metadata.copy(
                releases = metadata.releases.mapValues { (version, _) ->
                    listOf(
                        PyPiReleaseFile(
                            filename = "$name-$version-py3-none-any.whl",
                            packageType = "bdist_wheel",
                            pythonVersion = "py3",
                            url = "https://files.pythonhosted.org/packages/$name-$version.whl",
                            sha256 = "a".repeat(64),
                            size = 128,
                            requiresPython = null,
                            yanked = false
                        )
                    )
                }
            )
        }
    }

    private class FakeMetadata(vararg projects: PyPiProjectMetadata) : PyPiMetadataSource {
        private val values = projects.associateBy { it.info.name.lowercase() }
        override fun getProject(projectName: String): PyPiProjectMetadata =
            values[projectName.lowercase()] ?: error("Missing test project: $projectName")

        override fun getRelease(projectName: String, version: String): PyPiProjectMetadata {
            val project = getProject(projectName)
            val requires = project.info.requiresDist
            return project.copy(
                info = project.info.copy(
                    version = version,
                    requiresDist = requirementsByVersion[projectName.lowercase()]?.get(version)
                        ?: requires
                ),
                latestFiles = project.releases[version].orEmpty()
            )
        }

        private val requirementsByVersion = projects.associate { project ->
            project.info.name.lowercase() to project.releases.keys.associateWith { project.info.requiresDist }
        }
    }
}
