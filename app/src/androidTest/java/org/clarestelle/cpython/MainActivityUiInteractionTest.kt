package org.clarestelle.cpython

import android.content.ContentValues
import android.os.Build
import android.os.Environment
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Uses real Android UI automation input rather than directly invoking Activity callbacks.
 * Screenshots are exported by the emulator workflow for visual review.
 */
@RunWith(AndroidJUnit4::class)
class MainActivityUiInteractionTest {
    @Test
    fun userCanEditRunPythonAndOpenWheelDocumentPicker() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val device = UiDevice.getInstance(instrumentation)
        // 使用 App external-files 根目錄，與 CI 的 adb pull 路徑保持一致。
        val evidenceDirectory = File(
            requireNotNull(context.getExternalFilesDir(null)) {
                "App external files directory is unavailable."
            },
            "ui-evidence"
        )
        check(evidenceDirectory.isDirectory || evidenceDirectory.mkdirs()) {
            "Unable to create UI evidence directory: ${evidenceDirectory.absolutePath}"
        }

        try {
            // 共用啟動畫面流程會辨識並恢復已確認的 Pixel Launcher ANR 系統對話框。
            UiTestSupport.launchMainActivityAndWait(context, device)
            capture(device, context, evidenceDirectory, "01-app-startup.png")

            // 等待 Runtime 真正就緒，不能只因畫面已開啟就假定按鈕可用。
            val runButton = requireNotNull(
                device.wait(Until.findObject(By.desc("cpython.run")), 20_000L)
            ) { "Run Python button was not found." }
            val readyDeadline = SystemClock.uptimeMillis() + 45_000L
            while (!runButton.isEnabled && SystemClock.uptimeMillis() < readyDeadline) {
                SystemClock.sleep(100L)
            }
            assertTrue("Run Python button never became enabled after Runtime initialization.", runButton.isEnabled)
            capture(device, context, evidenceDirectory, "02-main-ready.png")

            // 手機工作區先切換到獨立 Terminal；Shell 輸入不屬於程式碼編輯器。
            val terminalTab = requireNotNull(
                device.wait(Until.findObject(By.desc("cpython.workspace.terminal")), 10_000L)
            ) { "Terminal workspace tab was not found." }
            terminalTab.click()
            val terminalInput = requireNotNull(
                device.wait(Until.findObject(By.desc("cpython.terminal.command")), 10_000L)
            ) { "Terminal command input was not found." }
            terminalInput.setText("printf 'CPYTHON_TERMINAL_UI_OK\\n'")
            val sendTerminalCommand = requireNotNull(
                device.wait(Until.findObject(By.desc("cpython.terminal.send")), 10_000L)
            ) { "Terminal send button was not found." }
            val sendDeadline = SystemClock.uptimeMillis() + 10_000L
            while (!sendTerminalCommand.isEnabled && SystemClock.uptimeMillis() < sendDeadline) {
                SystemClock.sleep(100L)
            }
            assertTrue("Terminal send button never became enabled.", sendTerminalCommand.isEnabled)
            sendTerminalCommand.click()
            val terminalOutput = requireNotNull(
                device.wait(Until.findObject(By.desc("cpython.terminal.output")), 10_000L)
            ) { "Terminal output view was not found by its stable accessibility identifier." }
            val terminalOutputDeadline = SystemClock.uptimeMillis() + 15_000L
            var terminalMarkerOccurrences = 0
            while (SystemClock.uptimeMillis() < terminalOutputDeadline) {
                terminalMarkerOccurrences = terminalOutput.text.split("CPYTHON_TERMINAL_UI_OK").size - 1
                if (terminalMarkerOccurrences >= 2) break
                SystemClock.sleep(100L)
            }
            assertTrue(
                "PTY Shell did not return command output separately from the echoed command; marker occurrences=$terminalMarkerOccurrences.",
                terminalMarkerOccurrences >= 2
            )
            capture(device, context, evidenceDirectory, "02-terminal-shell-command.png")

            // 切換工作區不應銷毀 PTY 或清空其輸出；來回切換後驗證同一個 Shell 畫面仍在。
            val editorTab = requireNotNull(
                device.wait(Until.findObject(By.desc("cpython.workspace.editor")), 10_000L)
            ) { "Editor workspace tab was not found." }
            editorTab.click()
            assertTrue(
                "Terminal command input remained visible while the editor workspace was active.",
                device.wait(Until.gone(By.desc("cpython.terminal.command")), 2_000L)
            )
            val terminalTabAgain = requireNotNull(
                device.wait(Until.findObject(By.desc("cpython.workspace.terminal")), 10_000L)
            ) { "Terminal workspace tab disappeared after switching to the editor." }
            terminalTabAgain.click()
            assertTrue(
                "Terminal output was lost after switching workspaces.",
                device.wait(Until.hasObject(By.textContains("CPYTHON_TERMINAL_UI_OK")), 5_000L)
            )
            editorTab.click()
            val editor = requireNotNull(
                device.wait(Until.findObject(By.clazz("android.widget.EditText")), 10_000L)
            ) { "Python source editor was not found." }
            editor.click()
            editor.setText("print('CPYTHON_UI_BUTTON_EXECUTION_OK')")
            device.pressBack()

            val executableButton = requireNotNull(
                device.wait(Until.findObject(By.desc("cpython.run")), 10_000L)
            ) { "Run Python button disappeared after editing source." }
            assertTrue("Run Python button is disabled before execution.", executableButton.isEnabled)
            executableButton.click()

            assertTrue(
                "Python output marker did not appear after tapping Run Python.",
                device.wait(
                    Until.hasObject(By.textContains("CPYTHON_UI_BUTTON_EXECUTION_OK")),
                    45_000L
                )
            )
            // Python 結果已出現後，先解除可能重新彈出的 Launcher ANR 系統視窗。
            UiTestSupport.recoverLauncherAnrIfPresent(device)
            assertTrue(
                "Execution completion status did not appear.",
                device.wait(Until.hasObject(By.textContains("執行完成")), 10_000L)
            )
            capture(device, context, evidenceDirectory, "03-python-execution.png")

            // 真正點擊 Wheel 按鈕，確認 Android 系統文件選擇器可正常開啟。
            val installButton = requireNotNull(
                device.wait(Until.findObject(By.desc("cpython.install-wheel")), 10_000L)
            ) { "Install local Wheel button was not found." }
            assertTrue("Install Wheel button is disabled after Python execution.", installButton.isEnabled)
            installButton.click()

            val pickerOpened =
                device.wait(Until.hasObject(By.pkg("com.google.android.documentsui")), 15_000L) ||
                    device.wait(Until.hasObject(By.pkg("com.android.documentsui")), 5_000L)
            assertTrue(
                "Tapping Install Wheel did not open the Android document picker; current package=${device.currentPackageName}",
                pickerOpened
            )
            capture(device, context, evidenceDirectory, "04-wheel-document-picker.png")

            device.pressBack()
            assertTrue(
                "Returning from the document picker did not restore the CPython app.",
                device.wait(Until.hasObject(By.pkg(context.packageName)), 10_000L)
            )
            capture(device, context, evidenceDirectory, "05-return-from-picker.png")
        } catch (failure: Throwable) {
            // 失敗時同時保存畫面與無障礙樹，讓下一輪能判斷是遮擋、捲動還是控件缺失。
            Log.e("CPythonUiInteraction", "UI evidence directory: ${evidenceDirectory.absolutePath}", failure)
            runCatching { capture(device, context, evidenceDirectory, "99-ui-failure-state.png") }
            runCatching {
                val hierarchy = File(evidenceDirectory, "99-ui-window-hierarchy.xml")
                device.dumpWindowHierarchy(hierarchy)
                check(hierarchy.isFile && hierarchy.length() > 0L) {
                    "UI hierarchy dump is missing or empty: ${hierarchy.absolutePath}"
                }
                Log.i("CPythonUiInteraction", "Captured UI hierarchy: ${hierarchy.absolutePath} (${hierarchy.length()} bytes)")
            }.onFailure { diagnosticFailure ->
                Log.e("CPythonUiInteraction", "Unable to capture UI hierarchy.", diagnosticFailure)
            }
            throw failure
        }
    }

    private fun capture(
        device: UiDevice,
        context: android.content.Context,
        directory: File,
        filename: String
    ) {
        val screenshot = File(directory, filename)
        check(device.takeScreenshot(screenshot)) {
            "Android UiDevice failed to capture screenshot: ${screenshot.absolutePath}"
        }
        check(screenshot.isFile && screenshot.length() > 8L) {
            "Android UI screenshot is missing or empty: ${screenshot.absolutePath}"
        }
        val signature = screenshot.inputStream().use { input ->
            ByteArray(8).also { bytes ->
                check(input.read(bytes) == bytes.size) {
                    "Android UI screenshot is truncated: ${screenshot.absolutePath}"
                }
            }
        }
        check(signature.contentEquals(byteArrayOf(
            0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a
        ))) {
            "Android UI screenshot is not a PNG: ${screenshot.absolutePath}"
        }

        // 將驗證過的截圖發布到共用 Pictures，避免測試結束後 App 私有目錄被清除。
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, filename)
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(
                    MediaStore.Images.Media.RELATIVE_PATH,
                    Environment.DIRECTORY_PICTURES + "/CPython-UI-Evidence"
                )
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }
        val resolver = context.contentResolver
        val imageUri = requireNotNull(
            resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        ) { "Unable to publish UI screenshot to MediaStore: $filename" }
        try {
            resolver.openOutputStream(imageUri, "w").use { output ->
                requireNotNull(output) { "Unable to open MediaStore output for $filename" }
                screenshot.inputStream().use { input -> input.copyTo(output) }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val published = ContentValues().apply {
                    put(MediaStore.Images.Media.IS_PENDING, 0)
                }
                check(resolver.update(imageUri, published, null, null) == 1) {
                    "Unable to finalize MediaStore UI screenshot: $filename"
                }
            }
            val publishedBytes = resolver.openInputStream(imageUri).use { input ->
                requireNotNull(input) { "Unable to read back MediaStore screenshot: $filename" }
                input.readBytes()
            }
            check(
                publishedBytes.size > 8 &&
                    publishedBytes.copyOfRange(0, 8).contentEquals(byteArrayOf(
                        0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a
                    ))
            ) { "Published MediaStore screenshot is missing, empty, or invalid: $filename" }
            Log.i(
                "CPythonUiInteraction",
                "Published UI screenshot: $filename (${publishedBytes.size} bytes, $imageUri)"
            )
        } catch (failure: Throwable) {
            resolver.delete(imageUri, null, null)
            throw failure
        }
    }
}
