// SPDX-License-Identifier: GPL-3.0-or-later
package org.clarestelle.cpython

import android.view.View
import android.view.ViewGroup
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LicenseActivityInstrumentedTest {
    @Test
    fun settingsEntryOpensLegalPageAndBundledGplTextIsDisplayed() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val licenseText = context.assets.open(PROJECT_LICENSE_ASSET)
            .bufferedReader(Charsets.UTF_8)
            .use { it.readText() }

        assertTrue("Bundled GPL asset must be non-empty.", licenseText.isNotBlank())
        assertTrue(
            "Bundled GPL asset must contain the GNU GPL version 3 heading.",
            licenseText.startsWith("GNU GENERAL PUBLIC LICENSE") &&
                licenseText.contains("Version 3, 29 June 2007")
        )

        val device = UiDevice.getInstance(instrumentation)
        ActivityScenario.launch(SettingsActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val entry = findViewByContentDescription(
                    activity.window.decorView,
                    "cpython.settings.license"
                )
                assertNotNull("Settings must expose the legal and license entry.", entry)
                entry!!.performClick()
            }

            assertTrue(
                "Tapping the Settings license entry must open the legal page.",
                device.wait(Until.hasObject(By.desc(LICENSE_CONTENT_DESCRIPTION)), 5_000L)
            )
            val displayedLicense = device.findObject(By.desc(LICENSE_CONTENT_DESCRIPTION))
                ?.text.orEmpty()
            assertTrue(
                "Legal page must display the complete bundled GPL text.",
                displayedLicense.contains("GNU GENERAL PUBLIC LICENSE") &&
                    displayedLicense.contains("Version 3, 29 June 2007") &&
                    displayedLicense.contains("This program comes with ABSOLUTELY NO WARRANTY.")
            )
        }
    }

    private fun findViewByContentDescription(root: View, description: String): View? {
        if (root.contentDescription == description) return root
        if (root !is ViewGroup) return null
        for (index in 0 until root.childCount) {
            findViewByContentDescription(root.getChildAt(index), description)?.let { return it }
        }
        return null
    }

    private companion object {
        const val PROJECT_LICENSE_ASSET = "licenses/project/LICENSE"
        const val LICENSE_CONTENT_DESCRIPTION = "cpython.license.full-text"
    }
}
