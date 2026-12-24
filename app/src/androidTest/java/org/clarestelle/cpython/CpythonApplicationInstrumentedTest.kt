package org.clarestelle.cpython

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.core.app.ActivityScenario
import android.net.Uri
import android.os.Debug
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import androidx.test.platform.app.InstrumentationRegistry
import org.clarestelle.cpython.manager.RuntimeManagerState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Verifies the App-owned Runtime Manager reaches the real embedded CPython interpreter. */
@RunWith(AndroidJUnit4::class)
class CpythonApplicationInstrumentedTest {
    @Test
    fun activityStateStoreRejectsPayloadCorruption() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val testDirectory = File(context.cacheDir, "activity-state-corruption-" + UUID.randomUUID())
        assertTrue("Unable to create Activity state corruption test directory.", testDirectory.mkdirs())
        val store = ActivityStateStore(testDirectory)

        try {
            store.save("source payload", "output payload", "ready")
            val stateFile = File(testDirectory, ActivityStateStore.FILE_NAME)
            assertTrue("Saved Activity state file must exist and be non-empty.", stateFile.isFile && stateFile.length() > 0L)

            // 第一段文字的內容從 Magic、Version 與長度欄位之後開始；只翻轉一個 Payload 位元組。
            RandomAccessFile(stateFile, "rw").use { file ->
                file.seek(12L)
                val original = file.read()
                assertTrue("Test payload byte must be readable.", original >= 0)
                file.seek(12L)
                file.write(original xor 0x01)
                file.fd.sync()
            }

            val failure = runCatching { store.restore() }.exceptionOrNull()
            assertTrue(
                "Corrupted Activity state payload must fail CRC32 validation; actual failure: $failure",
                failure is IOException && failure.message.orEmpty().contains("checksum")
            )
        } finally {
            assertTrue(
                "Activity state corruption test directory cleanup failed.",
                !testDirectory.exists() || testDirectory.deleteRecursively()
            )
        }
    }

    @Test
    fun activityStateStoreReadsLegacyVersionOneSnapshot() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val testDirectory = File(context.cacheDir, "activity-state-legacy-" + UUID.randomUUID())
        assertTrue("Unable to create legacy Activity state test directory.", testDirectory.mkdirs())
        val store = ActivityStateStore(testDirectory)
        val expected = listOf("legacy source", "legacy output", "legacy status")

        try {
            val stateFile = File(testDirectory, ActivityStateStore.FILE_NAME)
            DataOutputStream(stateFile.outputStream()).use { data ->
                data.writeInt(0x43505953)
                data.writeInt(1)
                expected.forEach { value ->
                    val bytes = value.toByteArray(Charsets.UTF_8)
                    data.writeInt(bytes.size)
                    data.write(bytes)
                }
            }
            assertTrue("Legacy Activity state fixture must exist and be non-empty.", stateFile.isFile && stateFile.length() > 0L)

            val restored = store.restore()
            assertTrue("Legacy Activity state snapshot should restore.", restored != null)
            assertEquals(expected[0], restored?.source)
            assertEquals(expected[1], restored?.output)
            assertEquals(expected[2], restored?.status)
        } finally {
            assertTrue(
                "Legacy Activity state test directory cleanup failed.",
                !testDirectory.exists() || testDirectory.deleteRecursively()
            )
        }
    }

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

    @Test
    fun wheelInstallTaskAndEditorStateSurviveActivityRecreation() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val application = context.applicationContext as CpythonApplication
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        val workerStarted = CountDownLatch(1)
        val releaseWorker = CountDownLatch(1)
        val source = "print('ACTIVITY_RECREATION_STATE_OK')"
        val preferences = application.getSharedPreferences(
            WheelInstallCoordinator.PREFERENCES_NAME,
            android.content.Context.MODE_PRIVATE
        )

        try {
            // 等待首次 Runtime 初始化工作排空，避免與測試屏障互相競爭。
            application.runtimeExecutor.submit {}.get(30, TimeUnit.SECONDS)

            scenario.onActivity { activity ->
                val editor = findViews(activity.window.decorView, EditText::class.java).single { it.contentDescription == "cpython.editor" }
                editor.setText(source)
            }
            scenario.recreate()
            scenario.onActivity { activity ->
                val editor = findViews(activity.window.decorView, EditText::class.java).single { it.contentDescription == "cpython.editor" }
                assertEquals("Editor content must survive Activity recreation.", source, editor.text.toString())
            }

            // 暫時佔住 Application executor，讓 Wheel 任務保持 INSTALLING，
            // 再重建 Activity，確認新 Activity 能重新訂閱同一個 Application 任務。
            application.runtimeExecutor.submit {}.get(30, TimeUnit.SECONDS)
            application.runtimeExecutor.execute {
                workerStarted.countDown()
                check(releaseWorker.await(30, TimeUnit.SECONDS)) {
                    "Timed out waiting to release the instrumentation worker."
                }
            }
            assertTrue(
                "Application worker did not enter the synchronization barrier.",
                workerStarted.await(10, TimeUnit.SECONDS)
            )

            val started = application.wheelInstallCoordinator.start(
                Uri.parse("content://org.clarestelle.cpython.test.invalid/wheel.whl")
            )
            assertTrue("Wheel task should be accepted while the executor is occupied.", started)
            assertEquals(
                WheelInstallStatus.INSTALLING,
                application.wheelInstallCoordinator.currentSnapshot().status
            )

            scenario.recreate()
            scenario.onActivity { activity ->
                val editor = findViews(activity.window.decorView, EditText::class.java).single { it.contentDescription == "cpython.editor" }
                assertEquals("Editor content must survive the second recreation.", source, editor.text.toString())
                val installingLabel = activity.getString(R.string.wheel_installing)
                assertTrue(
                    "Recreated Activity did not render the Application-owned INSTALLING state.",
                    findViews(activity.window.decorView, TextView::class.java)
                        .any { it.text.toString() == installingLabel }
                )
            }

            // 釋放 executor；測試 URI 無對應 Provider，任務應以可觀察的 FAILED 結果結束。
            releaseWorker.countDown()
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
            while (
                application.wheelInstallCoordinator.currentSnapshot().status == WheelInstallStatus.INSTALLING &&
                System.nanoTime() < deadline
            ) {
                Thread.sleep(50)
            }

            val completed = application.wheelInstallCoordinator.currentSnapshot()
            assertEquals("Queued Wheel task must complete after Activity recreation.", WheelInstallStatus.FAILED, completed.status)
            assertTrue("Failed task must retain an error message.", !completed.errorMessage.isNullOrBlank())
        } finally {
            // 先釋放測試屏障並關閉 Activity，再等待 Wheel 工作真正結束。
            releaseWorker.countDown()
            scenario.close()
            application.runtimeExecutor.submit {}.get(30, TimeUnit.SECONDS)

            // 同時重設 Application 單例快照與持久化狀態，避免污染後續 UI 測試。
            application.wheelInstallCoordinator.resetForTesting()
            assertEquals(
                WheelInstallStatus.IDLE.name,
                preferences.getString(WheelInstallCoordinator.KEY_STATUS, null)
            )
        }
    }

    @Test
    fun mainActivityRestoresLargeEditorAndOutputAfterRecreation() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val application = context.applicationContext as CpythonApplication
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        val source = "print('LARGE_ACTIVITY_SOURCE')\n".repeat(35_000)
        val output = "LARGE_ACTIVITY_OUTPUT_0123456789\n".repeat(35_000)
        val stateStore = ActivityStateStore(context.filesDir)

        try {
            logLargeActivityStateCheckpoint("test-start sourceChars=${source.length} outputChars=${output.length}")
            // 等待首次 Runtime 初始化完成，避免非同步狀態更新干擾畫面斷言。
            application.runtimeExecutor.submit {}.get(30, TimeUnit.SECONDS)
            logLargeActivityStateCheckpoint("runtime-ready")
            scenario.onActivity { activity ->
                val editor = findViews(activity.window.decorView, EditText::class.java).single { it.contentDescription == "cpython.editor" }
                assertTrue("Editor text must be persisted only by ActivityStateStore.", !editor.isSaveEnabled)
                logLargeActivityStateCheckpoint("before-editor-setText")
                editor.setText(source)
                logLargeActivityStateCheckpoint("after-editor-setText")
                // 輸出區是畫面最後一個 TextView；不要依賴可能被 Application 狀態更新的文字內容。
                val outputView = findViews(activity.window.decorView, TextView::class.java).single { it.contentDescription == "cpython.terminal.output" }
                assertTrue("Output text must be persisted only by ActivityStateStore.", !outputView.isSaveEnabled)
                logLargeActivityStateCheckpoint("before-output-setText")
                outputView.text = output
                logLargeActivityStateCheckpoint("after-output-setText")
            }

            logLargeActivityStateCheckpoint("before-activity-recreate")
            scenario.recreate()
            logLargeActivityStateCheckpoint("after-activity-recreate")
            scenario.onActivity { activity ->
                val editor = findViews(activity.window.decorView, EditText::class.java).single { it.contentDescription == "cpython.editor" }
                logLargeActivityStateCheckpoint("after-editor-lookup")
                assertEquals("Large editor content must survive Activity recreation.", source, editor.text.toString())
                val restoredOutput = findViews(activity.window.decorView, TerminalTextView::class.java).single { it.contentDescription == "cpython.terminal.output" }
                logLargeActivityStateCheckpoint("after-output-lookup")
                assertTrue(
                    "Saved large output must remain intact before any newly appended PTY prompt.",
                    restoredOutput.text.toString().startsWith(output)
                )
                // 還原大型歷史後仍可追加新 PTY 輸出，且不得覆蓋既有內容。
                restoredOutput.appendTerminalText("PTY_RESTORE_APPEND_OK")
                val outputAfterAppend = restoredOutput.text.toString()
                assertTrue(
                    "New PTY output must append after the complete restored history.",
                    outputAfterAppend.startsWith(output) &&
                        outputAfterAppend.indexOf("PTY_RESTORE_APPEND_OK", output.length) >= output.length
                )
            }

            val stateFile = File(context.filesDir, ActivityStateStore.FILE_NAME)
            logLargeActivityStateCheckpoint("before-state-file-assertions")
            assertTrue("Activity state file must exist and be non-empty.", stateFile.isFile && stateFile.length() > 0L)
            assertTrue("Large Activity state must be stored outside the Bundle.", stateFile.length() > 1_000_000L)
        } finally {
            scenario.close()
            stateStore.clear()
        }
    }

    private fun logLargeActivityStateCheckpoint(stage: String) {
        val memoryInfo = Debug.MemoryInfo()
        Debug.getMemoryInfo(memoryInfo)
        Log.i(
            "LargeActivityStateTest",
            "$stage totalPssKb=${memoryInfo.totalPss} dalvikPssKb=${memoryInfo.dalvikPss} " +
                "nativePssKb=${memoryInfo.nativePss} otherPssKb=${memoryInfo.otherPss}"
        )
    }

    private fun <T : View> findViews(root: View, viewType: Class<T>): List<T> {
        val matches = mutableListOf<T>()
        if (viewType.isInstance(root)) {
            matches += viewType.cast(root)
        }
        if (root is ViewGroup) {
            for (index in 0 until root.childCount) {
                matches += findViews(root.getChildAt(index), viewType)
            }
        }
        return matches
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
