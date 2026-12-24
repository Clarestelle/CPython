package org.clarestelle.cpython

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until

/**
 * Shared launch support for UI tests that must distinguish CPython failures
 * from the emulator's Pixel Launcher ANR dialog.
 */
internal object UiTestSupport {
    private const val TAG = "CPythonUiTestSupport"
    private const val LAUNCHER_ANR_TEXT = "Pixel Launcher isn't responding"

    fun launchMainActivityAndWait(
        context: Context,
        device: UiDevice,
        timeoutMs: Long = 20_000L
    ) {
        context.startActivity(
            Intent(context, MainActivity::class.java).addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            )
        )

        val deadline = SystemClock.uptimeMillis() + timeoutMs
        var recoveredLauncherAnr = false

        while (SystemClock.uptimeMillis() < deadline) {
            // Pixel Launcher ANR 是系統視窗；先恢復系統視窗，避免遮住已啟動的 CPython。
            val launcherAnr = device.findObject(By.textContains(LAUNCHER_ANR_TEXT))
            if (launcherAnr != null) {
                val waitButton = device.findObject(By.text("Wait"))
                check(waitButton != null) {
                    "Pixel Launcher ANR dialog appeared without a Wait action; " +
                        "current package=${device.currentPackageName}"
                }
                val message = "Detected Pixel Launcher ANR while launching CPython; selecting Wait."
                Log.w(TAG, message)
                System.out.println("WARNING: $message")
                waitButton.click()
                check(device.wait(Until.gone(By.textContains(LAUNCHER_ANR_TEXT)), 5_000L)) {
                    "Pixel Launcher ANR dialog did not close after selecting Wait."
                }
                recoveredLauncherAnr = true
                continue
            }

            val appTitle = device.findObject(By.text("CPython"))
            if (appTitle != null) {
                check(device.wait(Until.hasObject(By.pkg(context.packageName)), 5_000L)) {
                    "CPython title appeared without its application window; " +
                        "current package=${device.currentPackageName}"
                }
                if (recoveredLauncherAnr) {
                    Log.w(TAG, "Pixel Launcher ANR dialog was dismissed; CPython main screen is now visible.")
                }
                return
            }
            SystemClock.sleep(250L)
        }

        throw IllegalStateException(
            "CPython main screen did not appear within ${timeoutMs}ms; " +
                "current package=${device.currentPackageName}; " +
                "launcherAnrRecovered=$recoveredLauncherAnr"
        )
    }
}
