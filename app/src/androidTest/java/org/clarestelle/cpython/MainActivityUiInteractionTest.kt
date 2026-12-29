package org.clarestelle.cpython

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** 驗證重做後的 Editor、獨立 Terminal 與 Settings 導覽契約。 */
@RunWith(AndroidJUnit4::class)
class MainActivityUiInteractionTest {
    @Test
    fun editorRunRoutesOutputToSeparateTerminalAndAdvancedActionsLiveInSettings() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val device = UiDevice.getInstance(instrumentation)

        UiTestSupport.launchMainActivityAndWait(context, device)

        val editor = requireNotNull(
            device.wait(Until.findObject(By.desc("cpython.editor")), 10_000L)
        ) { "Editor source field was not found." }
        val run = requireNotNull(
            device.wait(Until.findObject(By.desc("cpython.run")), 10_000L)
        ) { "Run action was not found." }
        val settings = requireNotNull(
            device.wait(Until.findObject(By.desc("cpython.open-settings")), 10_000L)
        ) { "Settings action was not found." }
        val primaryRow = requireNotNull(
            device.wait(Until.findObject(By.desc("cpython.editor.primary-actions")), 10_000L)
        ) { "Primary action row was not found." }
        val secondaryRow = requireNotNull(
            device.wait(Until.findObject(By.desc("cpython.editor.secondary-actions")), 10_000L)
        ) { "Secondary action row was not found." }
        val newDocument = requireNotNull(
            device.wait(Until.findObject(By.desc("cpython.editor.new-document")), 10_000L)
        ) { "New document action was not found in the secondary actions." }
        val activeDocument = requireNotNull(
            device.wait(Until.findObject(By.desc("cpython.editor.active-document")), 10_000L)
        ) { "Active document name was not shown beside Settings." }
        assertTrue("Initial active document should be main.py.", activeDocument.text == "main.py")
        val initialEditorContent = editor.text
        val symbolsToggle = requireNotNull(
            device.wait(Until.findObject(By.desc("cpython.editor.symbols.toggle")), 10_000L)
        ) { "Common symbols toggle was not found in the editor toolbar." }
        assertTrue(
            "The common symbols panel must start collapsed.",
            device.wait(Until.gone(By.desc("cpython.editor.symbols.scroll")), 2_000L)
        )
        symbolsToggle.click()
        val symbolsPanel = requireNotNull(
            device.wait(Until.findObject(By.desc("cpython.editor.symbols.scroll")), 5_000L)
        ) { "Common symbols panel did not expand at the bottom of the Editor." }
        assertTrue(
            "The common symbols panel must be below the source editor.",
            symbolsPanel.visibleBounds.top > editor.visibleBounds.top &&
                symbolsPanel.visibleBounds.bottom > editor.visibleBounds.bottom
        )
        editor.click()
        editor.setText("value")
        device.pressBack()
        symbolsToggle.click()
        assertTrue(
            "Toggling symbols closed must hide the horizontal symbol panel.",
            device.wait(Until.gone(By.desc("cpython.editor.symbols.scroll")), 2_000L)
        )
        symbolsToggle.click()
        val equalsSymbol = requireNotNull(
            device.wait(Until.findObject(By.text("=")), 5_000L)
        ) { "Equals symbol was not available in the horizontal symbol row." }
        equalsSymbol.click()
        assertTrue(
            "Tapping a symbol must insert it at the current editor cursor.",
            editor.text == "value="
        )
        val symbolsScrollBounds = symbolsPanel.visibleBounds
        device.swipe(
            symbolsScrollBounds.right - 8,
            symbolsScrollBounds.centerY(),
            symbolsScrollBounds.left + 8,
            symbolsScrollBounds.centerY(),
            12
        )
        assertTrue(
            "Horizontal swiping must leave the symbol panel available and visible.",
            symbolsPanel.visibleBounds.height() > 0
        )
        symbolsToggle.click()
        editor.setText(initialEditorContent)
        val editorSurface = requireNotNull(
            device.wait(Until.findObject(By.desc("cpython.editor.surface")), 10_000L)
        ) { "Editor surface was not found." }
        assertTrue(
            "The editor surface must occupy the source editor area without a history strip.",
            editor.visibleBounds.top >= editorSurface.visibleBounds.top &&
                editor.visibleBounds.bottom <= editorSurface.visibleBounds.bottom
        )
        assertTrue(
            "The separate history document strip must not exist.",
            device.wait(Until.gone(By.desc("cpython.editor.document-tabs")), 2_000L)
        )
        val editorStatus = requireNotNull(
            device.wait(Until.findObject(By.desc("cpython.editor.status")), 10_000L)
        ) { "Python Runtime status was not mounted in the Editor toolbar." }
        assertTrue(
            "Python Runtime status must remain visible on the Editor screen.",
            editorStatus.visibleBounds.height() > 0
        )
        assertTrue(
            "No individual history filename tabs may remain visible.",
            device.wait(Until.gone(By.desc("cpython.editor.tab.main.py")), 2_000L)
        )
        assertTrue(
            "Settings and the active filename must share the upper toolbar row.",
            settings.visibleBounds.centerY() == primaryRow.visibleBounds.centerY() &&
                activeDocument.visibleBounds.centerY() == primaryRow.visibleBounds.centerY()
        )
        assertTrue(
            "File and Terminal tools must be placed on the lower row, while Run stays above.",
            secondaryRow.visibleBounds.top >= primaryRow.visibleBounds.bottom &&
                newDocument.visibleBounds.centerY() == secondaryRow.visibleBounds.centerY() &&
                run.visibleBounds.centerY() == primaryRow.visibleBounds.centerY()
        )
        assertTrue(
            "The lower tool group must remain right-aligned without overlapping the upper row.",
            settings.visibleBounds.centerY() < secondaryRow.visibleBounds.centerY() &&
                newDocument.visibleBounds.left > settings.visibleBounds.left
        )
        val terminalAction = requireNotNull(
            device.wait(Until.findObject(By.desc("cpython.open-terminal")), 10_000L)
        ) { "Terminal action was not found in the secondary row." }
        assertTrue(
            "The secondary action group must be anchored to the right edge.",
            device.displayWidth - terminalAction.visibleBounds.right <= terminalAction.visibleBounds.width()
        )
        assertTrue(
            "New document must remain grouped before the Terminal action.",
            newDocument.visibleBounds.right <= terminalAction.visibleBounds.left
        )
        val openAction = requireNotNull(
            device.wait(Until.findObject(By.desc("cpython.file.open")), 10_000L)
        ) { "Open-file action was not found." }
        val saveAction = requireNotNull(
            device.wait(Until.findObject(By.desc("cpython.file.save")), 10_000L)
        ) { "Save-file action was not found." }
        val expectedFileToolSizePx = (24f * context.resources.displayMetrics.density).toInt()
        val expectedTerminalToolSizePx = (36f * context.resources.displayMetrics.density).toInt()
        val expectedGapPx = (16f * context.resources.displayMetrics.density).toInt()
        val expectedRowHeightPx = (38f * context.resources.displayMetrics.density).toInt()
        assertTrue(
            "The lower toolbar row must retain the supplied 38dp row height.",
            kotlin.math.abs(secondaryRow.visibleBounds.height() - expectedRowHeightPx) <= 2
        )
        listOf(newDocument, openAction, saveAction).forEach { action ->
            assertTrue(
                "File actions must remain vertically centered on the lower toolbar row.",
                kotlin.math.abs(action.visibleBounds.centerY() - secondaryRow.visibleBounds.centerY()) <= 1
            )
            assertTrue(
                "New, Open, and Save must retain their 24dp targets.",
                kotlin.math.abs(action.visibleBounds.height() - expectedFileToolSizePx) <= 2 &&
                    kotlin.math.abs(action.visibleBounds.width() - expectedFileToolSizePx) <= 2
            )
        }
        assertTrue(
            "Terminal must retain its supplied 36dp touch target.",
            kotlin.math.abs(terminalAction.visibleBounds.height() - expectedTerminalToolSizePx) <= 2 &&
                kotlin.math.abs(terminalAction.visibleBounds.width() - expectedTerminalToolSizePx) <= 2 &&
                kotlin.math.abs(terminalAction.visibleBounds.centerY() - secondaryRow.visibleBounds.centerY()) <= 1
        )
        assertTrue(
            "New, Open, Save, and Terminal must all remain visible in that order on the lower row.",
            newDocument.visibleBounds.right <= openAction.visibleBounds.left &&
                openAction.visibleBounds.right <= saveAction.visibleBounds.left &&
                saveAction.visibleBounds.right <= terminalAction.visibleBounds.left
        )
        assertTrue(
            "Adjacent lower-row icons must have a visible 16dp horizontal gap.",
            openAction.visibleBounds.left - newDocument.visibleBounds.right >= expectedGapPx - 2 &&
                saveAction.visibleBounds.left - openAction.visibleBounds.right >= expectedGapPx - 2 &&
                terminalAction.visibleBounds.left - saveAction.visibleBounds.right >= expectedGapPx - 2
        )
        newDocument.click()
        val nameInput = requireNotNull(
            device.wait(Until.findObject(By.desc("cpython.editor.new-document.name")), 5_000L)
        ) { "New document dialog did not request a filename." }
        nameInput.setText("dialog_sample.py")
        requireNotNull(device.wait(Until.findObject(By.text("建立")), 5_000L)) {
            "Create action was not shown in the new document dialog."
        }.click()
        assertTrue(
            "The active filename must update after creating a document.",
            device.wait(Until.hasObject(By.text("dialog_sample.py")), 5_000L)
        )
        editor.setText("print('TAB_CONTENT_RESTORED')")
        activeDocument.click()
        requireNotNull(device.wait(Until.findObject(By.text("main.py")), 5_000L)) {
            "The document switch dialog did not list main.py."
        }.click()
        assertTrue(
            "Selecting the previous document must update the active filename.",
            activeDocument.text == "main.py"
        )
        assertTrue(
            "Switching documents must restore the selected document's saved content.",
            editor.text == initialEditorContent
        )
        activeDocument.click()
        requireNotNull(device.wait(Until.findObject(By.text("dialog_sample.py")), 5_000L)) {
            "The document switch dialog did not list the newly created document."
        }.click()
        assertTrue(
            "Selecting the created document must restore its active filename.",
            activeDocument.text == "dialog_sample.py"
        )
        assertTrue(
            "Switching back must restore the created document's own content.",
            editor.text.isEmpty()
        )
        newDocument.click()
        val duplicateNameInput = requireNotNull(
            device.wait(Until.findObject(By.desc("cpython.editor.new-document.name")), 5_000L)
        ) { "Second new document dialog was not shown." }
        duplicateNameInput.setText("dialog_sample.py")
        requireNotNull(device.wait(Until.findObject(By.text("建立")), 5_000L)) {
            "Create action was not available for duplicate-name validation."
        }.click()
        assertTrue(
            "Duplicate document names must be rejected without closing the dialog.",
            device.wait(Until.hasObject(By.text("此檔案名稱已存在")), 5_000L)
        )
        requireNotNull(device.wait(Until.findObject(By.text("取消")), 5_000L)) {
            "Cancel action was not available after duplicate-name rejection."
        }.click()
        assertTrue(
            "Settings and Run must have the same touch target size.",
            settings.visibleBounds.width() == run.visibleBounds.width() &&
                settings.visibleBounds.height() == run.visibleBounds.height()
        )
        assertTrue(
            "Run must share the upper row with Settings and remain at the far right.",
            run.visibleBounds.centerY() == settings.visibleBounds.centerY() &&
                run.visibleBounds.left >= activeDocument.visibleBounds.right
        )

