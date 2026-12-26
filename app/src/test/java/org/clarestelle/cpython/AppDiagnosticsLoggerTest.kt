package org.clarestelle.cpython

import org.clarestelle.cpython.api.RuntimeDiagnosticLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class AppDiagnosticsLoggerTest {
    @Test
    fun persistsRedactedEventsAndStartsEachSessionWithAnEmptyLog() {
        val directory = Files.createTempDirectory("cpython-diagnostics-test").toFile()
        try {
            val firstSession = AppDiagnosticsLogger(directory)
            var mirrored = ""
            firstSession.setSink { mirrored += it }

            firstSession.record(
                RuntimeDiagnosticLevel.ERROR,
                "package-installer",
                "download.failed",
                "password=private token=secret https://example.invalid/file?signature=private-value",
                IllegalStateException("request failed")
            )

            val logFile = directory.resolve("diagnostics/app-diagnostics.log")
            assertTrue(logFile.isFile && logFile.length() > 0L)
            val firstContents = logFile.readText(Charsets.UTF_8)
            assertEquals(firstContents, mirrored)
            assertTrue(firstContents.contains("[ERROR] package-installer.download.failed"))
            assertTrue(firstContents.contains("IllegalStateException: request failed"))
            assertTrue(firstContents.contains("[REDACTED]"))
            assertFalse(firstContents.contains("private"))
            assertFalse(firstContents.contains("secret"))

            // 模擬下次啟動：同一個儲存位置的舊日誌必須被覆寫，而非接續或還原。
            val secondSession = AppDiagnosticsLogger(directory)
            assertEquals(0L, logFile.length())
            assertNull(secondSession.restoreExisting())
            secondSession.record(
                RuntimeDiagnosticLevel.INFO,
                "app",
                "process.started",
                "versionCode=10159"
            )

            val secondContents = logFile.readText(Charsets.UTF_8)
            assertTrue(logFile.isFile && logFile.length() > 0L)
            assertTrue(secondContents.contains("versionCode=10159"))
            assertFalse(secondContents.contains("download.failed"))
            assertFalse(secondContents.contains("private"))

            secondSession.clear()
            assertFalse(logFile.exists())
            assertFalse(directory.resolve("diagnostics/app-diagnostics.log.1").exists())
        } finally {
            directory.deleteRecursively()
        }
    }
}
