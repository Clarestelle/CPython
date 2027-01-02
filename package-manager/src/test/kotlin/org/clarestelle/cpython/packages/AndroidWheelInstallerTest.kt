package org.clarestelle.cpython.packages

import java.nio.file.Files
import java.io.RandomAccessFile
import java.nio.file.Path
import java.security.MessageDigest
import java.util.Base64
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class AndroidWheelInstallerTest {
    @Test
    fun rejectsWheelArchiveLargerThanMaximumCompressedSize() = withTempDirectory { root ->
        val wheel = root.resolve("oversized-1.0-py3-none-any.whl").toFile()
        RandomAccessFile(wheel, "rw").use { file ->
            file.setLength(AndroidWheelInstaller.MAX_ARCHIVE_BYTES + 1L)
        }

        val home = root.resolve("runtime")
        val installer = AndroidWheelInstaller(target(home, home.resolve("site-packages")))
        val failure = assertFailsWith<IllegalArgumentException> {
            installer.inspect(wheel)
        }
        assertTrue(failure.message.orEmpty().contains("maximum compressed size"))
    }

    @Test
    fun installsAndReinstallsVerifiedUniversalWheel() = withTempDirectory { root ->
        val home = root.resolve("runtime")
        val sitePackages = home.resolve("site-packages")
        val wheel = createWheel(
            root.resolve("demo_pkg-1.0-py3-none-any.whl"),
            "demo_pkg-1.0-py3-none-any.whl",
            "py3-none-any"
        )
        val installer = AndroidWheelInstaller(target(home, sitePackages))

        val inspection = installer.inspect(wheel.toFile())
        assertEquals("demo-pkg", inspection.distribution)
        assertEquals("1.0", inspection.version)
        assertEquals("py3-none-any", inspection.compatibleTag.python + "-" + inspection.compatibleTag.abi + "-" + inspection.compatibleTag.platform)

        val first = installer.install(wheel.toFile())
        assertEquals(4, first.installedFiles)
        assertEquals(0, first.alreadyPresentFiles)
        assertEquals("VALUE = 42\n", Files.readString(sitePackages.resolve("demo_pkg/__init__.py")))
        assertTrue(Files.isRegularFile(sitePackages.resolve("demo_pkg-1.0.dist-info/RECORD")))

        val second = installer.install(wheel.toFile())
        assertEquals(0, second.installedFiles)
        assertEquals(4, second.alreadyPresentFiles)
    }


    @Test
    fun recordsNewFilesSeparatelyFromIdenticalFilesAlreadyPresent() = withTempDirectory { root ->
        val home = root.resolve("runtime")
        val sitePackages = home.resolve("site-packages")
        val existingModule = sitePackages.resolve("demo_pkg/__init__.py")
        Files.createDirectories(existingModule.parent)
        Files.writeString(existingModule, "VALUE = 42\n")
        val wheel = createWheel(
            root.resolve("demo_pkg-1.0-py3-none-any.whl"),
            "demo_pkg-1.0-py3-none-any.whl",
            "py3-none-any"
        )
        val installer = AndroidWheelInstaller(target(home, sitePackages))

        val result = installer.install(wheel.toFile())
        val manifest = WheelOwnershipRegistry(home.toFile()).readAll().single()

        assertEquals(3, result.installedFiles)
        assertEquals(1, result.alreadyPresentFiles)
        assertTrue("site-packages/demo_pkg/__init__.py" !in manifest.createdPaths)
        assertTrue("site-packages/demo_pkg/__init__.py" in manifest.claimedPaths)
        assertTrue("site-packages/demo_pkg-1.0.dist-info/RECORD" in manifest.createdPaths)
    }

    @Test
    fun recordsSharedFilesAsClaimsForEachInstalledDistribution() = withTempDirectory { root ->
        val home = root.resolve("runtime")
        val sitePackages = home.resolve("site-packages")
        val firstWheel = createWheel(
            root.resolve("demo_pkg-1.0-py3-none-any.whl"),
            "demo_pkg-1.0-py3-none-any.whl",
            "py3-none-any",
            distribution = "demo-pkg"
        )
        val secondWheel = createWheel(
            root.resolve("other_pkg-1.0-py3-none-any.whl"),
            "other_pkg-1.0-py3-none-any.whl",
            "py3-none-any",
            distribution = "other-pkg"
        )
        val installer = AndroidWheelInstaller(target(home, sitePackages))
        installer.install(firstWheel.toFile())
        installer.install(secondWheel.toFile())

        val manifests = WheelOwnershipRegistry(home.toFile()).readAll().associateBy { it.packageId }
        val sharedPath = "site-packages/demo_pkg/__init__.py"
        assertTrue(sharedPath in manifests.getValue("demo-pkg==1.0").createdPaths)
        assertTrue(sharedPath in manifests.getValue("other-pkg==1.0").claimedPaths)
    }

    @Test
    fun rejectsWheelsThatTargetTheInternalOwnershipDirectory() = withTempDirectory { root ->
        val home = root.resolve("runtime")
        val wheel = createWheel(
            root.resolve("demo_pkg-1.0-py3-none-any.whl"),
            "demo_pkg-1.0-py3-none-any.whl",
            "py3-none-any",
            extraFiles = mapOf(
                "demo_pkg-1.0.data/data/.cpython-package-ownership/manifest" to "tamper".toByteArray()
            )
        )
        val installer = AndroidWheelInstaller(target(home, home.resolve("site-packages")))

        val failure = assertFailsWith<IllegalArgumentException> {
            installer.inspect(wheel.toFile())
        }

        assertTrue(failure.message.orEmpty().contains("reserved Runtime Home path"))
        assertTrue(!Files.exists(home.resolve(".cpython-package-ownership")))
    }

    @Test
    fun acceptsPep440EquivalentWheelFilenameAndMetadataVersions() = withTempDirectory { root ->
        val home = root.resolve("runtime")
        val wheel = createWheel(
            root.resolve("demo_pkg-1.0-py3-none-any.whl"),
            "demo_pkg-1.0-py3-none-any.whl",
            "py3-none-any",
            metadataVersion = "1.0.0"
        )
        val installer = AndroidWheelInstaller(target(home, home.resolve("site-packages")))

        val inspection = installer.inspect(wheel.toFile())

        assertEquals("1.0.0", inspection.version)
    }

    @Test
    fun rejectsDifferentWheelFilenameAndMetadataVersions() = withTempDirectory { root ->
        val home = root.resolve("runtime")
        val wheel = createWheel(
            root.resolve("demo_pkg-1.0-py3-none-any.whl"),
            "demo_pkg-1.0-py3-none-any.whl",
            "py3-none-any",
            metadataVersion = "1.1"
        )
        val installer = AndroidWheelInstaller(target(home, home.resolve("site-packages")))

        val failure = assertFailsWith<IllegalArgumentException> {
            installer.inspect(wheel.toFile())
        }

        assertTrue(failure.message.orEmpty().contains("filename version '1.0'"))
        assertTrue(failure.message.orEmpty().contains("METADATA Version '1.1'"))
    }

    @Test
    fun rollsBackPublishedFilesWhenAnExistingFileConflicts() = withTempDirectory { root ->
        val home = root.resolve("runtime")
        val sitePackages = home.resolve("site-packages")
        val existingDirectory = sitePackages.resolve("demo_pkg")
        Files.createDirectories(existingDirectory)
        val existingFile = existingDirectory.resolve("conflict.py")
        val originalContent = "USER_OWNED_FILE = True\n"
        Files.writeString(existingFile, originalContent)

        val wheel = createWheel(
            root.resolve("demo_pkg-1.0-py3-none-any.whl"),
            "demo_pkg-1.0-py3-none-any.whl",
            "py3-none-any",
            extraFiles = mapOf("demo_pkg/conflict.py" to "WHEEL_CONTENT = True\n".toByteArray())
        )
        val installer = AndroidWheelInstaller(target(home, sitePackages))

        val failure = assertFailsWith<IllegalStateException> {
            installer.install(wheel.toFile())
        }

        assertTrue(
            failure.message.orEmpty().contains("overwrite an existing file"),
            "Failure should identify the conflicting destination."
        )
        assertEquals(
            originalContent,
            Files.readString(existingFile),
            "Existing user file must remain byte-for-byte unchanged."
        )
        assertTrue(
            !Files.exists(sitePackages.resolve("demo_pkg/__init__.py")),
            "A file published before the conflict must be rolled back."
        )
        assertTrue(
            !Files.exists(sitePackages.resolve("demo_pkg-1.0.dist-info/METADATA")),
            "Wheel metadata published before the conflict must be rolled back."
        )
        assertTrue(
            home.toFile().listFiles().orEmpty().none { it.name.startsWith(".wheel-staging-") },
            "The failed install must not leave its staging directory."
        )
        assertTrue(
            !Files.exists(sitePackages.resolve("demo_pkg-1.0.dist-info")),
            "New empty metadata directories must be removed during rollback."
        )
    }

    @Test
    fun acceptsAndroidWheelForMatchingAbiAndApiFloor() = withTempDirectory { root ->
        val home = root.resolve("runtime")
        val wheel = createWheel(
            root.resolve("demo_pkg-1.0-cp315-cp315-android_21_x86_64.whl"),
            "demo_pkg-1.0-cp315-cp315-android_21_x86_64.whl",
            "cp315-cp315-android_21_x86_64"
        )
        val installer = AndroidWheelInstaller(target(home, home.resolve("site-packages"), abi = "x86_64"))
        assertEquals("android_21_x86_64", installer.inspect(wheel.toFile()).compatibleTag.platform)
    }

    @Test
    fun rejectsWrongAbiAndTooNewAndroidApi() = withTempDirectory { root ->
        val home = root.resolve("runtime")
        val wrongAbi = createWheel(
            root.resolve("demo_pkg-1.0-cp315-cp315-android_24_x86_64.whl"),
            "demo_pkg-1.0-cp315-cp315-android_24_x86_64.whl",
            "cp315-cp315-android_24_x86_64"
        )
        val wrongApi = createWheel(
            root.resolve("demo_pkg-1.0-cp315-cp315-android_25_arm64_v8a.whl"),
            "demo_pkg-1.0-cp315-cp315-android_25_arm64_v8a.whl",
            "cp315-cp315-android_25_arm64_v8a"
        )
        val installer = AndroidWheelInstaller(target(home, home.resolve("site-packages")))
        assertFailsWith<IllegalArgumentException> { installer.inspect(wrongAbi.toFile()) }
        assertFailsWith<IllegalArgumentException> { installer.inspect(wrongApi.toFile()) }
    }

    @Test
    fun strictAbiModeRejectsAbi3ButStillAcceptsPurePythonWheels() = withTempDirectory { root ->
        val home = root.resolve("runtime")
        val abi3Wheel = createWheel(
            root.resolve("demo_pkg-1.0-cp315-abi3-android_21_arm64_v8a.whl"),
            "demo_pkg-1.0-cp315-abi3-android_21_arm64_v8a.whl",
            "cp315-abi3-android_21_arm64_v8a"
        )
        val universalWheel = createWheel(
            root.resolve("demo_pkg-1.0-py3-none-any.whl"),
            "demo_pkg-1.0-py3-none-any.whl",
            "py3-none-any"
        )
        val normalInstaller = AndroidWheelInstaller(target(home, home.resolve("site-packages")))
        val strictInstaller = AndroidWheelInstaller(target(home, home.resolve("site-packages")), strictAbi = true)

        assertEquals("abi3", normalInstaller.inspect(abi3Wheel.toFile()).compatibleTag.abi)
        assertFailsWith<IllegalArgumentException> { strictInstaller.inspect(abi3Wheel.toFile()) }
        assertEquals("any", strictInstaller.inspect(universalWheel.toFile()).compatibleTag.platform)
    }

    @Test
    fun verifiesRecordHashesBeforeInstalling() = withTempDirectory { root ->
        val home = root.resolve("runtime")
        val wheel = createWheel(
            root.resolve("demo_pkg-1.0-py3-none-any.whl"),
            "demo_pkg-1.0-py3-none-any.whl",
            "py3-none-any",
            corruptRecord = true
        )
        val installer = AndroidWheelInstaller(target(home, home.resolve("site-packages")))
        assertFailsWith<IllegalArgumentException> { installer.inspect(wheel.toFile()) }
        assertTrue(!Files.exists(home))
    }

    @Test
    fun rejectsPathTraversalAndMapsWheelDataSchemes() = withTempDirectory { root ->
        val home = root.resolve("runtime")
        val unsafe = createWheel(
            root.resolve("unsafe-1.0-py3-none-any.whl"),
            "unsafe-1.0-py3-none-any.whl",
            "py3-none-any",
            distribution = "unsafe",
            extraFiles = mapOf("../escape.py" to "raise RuntimeError('bad')".toByteArray())
        )
        val installer = AndroidWheelInstaller(target(home, home.resolve("site-packages")))
        assertFailsWith<IllegalArgumentException> { installer.inspect(unsafe.toFile()) }

        val mapped = createWheel(
            root.resolve("demo_pkg-1.0-py3-none-any.whl"),
            "demo_pkg-1.0-py3-none-any.whl",
            "py3-none-any",
            extraFiles = mapOf(
                "demo_pkg-1.0.data/scripts/demo-tool" to "print('ok')".toByteArray(),
                "demo_pkg-1.0.data/data/share/demo/data.txt" to "data".toByteArray()
            )
        )
        val result = installer.install(mapped.toFile())
        assertEquals(6, result.installedFiles)
        assertEquals("print('ok')", Files.readString(home.resolve("bin/demo-tool")))
        assertEquals("data", Files.readString(home.resolve("share/demo/data.txt")))
    }

    private fun target(
        home: Path,
        sitePackages: Path,
        abi: String = "arm64-v8a"
    ) = AndroidWheelTarget(
        pythonVersion = "3.15.3",
        abi = abi,
        minAndroidApi = 24,
        runtimeHome = home.toFile(),
        sitePackages = sitePackages.toFile()
    )

    private fun createWheel(
        output: Path,
        filename: String,
        tag: String,
        distribution: String = "demo-pkg",
        extraFiles: Map<String, ByteArray> = emptyMap(),
        corruptRecord: Boolean = false,
        metadataVersion: String = "1.0"
    ): Path {
        val version = "1.0"
        val distInfo = distribution.lowercase().replace("-", "_") + "-1.0.dist-info"
        val files = linkedMapOf(
            "demo_pkg/__init__.py" to "VALUE = 42\n".toByteArray(),
            "${distInfo}/METADATA" to (
                "Metadata-Version: 2.4\nName: ${distribution}\nVersion: ${metadataVersion}\n\n"
            ).toByteArray(),
            "${distInfo}/WHEEL" to (
                "Wheel-Version: 1.0\nGenerator: package-manager-test\nRoot-Is-Purelib: true\nTag: ${tag}\n"
            ).toByteArray()
        )
        files.putAll(extraFiles)
        val recordLines = files.map { (name, bytes) ->
            val digest = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(MessageDigest.getInstance("SHA-256").digest(bytes))
            val actualDigest = if (corruptRecord && name == "demo_pkg/__init__.py") "invalid" else digest
            "${name},sha256=${actualDigest},${bytes.size}"
        }.toMutableList()
        recordLines += "${distInfo}/RECORD,,"
        files["${distInfo}/RECORD"] = (recordLines.joinToString("\n") + "\n").toByteArray()

        ZipOutputStream(Files.newOutputStream(output)).use { zip ->
            for ((name, bytes) in files) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        require(Files.isRegularFile(output) && Files.size(output) > 0L) {
            "Test wheel creation failed: ${filename}"
        }
        return output
    }

    private inline fun withTempDirectory(block: (Path) -> Unit) {
        val root = Files.createTempDirectory("cpython-wheel-test-")
        try {
            block(root)
        } finally {
            root.toFile().deleteRecursively()
        }
    }
}
