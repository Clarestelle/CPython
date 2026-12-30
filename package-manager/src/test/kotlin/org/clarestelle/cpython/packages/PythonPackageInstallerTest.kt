package org.clarestelle.cpython.packages

import java.io.ByteArrayInputStream
import java.io.File
import java.net.URL
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import org.junit.jupiter.api.io.TempDir

class PythonPackageInstallerTest {
    @TempDir
    lateinit var temporaryDirectory: File

    private val environment = PythonMarkerEnvironment(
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
    fun downloadsEveryWheelBeforeInstallingAnyPackage() {
        val payload = "verified-wheel".toByteArray()
        val installOrder = mutableListOf<String>()
        val installer = PythonPackageInstaller(
            metadata = FakeMetadata(),
            target = target(),
            cacheRoot = temporaryDirectory,
            downloader = downloader(payload),
            installWheel = { wheel ->
                assertEquals(2, wheel.parentFile?.listFiles()?.count { it.extension == "whl" })
                installOrder += wheel.name
                WheelInstallResult(wheel.name, "1.0.0", 1, 0)
            }
        )

        val result = installer.install("demo", environment)

        assertEquals(2, result.installedPackages.size)
        assertEquals(listOf("demo", "dep"), installOrder.map { it.substringBefore('-') })
        assertTrue(temporaryDirectory.listFiles().orEmpty().none { it.name.startsWith("pypi-install-") })
    }

    @Test
    fun downloadFailureDoesNotInstallAnyPackage() {
        val payload = "verified-wheel".toByteArray()
        var requests = 0
        var installs = 0
        val transport = PyPiDownloadTransport { url, _, _ ->
            requests++
            if (requests == 2) {
                PyPiDownloadResponse(503, url, null, "temporary service failure")
            } else {
                PyPiDownloadResponse(200, url, ByteArrayInputStream(payload), null)
            }
        }
        val installer = PythonPackageInstaller(
            metadata = FakeMetadata(),
            target = target(),
            cacheRoot = temporaryDirectory,
            downloader = PyPiWheelDownloader(transport),
            installWheel = {
                installs++
                WheelInstallResult(it.name, "1.0.0", 1, 0)
            }
        )

        val failure = assertFailsWith<PythonPackageInstallException> {
            installer.install("demo", environment)
        }

        assertEquals(PythonPackageInstallPhase.DOWNLOAD, failure.phase)
        assertTrue(failure.installedPackages.isEmpty())
        assertEquals(0, installs)
        assertTrue(failure.message.orEmpty().contains("HTTP 503"))
        assertTrue(
            temporaryDirectory.listFiles().orEmpty().none { it.name.startsWith("pypi-install-") },
            "A failed download must remove its isolated transaction directory."
        )
    }

    @Test
    fun installFailureReportsPackagesAlreadyInstalled() {
        val payload = "verified-wheel".toByteArray()
        var installs = 0
        val installer = PythonPackageInstaller(
            metadata = FakeMetadata(),
            target = target(),
            cacheRoot = temporaryDirectory,
            downloader = downloader(payload),
            installWheel = { wheel ->
                installs++
                if (installs == 2) throw IllegalStateException("installer rejected package")
                WheelInstallResult(wheel.name, "1.0.0", 1, 0)
            }
        )

        val failure = assertFailsWith<PythonPackageInstallException> {
            installer.install("demo", environment)
        }

        assertEquals(PythonPackageInstallPhase.INSTALL, failure.phase)
        assertEquals(1, failure.installedPackages.size)
        assertEquals("dep", failure.failedPackage)
        assertTrue(
            temporaryDirectory.listFiles().orEmpty().none { it.name.startsWith("pypi-install-") },
            "A failed install must remove its isolated transaction directory."
        )
    }

    private fun downloader(payload: ByteArray): PyPiWheelDownloader =
        PyPiWheelDownloader(
            PyPiDownloadTransport { url, _, _ ->
                PyPiDownloadResponse(200, url, ByteArrayInputStream(payload), null)
            }
        )

    private fun target(): AndroidWheelTarget {
        val home = File(temporaryDirectory, "runtime")
        return AndroidWheelTarget(
            pythonVersion = "3.15.3",
            abi = "arm64-v8a",
            minAndroidApi = 30,
            runtimeHome = home,
            sitePackages = File(home, "site-packages")
        )
    }

    private inner class FakeMetadata : PyPiMetadataSource {
        private val payload = "verified-wheel".toByteArray()
        private val digest = MessageDigest.getInstance("SHA-256")
            .digest(payload).joinToString("") { "%02x".format(it) }

        private val projects = mapOf(
            "demo" to project("demo", listOf("dep>=1"), digest, payload.size.toLong()),
            "dep" to project("dep", emptyList(), digest, payload.size.toLong())
        )

        override fun getProject(projectName: String): PyPiProjectMetadata =
            projects[projectName.lowercase()] ?: error("Unknown project: $projectName")

        override fun getRelease(projectName: String, version: String): PyPiProjectMetadata {
            val project = getProject(projectName)
            require(version == "1.0.0")
            return project.copy(info = project.info.copy(version = version))
        }

        private fun project(
            name: String,
            dependencies: List<String>,
            sha256: String,
            size: Long
        ): PyPiProjectMetadata {
            val wheel = PyPiReleaseFile(
                filename = "${name}-1.0.0-cp315-cp315-android_24_arm64_v8a.whl",
                packageType = "bdist_wheel",
                pythonVersion = "cp315",
                url = "https://files.pythonhosted.org/packages/${name}-1.0.0.whl",
                sha256 = sha256,
                size = size,
                requiresPython = ">=3.15",
                yanked = false
            )
            return PyPiProjectMetadata(
                info = PyPiProjectInfo(
                    name = name,
                    version = "1.0.0",
                    summary = null,
                    requiresPython = ">=3.15",
                    requiresDist = dependencies,
                    projectUrls = emptyMap()
                ),
                latestFiles = listOf(wheel),
                releases = mapOf("1.0.0" to listOf(wheel))
            )
        }
    }
}
