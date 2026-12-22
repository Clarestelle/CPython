package org.clarestelle.cpython

import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView

/**
 * CPython Android application entry point.
 *
 * This first host screen intentionally reports the integration state honestly:
 * the Android app shell exists, while concrete Python runtimes are added in
 * their own modules in later steps.
 */
class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(24), dp(24), dp(24), dp(24))
        }

        val title = TextView(this).apply {
            text = getString(R.string.app_name)
            textSize = 28f
            gravity = Gravity.CENTER
        }

        val description = TextView(this).apply {
            text = getString(R.string.runtime_status)
            textSize = 16f
            gravity = Gravity.CENTER
            setPadding(0, dp(16), 0, 0)
        }

        content.addView(title)
        content.addView(description)
        setContentView(content)
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()
}
