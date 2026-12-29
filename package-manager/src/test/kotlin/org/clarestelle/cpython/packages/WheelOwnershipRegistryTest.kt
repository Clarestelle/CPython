package org.clarestelle.cpython.packages

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class WheelOwnershipRegistryTest {
    @Test
    fun mergesCreatedAndClaimedPathsWithoutLosingOriginalOwnership() = withTempDirectory { home ->
        val registry = WheelOwnershipRegistry(home.toFile())
        registry.register(
            packageId = "demo-pkg==1.0",
            createdPaths = setOf("site-packages/demo.py"),
            claimedPaths = setOf("site-packages/shared.py")
        )
        registry.register(
            packageId = "demo-pkg==1.0",
            createdPaths = setOf("site-packages/metadata.py"),
            claimedPaths = setOf("site-packages/shared.py", "site-packages/preexisting.py")
        )

        val manifest = registry.readAll().single()
        assertEquals("demo-pkg==1.0", manifest.packageId)
        assertEquals(
            setOf("site-packages/demo.py", "site-packages/metadata.py"),
            manifest.createdPaths
        )
        assertEquals(
            setOf("site-packages/shared.py", "site-packages/preexisting.py"),
            manifest.claimedPaths
        )
    }

    @Test
    fun persistsInstallTimeFileFingerprints() = withTempDirectory { home ->
        val registry = WheelOwnershipRegistry(home.toFile())
        val fingerprint = WheelFileFingerprint("a".repeat(64), 17L)
        registry.register(
            "demo==1.0",
            setOf("site-packages/demo.py"),
            emptySet(),
            mapOf("site-packages/demo.py" to fingerprint)
        )
        val restored = registry.readAll().single()
        assertEquals(fingerprint, restored.createdFileFingerprints.getValue("site-packages/demo.py"))
    }

    @Test
    fun keepsDifferentPackageManifestsSeparateAndReadable() = withTempDirectory { home ->
        val registry = WheelOwnershipRegistry(home.toFile())
        registry.register("first==1.0", setOf("site-packages/first.py"), emptySet())
        registry.register("second==2.0", emptySet(), setOf("site-packages/first.py"))

        val manifests = registry.readAll().associateBy { it.packageId }
        assertEquals(setOf("first==1.0", "second==2.0"), manifests.keys)
        assertTrue("site-packages/first.py" in manifests.getValue("first==1.0").createdPaths)
        assertTrue(manifests.getValue("first==1.0").createdFileFingerprints.isEmpty())
        assertTrue("site-packages/first.py" in manifests.getValue("second==2.0").claimedPaths)
    }

    @Test
    fun rejectsTraversalAndReservedPaths() = withTempDirectory { home ->
        val registry = WheelOwnershipRegistry(home.toFile())
        assertFailsWith<IllegalArgumentException> {
            registry.register("bad==1.0", setOf("../outside.py"), emptySet())
        }
        assertFailsWith<IllegalArgumentException> {
            registry.register(
                "bad==1.0",
                setOf(WheelOwnershipRegistry.INTERNAL_DIRECTORY_NAME + "/manifest"),
                emptySet()
            )
        }
        assertTrue(registry.readAll().isEmpty())
    }

    @Test
    fun publishesNonEmptyManifestWithoutTemporaryFiles() = withTempDirectory { home ->
        val registry = WheelOwnershipRegistry(home.toFile())
        registry.register("demo==1.0", setOf("site-packages/demo.py"), emptySet())

        val directory = home.resolve(WheelOwnershipRegistry.INTERNAL_DIRECTORY_NAME)
        val files = directory.toFile().listFiles().orEmpty()
        assertEquals(1, files.size)
        assertTrue(files.single().isFile && files.single().length() > 0L)
        assertEquals(1, registry.readAll().size)
    }

    private inline fun withTempDirectory(block: (java.nio.file.Path) -> Unit) {
        val home = Files.createTempDirectory("cpython-wheel-ownership-")
        try {
            block(home)
        } finally {
            home.toFile().deleteRecursively()
        }
    }
}
