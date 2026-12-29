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
        val cpythonLicense = context.assets.open(CPYTHON_LICENSE_ASSET)
            .bufferedReader(Charsets.UTF_8)
            .use { it.readText() }
        val ffmpegLicense = context.assets.open(FFMPEG_LICENSE_ASSET)
            .bufferedReader(Charsets.UTF_8)
            .use { it.readText() }
        val ffmpegFullLicense = context.assets.open(FFMPEG_FULL_LICENSE_ASSET)
            .bufferedReader(Charsets.UTF_8)
            .use { it.readText() }
        val pluginLicense = context.assets.open(CYCLONEDX_LICENSE_ASSET)
            .bufferedReader(Charsets.UTF_8)
            .use { it.readText() }
        val opensslLicense = context.assets.open(OPENSSL_LICENSE_ASSET)
            .bufferedReader(Charsets.UTF_8)
            .use { it.readText() }
        val sqliteNotice = context.assets.open(SQLITE_NOTICE_ASSET)
            .bufferedReader(Charsets.UTF_8)
            .use { it.readText() }
        assertTrue("CPython PSF license must be present.", cpythonLicense.contains("Python Software Foundation License Version 2", ignoreCase = true))
        assertTrue("FFmpeg license summary must be present.", ffmpegLicense.contains("GNU Lesser General Public License", ignoreCase = true))
        assertTrue("FFmpeg LGPL full text must be present.", ffmpegFullLicense.contains("GNU LESSER GENERAL PUBLIC LICENSE"))
        assertTrue("CycloneDX Apache license must be present.", pluginLicense.contains("Apache License"))
        assertTrue("OpenSSL Apache license must be present.", opensslLicense.contains("Apache License") && opensslLicense.contains("Version 2.0"))
        assertTrue("SQLite Public Domain notice must be present.", sqliteNotice.contains("SQLite Is Public Domain") && sqliteNotice.contains("Public Domain"))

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
            assertTrue("Legal page must display the CPython PSF license.", displayedLicense.contains("Python Software Foundation License Version 2", ignoreCase = true))
            assertTrue("Legal page must display the FFmpeg LGPL license.", displayedLicense.contains("GNU LESSER GENERAL PUBLIC LICENSE"))
            assertTrue("Legal page must display the CycloneDX Apache license.", displayedLicense.contains("Apache License"))
            assertTrue("Legal page must display the OpenSSL Apache license.", displayedLicense.contains("OpenSSL 3.5.10") && displayedLicense.contains("Version 2.0"))
            assertTrue("Legal page must display the SQLite Public Domain notice.", displayedLicense.contains("SQLite Is Public Domain"))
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
        const val CPYTHON_LICENSE_ASSET = "licenses/cpython-3.15.3/LICENSE"
        const val FFMPEG_LICENSE_ASSET = "licenses/ffmpeg-9.1/LICENSE.md"
        const val FFMPEG_FULL_LICENSE_ASSET = "licenses/ffmpeg-9.1/COPYING.LGPLv2.1"
        const val CYCLONEDX_LICENSE_ASSET = "licenses/cyclonedx-gradle-plugin/LICENSE"
        const val OPENSSL_LICENSE_ASSET = "licenses/openssl-3.5.10/LICENSE.txt"
        const val SQLITE_NOTICE_ASSET = "licenses/sqlite/LICENSE.md"
        const val LICENSE_CONTENT_DESCRIPTION = "cpython.license.full-text"
    }
}