        val readyDeadline = SystemClock.uptimeMillis() + 45_000L
        while (!run.isEnabled && SystemClock.uptimeMillis() < readyDeadline) {
            SystemClock.sleep(100L)
        }
        assertTrue("Official CPython Runtime did not become ready.", run.isEnabled)

        editor.click()
        editor.setText("print('CPYTHON_UI_OUTPUT_IN_TERMINAL')")
        device.pressBack()
        run.click()

        val terminalOutput = requireNotNull(
            device.wait(Until.findObject(By.desc("cpython.terminal.output")), 45_000L)
        ) { "Run did not navigate to the independent Terminal screen." }
        val terminalRun = requireNotNull(
            device.wait(Until.findObject(By.desc("cpython.terminal.run")), 10_000L)
        ) { "Terminal did not expose its own Python execution button." }
        val expectedRunSizePx = (40f * context.resources.displayMetrics.density).toInt()
        val expectedRunRightInsetPx = (8f * context.resources.displayMetrics.density).toInt()
        assertTrue(
            "Terminal Run must use the supplied 40dp touch target and right alignment.",
            kotlin.math.abs(terminalRun.visibleBounds.width() - expectedRunSizePx) <= 2 &&
                kotlin.math.abs(terminalRun.visibleBounds.height() - expectedRunSizePx) <= 2 &&
                device.displayWidth - terminalRun.visibleBounds.right >= expectedRunRightInsetPx - 2 &&
                device.displayWidth - terminalRun.visibleBounds.right <= expectedRunRightInsetPx + 2
        )
        val terminalStatus = requireNotNull(
            device.wait(Until.findObject(By.desc("cpython.terminal.status")), 10_000L)
        ) { "Python Runtime status was not shown in the Terminal status position." }
        assertTrue(
            "Terminal status must show the connected Python Runtime without a version suffix.",
            terminalStatus.text == "Python 已連接" &&
                !terminalStatus.text.contains("Official CPython") &&
                !terminalStatus.text.contains("3.15.3")
        )
        val terminalLog = requireNotNull(
            device.wait(Until.findObject(By.desc("cpython.terminal.log")), 10_000L)
        ) { "Terminal log action was not found." }
        val terminalClear = requireNotNull(
            device.wait(Until.findObject(By.desc("cpython.terminal.clear")), 10_000L)
        ) { "Terminal clear-output action was not restored." }
        assertTrue(
            "Python Runtime status, log, and clear tools must share the lower toolbar row.",
            terminalStatus.visibleBounds.centerY() == terminalLog.visibleBounds.centerY() &&
                terminalLog.visibleBounds.centerY() == terminalClear.visibleBounds.centerY() &&
                terminalStatus.visibleBounds.right < terminalLog.visibleBounds.left &&
                terminalLog.visibleBounds.right <= terminalClear.visibleBounds.left &&
                terminalStatus.visibleBounds.top >= terminalRun.visibleBounds.bottom
        )
        val outputDeadline = SystemClock.uptimeMillis() + 15_000L
        while (
            !terminalOutput.text.contains("CPYTHON_UI_OUTPUT_IN_TERMINAL") &&
            SystemClock.uptimeMillis() < outputDeadline
        ) {
            SystemClock.sleep(100L)
        }
        assertTrue(
            "Python stdout did not arrive in the Terminal output history.",
            terminalOutput.text.contains("CPYTHON_UI_OUTPUT_IN_TERMINAL")
        )
        assertTrue("Terminal Run should be enabled after Python connects.", terminalRun.isEnabled)
        terminalRun.click()
        val rerunDeadline = SystemClock.uptimeMillis() + 15_000L
        while (
            terminalOutput.text.split("CPYTHON_UI_OUTPUT_IN_TERMINAL").size - 1 < 2 &&
            SystemClock.uptimeMillis() < rerunDeadline
        ) {
            SystemClock.sleep(100L)
        }
        assertTrue(
            "Terminal Run must execute the same current Editor source and append its output.",
            terminalOutput.text.split("CPYTHON_UI_OUTPUT_IN_TERMINAL").size - 1 >= 2
        )
        assertTrue(
            "Execution completion and elapsed time must be shown in Terminal, not the Editor.",
            terminalOutput.text.contains("執行完成") &&
                terminalOutput.text.lastIndexOf("耗時：") > terminalOutput.text.lastIndexOf("Exit code:")
        )
        assertTrue(
            "Editor controls must not be attached to the independent Terminal screen.",
            device.wait(Until.gone(By.desc("cpython.editor")), 2_000L)
        )

