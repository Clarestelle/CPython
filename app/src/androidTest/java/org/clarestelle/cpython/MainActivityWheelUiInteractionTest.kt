package org.clarestelle.cpython

import android.content.ContentValues
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.widget.Toolbar
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import java.io.File
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Exercises the complete local Wheel flow through Android's real document picker.
 * The Wheel is generated at runtime and selected through UIAutomator, not installed
 * by calling the package service directly.
 */
@RunWith(AndroidJUnit4::class)
class MainActivityWheelUiInteractionTest {
    @Test
    fun userCanSelectInstallAndImportWheelThroughDocumentPicker() {
        check(Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            "The emulator must support MediaStore Downloads for the UI Wheel fixture."
        }

        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val device = UiDevice.getInstance(instrumentation)
        val token = UUID.randomUUID().toString().replace("-", "").take(12)
        val distribution = "cpython_ui_probe_$token"
        val filename = "$distribution-1.0-py3-none-any.whl"
        val wheelBytes = createUniversalWheel(distribution)
        val downloadUri = publishWheelToDownloads(context, filename, wheelBytes)
        val evidenceDirectory = File(
            requireNotNull(context.getExternalFilesDir(null)) {
                "App external files directory is unavailable."
            },
            "wheel-ui-evidence"
        )
        check(evidenceDirectory.isDirectory || evidenceDirectory.mkdirs()) {
            "Unable to create Wheel UI evidence directory: ${evidenceDirectory.absolutePath}"
        }

        try {
            // 與其他 UI 測試共用相同的系統對話框恢復及主畫面驗證流程。
            UiTestSupport.launchMainActivityAndWait(context, device)

            // Toolbar 可能不會成為獨立無障礙節點；直接檢查 Activity 的真實 View 樹。
            var hasNativeToolbar = false
            instrumentation.runOnMainSync {
                // 生命週期監視器在主執行緒提供真正的 Activity，不可將 targetContext 強制轉型。
                val resumedActivity = ActivityLifecycleMonitorRegistry.getInstance()
                    .getActivitiesInStage(Stage.RESUMED)
                    .firstOrNull { it is MainActivity } as? MainActivity
                hasNativeToolbar = resumedActivity?.let {
                    containsNativeToolbar(it.window.decorView)
                } == true
            }
            assertTrue(
                "Workspace View tree must contain the native android.widget.Toolbar.",
                hasNativeToolbar
            )

            val runButton = requireNotNull(
                device.wait(Until.findObject(By.desc("cpython.run")), 20_000L)
            ) { "Run Python button was not found." }
            val readyDeadline = SystemClock.uptimeMillis() + 45_000L
            while (!runButton.isEnabled && SystemClock.uptimeMillis() < readyDeadline) {
                SystemClock.sleep(100L)
            }
            assertTrue("Python Runtime did not become ready.", runButton.isEnabled)

            val settingsButton = requireNotNull(
                device.wait(Until.findObject(By.desc("cpython.open-settings")), 10_000L)
            ) { "Settings entry was not found on the Editor screen." }
            settingsButton.click()
            val installButton = requireNotNull(
                device.wait(Until.findObject(By.desc("cpython.settings.install-wheel")), 10_000L)
            ) { "Install Wheel action was not found in Settings." }
            assertTrue("Install Wheel button is disabled after Runtime initialization.", installButton.isEnabled)
            installButton.click()

            val pickerOpened =
                device.wait(Until.hasObject(By.pkg("com.google.android.documentsui")), 15_000L) ||
                    device.wait(Until.hasObject(By.pkg("com.android.documentsui")), 5_000L)
            assertTrue(
                "Install Wheel did not open Android DocumentsUI; package=${device.currentPackageName}",
                pickerOpened
            )

            // Recent 通常會直接列出剛建立的下載檔；若沒有，切換至 Downloads 根目錄。
            var wheelEntry = device.wait(Until.findObject(By.text(filename)), 8_000L)
            if (wheelEntry == null) {
                val rootsButton = device.findObject(By.desc("Show roots"))
                    ?: device.findObject(By.desc("Show navigation drawer"))
                if (rootsButton != null) {
                    rootsButton.click()
                    val downloads = device.wait(Until.findObject(By.text("Downloads")), 8_000L)
                    if (downloads != null) {
                        downloads.click()
                        wheelEntry = device.wait(Until.findObject(By.text(filename)), 12_000L)
                    }
                }
            }
            assertTrue(
                "Generated Wheel was not visible in the Android document picker: $filename",
                wheelEntry != null
            )
            // 先只存到測試私有目錄；DocumentsUI 開啟期間不可寫入 MediaStore，避免刷新清單使節點失效。
            val pickerScreenshot = File(evidenceDirectory, "07-wheel-ui-picker.png")
            captureScreenshot(device, pickerScreenshot)
            val refreshedWheelEntry = requireNotNull(
                device.wait(Until.findObject(By.text(filename)), 8_000L)
            ) { "Generated Wheel disappeared from the document picker: $filename" }
            refreshedWheelEntry.click()

            assertTrue(
                "Selecting the Wheel did not return to CPython.",
                device.wait(Until.hasObject(By.pkg(context.packageName)), 15_000L)
            )
            publishScreenshot(context, pickerScreenshot, "07-wheel-ui-picker.png")
            assertTrue(
                "Wheel installation success state was not displayed for $distribution.",
                device.wait(
                    Until.hasObject(By.textContains("Wheel 安裝完成：$distribution")),
                    45_000L
                )
            )
            captureAndPublish(device, context, evidenceDirectory, "08-wheel-ui-installed.png")
            UiTestSupport.recoverLauncherAnrIfPresent(device)

            // Wheel 安裝後返回獨立 Editor 畫面，再驗證套件可匯入與執行。
            device.pressBack()
            val editor = requireNotNull(
                device.wait(Until.findObject(By.desc("cpython.editor")), 10_000L)
            ) { "Python source editor was not found after Wheel installation." }
            editor.click()
            editor.setText("import $distribution; print($distribution.VALUE)")
            device.pressBack()

            // 收起鍵盤後再解除系統對話框，避免 ANR 視窗遮住 Run 按鈕的無障礙節點。
            UiTestSupport.recoverLauncherAnrIfPresent(device)
            val executeButton = requireNotNull(
                device.wait(Until.findObject(By.desc("cpython.run")), 10_000L)
            ) { "Run Python button was not found after Wheel installation." }
            val executionReadyDeadline = SystemClock.uptimeMillis() + 10_000L
            while (!executeButton.isEnabled && SystemClock.uptimeMillis() < executionReadyDeadline) {
                SystemClock.sleep(100L)
            }
            assertTrue("Run Python button remained disabled after Wheel installation.", executeButton.isEnabled)
            executeButton.click()

            assertTrue(
                "Python could not import and execute the Wheel installed through the UI.",
                device.wait(
                    Until.hasObject(By.textContains("CPYTHON_WHEEL_UI_IMPORT_OK")),
                    30_000L
                )
            )
            val terminalOutput = requireNotNull(
                device.wait(Until.findObject(By.desc("cpython.terminal.output")), 10_000L)
            ) { "Terminal output view was not opened after Wheel import." }
            assertTrue(
                "Terminal did not record the successful Python exit code after Wheel import.",
                terminalOutput.text.contains("Exit code: 0")
            )
            captureAndPublish(device, context, evidenceDirectory, "09-wheel-ui-imported.png")
            Log.i(
                TAG,
                "Verified UI Wheel end-to-end: filename=$filename, bytes=${wheelBytes.size}, " +
                    "uri=$downloadUri, importMarker=CPYTHON_WHEEL_UI_IMPORT_OK"
            )
        } catch (failure: Throwable) {
            Log.e(TAG, "Wheel UI end-to-end test failed. Fixture=$filename uri=$downloadUri", failure)
            runCatching {
                val screenshot = File(evidenceDirectory, "99-wheel-ui-failure.png")
                check(device.takeScreenshot(screenshot)) {
                    "Unable to capture Wheel UI failure screenshot: ${screenshot.absolutePath}"
                }
                check(screenshot.isFile && screenshot.length() > 8L) {
                    "Wheel UI failure screenshot is missing or empty: ${screenshot.absolutePath}"
                }
                // 發布到 workflow 已收集的 Pictures 目錄，確保失敗畫面不只留在 App 私有空間。
                publishScreenshot(context, screenshot, "99-wheel-ui-failure.png")
            }.onFailure { captureFailure ->
                Log.e(TAG, "Unable to save Wheel UI failure screenshot.", captureFailure)
            }
            runCatching {
                val hierarchy = File(evidenceDirectory, "99-wheel-ui-hierarchy.xml")
                device.dumpWindowHierarchy(hierarchy)
                check(hierarchy.isFile && hierarchy.length() > 0L) {
                    "Wheel UI hierarchy is missing or empty: ${hierarchy.absolutePath}"
                }
            }.onFailure { hierarchyFailure ->
                Log.e(TAG, "Unable to save Wheel UI hierarchy.", hierarchyFailure)
            }
            throw failure
        } finally {
            // 只刪除本測試建立的下載檔，不碰使用者其他 Downloads 內容。
            val deleted = context.contentResolver.delete(downloadUri, null, null)
            check(deleted == 1) {
                "Unable to remove generated Wheel fixture from Downloads: $downloadUri (deleted=$deleted)"
            }
        }
    }

