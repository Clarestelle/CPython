package org.clarestelle.cpython

import android.app.Activity
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.inputmethod.InputType
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.clarestelle.cpython.api.PythonExecutionResult

/** Native Android host for editing and executing source in the embedded Official CPython runtime. */
class MainActivity : Activity() {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var activityDestroyed = false
    private lateinit var statusView: TextView
    private lateinit var sourceEditor: EditText
    private lateinit var runButton: Button
    private lateinit var outputView: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildContent()
        initializeRuntime()
    }

    private fun buildContent() {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(18))
        }

        val title = TextView(this).apply {
            text = getString(R.string.app_name)
            textSize = 25f
        }
        content.addView(title, matchWrap())

        statusView = TextView(this).apply {
            text = getString(R.string.runtime_initializing)
            textSize = 14f
            setPadding(0, dp(8), 0, dp(14))
        }
        content.addView(statusView, matchWrap())

        sourceEditor = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            gravity = Gravity.TOP or Gravity.START
            typeface = Typeface.MONOSPACE
            textSize = 14f
            setPadding(dp(12), dp(12), dp(12), dp(12))
            setText(getString(R.string.python_sample))
            hint = getString(R.string.code_editor_hint)
        }
        content.addView(
            sourceEditor,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(220))
        )

        runButton = Button(this).apply {
            text = getString(R.string.run_python)
            isEnabled = false
            setOnClickListener { executeSource() }
        }
        content.addView(runButton, matchWrap())

        val outputTitle = TextView(this).apply {
            text = getString(R.string.output_title)
            textSize = 16f
            setPadding(0, dp(14), 0, dp(6))
        }
        content.addView(outputTitle, matchWrap())

        outputView = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 13f
            text = getString(R.string.output_placeholder)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        val outputScroll = ScrollView(this).apply {
            isFillViewport = true
            addView(outputView)
        }
        content.addView(
            outputScroll,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        )

        setContentView(content)
    }

    private fun initializeRuntime() {
        val app = application as CpythonApplication
        app.runtimeExecutor.execute {
            val result = runCatching { app.ensureRuntime() }
            mainHandler.post {
                if (activityDestroyed) return@post
                result.onSuccess { snapshot ->
                    val runtimeId = snapshot.runtimeId ?: "Official CPython"
                    statusView.text = getString(R.string.runtime_ready, runtimeId)
                    runButton.isEnabled = true
                }.onFailure { failure ->
                    statusView.text = getString(
                        R.string.runtime_initialization_failed,
                        failure.message ?: failure.javaClass.simpleName
                    )
                    outputView.text = failure.stackTraceToString()
                    runButton.isEnabled = false
                }
            }
        }
    }

    private fun executeSource() {
        val source = sourceEditor.text.toString()
        if (source.isBlank()) {
            outputView.text = getString(R.string.code_editor_hint)
            return
        }

        runButton.isEnabled = false
        statusView.text = getString(R.string.runtime_executing)
        val app = application as CpythonApplication
        app.runtimeExecutor.execute {
            val result = runCatching { app.executePython(source) }
            mainHandler.post {
                if (activityDestroyed) return@post
                runButton.isEnabled = true
                result.onSuccess(::renderExecutionResult).onFailure { failure ->
                    statusView.text = getString(
                        R.string.runtime_execution_failed,
                        failure.message ?: failure.javaClass.simpleName
                    )
                    outputView.text = failure.stackTraceToString()
                }
            }
        }
    }

    private fun renderExecutionResult(result: PythonExecutionResult) {
        statusView.text = if (result.exitCode == 0) {
            getString(R.string.runtime_execution_succeeded, result.durationMillis)
        } else {
            getString(R.string.runtime_execution_failed, result.exitCode.toString())
        }
        outputView.text = buildString {
            if (result.standardOutput.isNotEmpty()) append(result.standardOutput)
            if (result.standardError.isNotEmpty()) {
                if (isNotEmpty()) append("\n")
                append(getString(R.string.stderr_label))
                append("\n")
                append(result.standardError)
            }
            if (isEmpty()) append(getString(R.string.output_empty))
            append("\n")
            append(getString(R.string.exit_code_label, result.exitCode))
        }
    }

    private fun matchWrap() =
        LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        activityDestroyed = true
        super.onDestroy()
    }
}