        // 診斷日誌只顯示結構化事件，不混入 Python stdout/stderr。
        terminalLog.click()
        val logContent = requireNotNull(
            device.wait(Until.findObject(By.desc("cpython.terminal.log.content")), 5_000L)
        ) { "Terminal diagnostic log dialog did not show its content." }
        assertTrue(
            "Diagnostic log must contain runtime events.",
            logContent.text.contains("[INFO]") && logContent.text.contains("runtime-manager")
        )
        assertTrue(
            "Diagnostic log must not contain Python execution output.",
            !logContent.text.contains("CPYTHON_UI_OUTPUT_IN_TERMINAL")
        )
        assertTrue(
            "Diagnostic log must not contain a shell prompt.",
            !logContent.text.contains(":/ $")
        )
        val logCopy = requireNotNull(
            device.wait(Until.findObject(By.desc("cpython.terminal.log.copy")), 5_000L)
        ) { "Terminal log copy action was not found." }
        logCopy.click()
        val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
            as android.content.ClipboardManager
        val copiedLog = clipboard.primaryClip?.getItemAt(0)?.coerceToText(context).toString()
        assertTrue(
            "Copy must place the complete raw diagnostic log on the clipboard.",
            copiedLog.contains("[INFO]") && copiedLog.contains("runtime-manager") &&
                !copiedLog.contains("CPYTHON_UI_OUTPUT_IN_TERMINAL")
        )

