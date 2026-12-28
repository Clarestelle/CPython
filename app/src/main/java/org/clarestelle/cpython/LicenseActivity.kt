// SPDX-License-Identifier: GPL-3.0-or-later
package org.clarestelle.cpython

import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toolbar

/**
 * Displays the project's GPL notice and the complete license bundled in the APK.
 */
class LicenseActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val licenseText = loadProjectLicense()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(android.graphics.Color.rgb(247, 244, 239))
        }
        val toolbar = Toolbar(this).apply {
            title = "法律與授權"
            subtitle = "CPython 專案開源授權"
            setTitleTextColor(android.graphics.Color.rgb(55, 47, 58))
            setSubtitleTextColor(android.graphics.Color.rgb(132, 121, 132))
            setBackgroundColor(android.graphics.Color.rgb(247, 244, 239))
            contentInsetStartWithNavigation = 0
            setNavigationIcon(android.R.drawable.ic_media_previous)
            setNavigationOnClickListener { finish() }
        }
        root.addView(toolbar, LinearLayout.LayoutParams(-1, dp(56)))

        val notice = buildString {
            append("CPython Android 專案原創程式碼依 GNU General Public License 第 3 版或更新版本（GPL-3.0-or-later）授權。")
            append("\n\n")
            append("Copyright (C) 2026 CPython Android project contributors")
            append("\n\n")
            append("This program comes with ABSOLUTELY NO WARRANTY.")
            append("\n")
            append("This is free software, and you are welcome to redistribute it under certain conditions.")
            append("\n\n")
            append("以下為隨 APK 一併提供的完整 GNU GPL 第 3 版授權條文。第三方元件仍依各自原始授權條款授權。")
            append("\n\n")
            append(licenseText)
        }
        val content = TextView(this).apply {
            contentDescription = "cpython.license.full-text"
            text = notice
            textSize = 13f
            setTextColor(android.graphics.Color.rgb(55, 47, 58))
            setLineSpacing(dp(3).toFloat(), 1.0f)
            setPadding(dp(16), dp(16), dp(16), dp(24))
            gravity = Gravity.TOP or Gravity.START
            setTextIsSelectable(true)
        }
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            addView(content, android.view.ViewGroup.LayoutParams(-1, -2))
        }
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
    }

    private fun loadProjectLicense(): String {
        val text = assets.open(PROJECT_LICENSE_ASSET).bufferedReader(Charsets.UTF_8).use { it.readText() }
        check(text.isNotBlank()) {
            "Bundled project license asset is empty: $PROJECT_LICENSE_ASSET"
        }
        check(text.startsWith("GNU GENERAL PUBLIC LICENSE") && text.contains("Version 3, 29 June 2007")) {
            "Bundled project license asset is not the expected GNU GPL version 3 text: $PROJECT_LICENSE_ASSET"
        }
        return text
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private companion object {
        const val PROJECT_LICENSE_ASSET = "licenses/project/LICENSE"
    }
}