    private fun containsNativeToolbar(view: View): Boolean {
        if (view is Toolbar) return true
        if (view !is ViewGroup) return false
        return (0 until view.childCount).any { index ->
            containsNativeToolbar(view.getChildAt(index))
        }
    }

    private fun publishWheelToDownloads(
        context: android.content.Context,
        filename: String,
        bytes: ByteArray
    ): Uri {
        require(bytes.isNotEmpty()) { "Generated Wheel fixture is empty." }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, filename)
            put(MediaStore.MediaColumns.MIME_TYPE, "application/octet-stream")
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = requireNotNull(
            resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
        ) { "Unable to create generated Wheel in Downloads: $filename" }

        try {
            resolver.openOutputStream(uri, "w").use { output ->
                requireNotNull(output) { "Unable to open generated Wheel output: $uri" }
                output.write(bytes)
                output.flush()
            }
            val published = ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            }
            check(resolver.update(uri, published, null, null) == 1) {
                "Unable to publish generated Wheel in Downloads: $uri"
            }
            val storedBytes = resolver.openInputStream(uri).use { input ->
                requireNotNull(input) { "Unable to read back generated Wheel: $uri" }.readBytes()
            }
            check(storedBytes.contentEquals(bytes) && storedBytes.isNotEmpty()) {
                "Generated Wheel read-back verification failed: expected=${bytes.size}, actual=${storedBytes.size}"
            }
            return uri
        } catch (failure: Throwable) {
            resolver.delete(uri, null, null)
            throw failure
        }
    }

    private fun createUniversalWheel(distribution: String): ByteArray {
        val distInfo = "$distribution-1.0.dist-info"
        val entries = linkedMapOf(
            "$distribution/__init__.py" to
                "VALUE = 'CPYTHON_WHEEL_UI_IMPORT_OK'\n".toByteArray(Charsets.UTF_8),
            "$distInfo/METADATA" to (
                "Metadata-Version: 2.4\nName: $distribution\nVersion: 1.0\n\n"
            ).toByteArray(Charsets.UTF_8),
            "$distInfo/WHEEL" to (
                "Wheel-Version: 1.0\nGenerator: cpython-android-ui-test\n" +
                    "Root-Is-Purelib: true\nTag: py3-none-any\n"
            ).toByteArray(Charsets.UTF_8)
        )
        val records = entries.map { (path, content) ->
            val digest = Base64.getUrlEncoder().withoutPadding().encodeToString(
                MessageDigest.getInstance("SHA-256").digest(content)
            )
            "$path,sha256=$digest,${content.size}"
        }.toMutableList()
        records += "$distInfo/RECORD,,"
        entries["$distInfo/RECORD"] = (records.joinToString("\n") + "\n").toByteArray(Charsets.UTF_8)

        val output = java.io.ByteArrayOutputStream()
        ZipOutputStream(output).use { archive ->
            entries.forEach { (path, content) ->
                archive.putNextEntry(ZipEntry(path))
                archive.write(content)
                archive.closeEntry()
            }
        }
        return output.toByteArray().also { bytes ->
            check(bytes.isNotEmpty()) { "Generated Wheel archive is empty." }
        }
    }

    private fun captureAndPublish(
        device: UiDevice,
        context: android.content.Context,
        directory: File,
        filename: String
    ) {
        val screenshot = File(directory, filename)
        captureScreenshot(device, screenshot)
        publishScreenshot(context, screenshot, filename)
    }

    private fun captureScreenshot(device: UiDevice, screenshot: File) {
        check(device.takeScreenshot(screenshot)) {
            "UiDevice failed to capture Wheel screenshot: ${screenshot.absolutePath}"
        }
        check(screenshot.isFile && screenshot.length() > 8L) {
            "Wheel screenshot is missing or empty: ${screenshot.absolutePath}"
        }
        val signature = screenshot.inputStream().use { input -> ByteArray(8).also { bytes ->
            check(input.read(bytes) == bytes.size) { "Wheel screenshot is truncated: ${screenshot.name}" }
        } }
        val pngSignature = byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a)
        check(signature.contentEquals(pngSignature)) { "Wheel screenshot is not a PNG: ${screenshot.name}" }
    }

    private fun publishScreenshot(
        context: android.content.Context,
        screenshot: File,
        filename: String
    ) {
        check(screenshot.isFile && screenshot.length() > 8L) {
            "Screenshot to publish is missing or empty: ${screenshot.absolutePath}"
        }
        val pngSignature = byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a)
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, filename)
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/CPython-UI-Evidence")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = requireNotNull(
            resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        ) { "Unable to publish Wheel UI screenshot: $filename" }
        try {
            resolver.openOutputStream(uri, "w").use { output ->
                requireNotNull(output) { "Unable to open screenshot output: $filename" }
                screenshot.inputStream().use { input -> input.copyTo(output) }
            }
            val published = ContentValues().apply {
                put(MediaStore.Images.Media.IS_PENDING, 0)
            }
            check(resolver.update(uri, published, null, null) == 1) {
                "Unable to finalize Wheel UI screenshot: $filename"
            }
            val readBack = resolver.openInputStream(uri).use { input ->
                requireNotNull(input) { "Unable to verify published screenshot: $filename" }.readNBytes(8)
            }
            check(readBack.contentEquals(pngSignature)) {
                "Published Wheel UI screenshot failed PNG verification: $filename"
            }
        } catch (failure: Throwable) {
            resolver.delete(uri, null, null)
            throw failure
        }
    }

    companion object {
        private const val TAG = "CPythonWheelUiE2E"
    }
}
