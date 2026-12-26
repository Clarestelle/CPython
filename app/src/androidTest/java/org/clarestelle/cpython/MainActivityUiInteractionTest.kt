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
        val editorSurface = requireNotNull(
            device.wait(Until.findObject(By.desc("cpython.editor.surface")), 10_000L)
        ) { "Editor surface was not found." }
        val documentTabs = requireNotNull(
            device.wait(Until.findObject(By.desc("cpython.editor.document-tabs")), 10_000L)
        ) { "Document tabs were not embedded in the Editor surface." }
        assertTrue(
            "Document tabs must be contained within the Editor surface, not a separate history panel.",
            documentTabs.visibleBounds.left >= editorSurface.visibleBounds.left &&
                documentTabs.visibleBounds.right <= editorSurface.visibleBounds.right &&
                documentTabs.visibleBounds.top >= editorSurface.visibleBounds.top &&
                documentTabs.visibleBounds.bottom <= editorSurface.visibleBounds.bottom
        )
        assertTrue(
            "The active main.py document must appear as an Editor tab.",
            device.wait(Until.hasObject(By.desc("cpython.editor.tab.main.py")), 5_000L)
        )
        assertTrue(
            "New document must be placed in the secondary action row.",
            newDocument.visibleBounds.centerY() == secondaryRow.visibleBounds.centerY()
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
        val createdDocumentTab = requireNotNull(
            device.wait(Until.findObject(By.desc("cpython.editor.tab.dialog_sample.py")), 5_000L)
        ) { "The newly created document was not added to the Editor tabs." }
        val mainDocumentTab = requireNotNull(
            device.wait(Until.findObject(By.desc("cpython.editor.tab.main.py")), 5_000L)
        ) { "The previous main.py document was not retained as an Editor tab." }
        editor.setText("print('TAB_CONTENT_RESTORED')")
        mainDocumentTab.click()
        assertTrue(
            "Selecting the previous document must update the active filename.",
            activeDocument.text == "main.py"
        )
        createdDocumentTab.click()
        assertTrue(
            "Selecting the created document must restore its active filename.",
            activeDocument.text == "dialog_sample.py"
        )
        assertTrue(
            "Switching tabs must restore the document's own editor content.",
            editor.text == "print('TAB_CONTENT_RESTORED')"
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
            "Settings and Run must share the primary action row.",
            settings.visibleBounds.centerY() == run.visibleBounds.centerY()
        )
        assertTrue(
            "File and Terminal actions must be on a separate lower row.",
            secondaryRow.visibleBounds.top >= primaryRow.visibleBounds.bottom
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
        assertTrue(
            "Editor controls must not be attached to the independent Terminal screen.",
            device.wait(Until.gone(By.desc("cpython.editor")), 2_000L)
        )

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