        terminalLog.click()
        val clearDialogContent = requireNotNull(
            device.wait(Until.findObject(By.desc("cpython.terminal.log.content")), 5_000L)
        ) { "Terminal log content was not shown when reopening the dialog." }
        val clearLog = requireNotNull(
            device.wait(Until.findObject(By.desc("cpython.terminal.log.clear")), 5_000L)
        ) { "Terminal log clear action was not found." }
        clearLog.click()
        assertTrue(
            "Log clear must empty only the log dialog without dismissing it.",
            clearDialogContent.text.isEmpty()
        )
        assertTrue(
            "Clearing log history must not clear the Terminal execution result.",
            terminalOutput.text.contains("CPYTHON_UI_OUTPUT_IN_TERMINAL")
        )
        device.pressBack()

        val shellInput = requireNotNull(
            device.wait(Until.findObject(By.desc("cpython.terminal.command")), 10_000L)
        ) { "Terminal command input was not found." }
        assertTrue(
            "Terminal command input must retain usable width on the current screen.",
            shellInput.visibleBounds.width() >= device.displayWidth / 5
        )
        assertTrue(
            "Terminal output viewport must occupy substantially more height than the command row.",
            terminalOutput.visibleBounds.height() > shellInput.visibleBounds.height() * 2
        )
        shellInput.setText("printf 'CPYTHON_SHELL_OUTPUT_OK\\n'")
        val send = requireNotNull(
            device.wait(Until.findObject(By.desc("cpython.terminal.send")), 10_000L)
        ) { "Terminal send action was not found." }
        val shellReadyDeadline = SystemClock.uptimeMillis() + 10_000L
        while (!send.isEnabled && SystemClock.uptimeMillis() < shellReadyDeadline) {
            SystemClock.sleep(100L)
        }
        assertTrue("Terminal Shell did not become ready.", send.isEnabled)
        assertTrue(
            "Shell startup must not replace the Python Runtime status.",
            terminalStatus.text == "Python 已連接"
        )
        send.click()

