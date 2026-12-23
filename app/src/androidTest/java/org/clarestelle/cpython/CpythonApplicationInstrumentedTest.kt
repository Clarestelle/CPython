package org.clarestelle.cpython

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.clarestelle.cpython.manager.RuntimeManagerState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Verifies the App-owned Runtime Manager reaches the real embedded CPython interpreter. */
@RunWith(AndroidJUnit4::class)
class CpythonApplicationInstrumentedTest {
    @Test
    fun wheelInstallCoordinatorRestoresInterruptedStateWithoutRetrying() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val application = context.applicationContext as CpythonApplication
        val preferences = application.getSharedPreferences(
            WheelInstallCoordinator.PREFERENCES_NAME,
            android.content.Context.MODE_PRIVATE
        )
        assertTrue(
            "Test must persist the simulated in-progress state.",
            preferences.edit()
                .clear()
                .putString(WheelInstallCoordinator.KEY_STATUS, WheelInstallStatus.INSTALLING.name)
                .commit()
        )

        try {
            val restored = WheelInstallCoordinator(application).currentSnapshot()

            assertEquals(WheelInstallStatus.INTERRUPTED, restored.status)
            assertTrue("Interrupted tasks must not be treated as successful.", restored.result == null)
            assertEquals(
                "Interrupted state must be persisted so the UI does not retry it on recreation.",
                WheelInstallStatus.INTERRUPTED.name,
                preferences.getString(WheelInstallCoordinator.KEY_STATUS, null)
            )
        } finally {
            assertTrue("Test preference cleanup failed.", preferences.edit().clear().commit())
        }
    }

    @Test
    fun applicationStartsOfficialCpythonAndExecutesPythonSource() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val application = context.applicationContext as CpythonApplication

        val started = application.ensureRuntime()
        assertEquals(RuntimeManagerState.READY, started.state)
        assertEquals("official-cpython-3.15.3", started.runtimeId)

        val result = application.executePython(
            """
                import sys
                print("CPYTHON_APP_EXECUTION_OK")
                print(sys.version.split()[0])
            """.trimIndent()
        )

        assertEquals("Python execution failed: ${result.standardError}", 0, result.exitCode)
        assertTrue(result.standardOutput, result.standardOutput.contains("CPYTHON_APP_EXECUTION_OK"))
        assertTrue(result.standardOutput, result.standardOutput.contains("3.15.3"))

        val expectedFailure = application.executePython(
            "raise ValueError('CPYTHON_APP_EXPECTED_ERROR')"
        )
        assertEquals(1, expectedFailure.exitCode)
        assertTrue(
            expectedFailure.standardError,
            expectedFailure.standardError.contains("ValueError: CPYTHON_APP_EXPECTED_ERROR")
        )

        val afterFailure = application.executePython("print('CPYTHON_APP_RECOVERY_OK')")
        assertEquals("Runtime must remain usable after a Python exception.", 0, afterFailure.exitCode)
        assertTrue(afterFailure.standardOutput, afterFailure.standardOutput.contains("CPYTHON_APP_RECOVERY_OK"))
    }

    @Test
    fun applicationInstallsUniversalWheelAndImportsItIntoOfficialCpython() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val application = context.applicationContext as CpythonApplication
        application.ensureRuntime()

        val distribution = "cpython_app_probe_" + UUID.randomUUID().toString().replace("-", "")
        val wheel = createUniversalWheel(context.cacheDir, distribution)
        val packageDirectory = File(context.filesDir, "official-cpython/site-packages/$distribution")
        val metadataDirectory = File(
            context.filesDir,
            "official-cpython/site-packages/$distribution-1.0.dist-info"
        )

        try {
            assertTrue("Test wheel must exist and be non-empty.", wheel.isFile && wheel.length() > 0L)
            val installed = application.packageService.installWheel(wheel)
            assertEquals(4, installed.installedFiles)
            assertEquals(0, installed.alreadyPresentFiles)

            val result = application.executePython(
                "import $distribution; print($distribution.VALUE)"
            )
            assertEquals("Installed wheel could not be imported: ${result.standardError}", 0, result.exitCode)
            assertTrue(result.standardOutput, result.standardOutput.contains("CPYTHON_WHEEL_IMPORT_OK"))
        } finally {
            assertTrue("Test wheel cleanup failed.", !wheel.exists() || wheel.delete())
            if (packageDirectory.exists()) {
                assertTrue("Installed test package cleanup failed.", packageDirectory.deleteRecursively())
            }
            if (metadataDirectory.exists()) {
                assertTrue("Installed test metadata cleanup failed.", metadataDirectory.deleteRecursively())
            }
        }
    }

    private fun createUniversalWheel(cacheDirectory: File, distribution: String): File {
        val filename = "$distribution-1.0-py3-none-any.whl"
        val distInfo = "$distribution-1.0.dist-info"
        val entries = linkedMapOf(
            "$distribution/__init__.py" to "VALUE = 'CPYTHON_WHEEL_IMPORT_OK'\n".toByteArray(),
            "$distInfo/METADATA" to (
                "Metadata-Version: 2.4\nName: $distribution\nVersion: 1.0\n\n"
            ).toByteArray(),
            "$distInfo/WHEEL" to (
                "Wheel-Version: 1.0\nGenerator: cpython-app-instrumentation\nRoot-Is-Purelib: true\nTag: py3-none-any\n"
            ).toByteArray()
        )
        val record = entries.map { (path, bytes) ->
            val digest = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(MessageDigest.getInstance("SHA-256").digest(bytes))
            "$path,sha256=$digest,${bytes.size}"
        }.toMutableList()
        record += "$distInfo/RECORD,,"
        entries["$distInfo/RECORD"] = (record.joinToString("\n") + "\n").toByteArray()

        val wheel = File(cacheDirectory, filename)
        ZipOutputStream(wheel.outputStream()).use { archive ->
            for ((path, bytes) in entries) {
                archive.putNextEntry(ZipEntry(path))
                archive.write(bytes)
                archive.closeEntry()
            }
        }
        check(wheel.isFile && wheel.length() > 0L) {
            "Instrumentation wheel creation failed: ${wheel.absolutePath}"
        }
        return wheel
    }
}
