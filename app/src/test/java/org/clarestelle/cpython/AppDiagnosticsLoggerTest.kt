package org.clarestelle.cpython

import org.clarestelle.cpython.api.RuntimeDiagnosticLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class AppDiagnosticsLoggerTest {
    @Test
    fun persistsRedactedEventsRestoresThemAndClearsBothLogFiles() {
        val directory = Files.createTempDirectory("cpython-diagnostics-test").toFile()
        try {
            val logger = AppDiagnosticsLogger(directory)
            var mirrored = ""
            logger.setSink { mirrored += it }

            logger.record(
                RuntimeDiagnosticLevel.ERROR,
                "package-installer",
                "download.failed",
                "password=private token=secret https://example.invalid/file?signature=private-value",
                IllegalStateException("request failed")
            )

            val restored = AppDiagnosticsLogger(directory).restoreExisting()
            assertNotNull(restored)
            assertEquals(restored, mirrored)
            assertTrue(restored!!.contains("[ERROR] package-installer.download.failed"))
            assertTrue(restored.contains("IllegalStateException: request failed"))
            assertTrue(restored.contains("[REDACTED]"))
            assertFalse(restored.contains("private"))
            assertFalse(restored.contains("secret"))

            logger.clear()
            assertNull(logger.restoreExisting())
            assertFalse(directory.resolve("diagnostics/app-diagnostics.log").exists())
            assertFalse(directory.resolve("diagnostics/app-diagnostics.log.1").exists())
        } finally {
            directory.deleteRecursively()
        }
    }
}