        val shellOutputDeadline = SystemClock.uptimeMillis() + 15_000L
        while (
            !terminalOutput.text.contains("CPYTHON_SHELL_OUTPUT_OK") &&
            SystemClock.uptimeMillis() < shellOutputDeadline
        ) {
            SystemClock.sleep(100L)
        }
        assertTrue(
            "Shell output was not appended to the same Terminal output view.",
            terminalOutput.text.contains("CPYTHON_SHELL_OUTPUT_OK")
        )

        // 工具列清空必須在不開啟日誌視窗的情況下清除同一份輸出歷史。
        terminalClear.click()
        val toolbarClearDeadline = SystemClock.uptimeMillis() + 5_000L
        while (!terminalOutput.text.isEmpty() && SystemClock.uptimeMillis() < toolbarClearDeadline) {
            SystemClock.sleep(50L)
        }
        assertTrue(
            "The restored toolbar clear action must empty the Terminal output history.",
            terminalOutput.text.isEmpty()
        )
        // 清除 Terminal 結果後，診斷日誌仍保留 Shell 命令事件，但不顯示 PTY prompt／輸出。
        terminalLog.click()
        val retainedLogContent = requireNotNull(
            device.wait(Until.findObject(By.desc("cpython.terminal.log.content")), 5_000L)
        ) { "Terminal log content was not available after clearing Terminal output." }
        assertTrue(
            "Clearing Terminal output must not clear independent diagnostic events.",
            retainedLogContent.text.contains("terminal-pty.command.sent")
        )
        assertTrue(
            "Terminal command output must remain exclusive to the Terminal viewport.",
            !retainedLogContent.text.contains("CPYTHON_SHELL_OUTPUT_OK")
        )
        assertTrue(
            "The PTY prompt must never appear in the diagnostic log.",
            !retainedLogContent.text.contains(":/ $")
        )
        device.pressBack()

        assertTrue(
            "Terminal must not display a redundant in-page back button.",
            device.wait(Until.gone(By.desc("cpython.workspace.editor")), 2_000L)
        )
        device.pressBack()
        assertTrue(
            "Android system Back must return to the Editor.",
            device.wait(Until.hasObject(By.desc("cpython.editor")), 10_000L)
        )
        settings.click()

        assertTrue(
            "Wheel import must be available from Settings, not the primary Editor toolbar.",
            device.wait(
                Until.hasObject(By.desc("cpython.settings.install-wheel")),
                10_000L
            )
        )
        assertTrue(
            "PyPI installation must be available from Settings.",
            device.wait(
                Until.hasObject(By.desc("cpython.settings.install-pypi")),
                5_000L
            )
        )
        assertTrue(
            "Font preferences must be available from Settings.",
            device.wait(
                Until.hasObject(By.desc("cpython.settings.font-increase")),
                5_000L
            )
        )
    }
}
