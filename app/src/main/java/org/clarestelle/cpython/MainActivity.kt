package org.clarestelle.cpython

import android.app.Activity
import android.content.Intent
import android.database.Cursor
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.util.Log
import android.view.Gravity
import android.text.InputType
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.clarestelle.cpython.api.PythonExecutionResult
import org.clarestelle.cpython.packages.AndroidWheelInstaller
import org.clarestelle.cpython.packages.WheelInstallResult
import java.io.File
import java.util.UUID

/** Native Android host for editing, executing source, and installing local wheels. */
class MainActivity : Activity() {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var activityDestroyed = false
    private lateinit var statusView: TextView
    private lateinit var sourceEditor: EditText
    private lateinit var runButton: Button
    private lateinit var installWheelButton: Button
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

        installWheelButton = Button(this).apply {
            text = getString(R.string.install_wheel)
            isEnabled = false
            setOnClickListener { openWheelPicker() }
        }
        content.addView(installWheelButton, matchWrap())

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
                    installWheelButton.isEnabled = true
                }.onFailure { failure ->
                    statusView.text = getString(
                        R.string.runtime_initialization_failed,
                        failure.message ?: failure.javaClass.simpleName
                    )
                    outputView.text = failure.stackTraceToString()
                    runButton.isEnabled = false
                    installWheelButton.isEnabled = false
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
        installWheelButton.isEnabled = false
        statusView.text = getString(R.string.runtime_executing)
        val app = application as CpythonApplication
        app.runtimeExecutor.execute {
            val result = runCatching { app.executePython(source) }
            mainHandler.post {
                if (activityDestroyed) return@post
                runButton.isEnabled = true
                installWheelButton.isEnabled = true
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

    /** 使用系統文件選擇器，不要求廣泛儲存空間權限。 */
    private fun openWheelPicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        try {
            startActivityForResult(intent, REQUEST_PICK_WHEEL)
        } catch (failure: Exception) {
            Log.e(TAG, "Unable to open the Android document picker.", failure)
            statusView.text = getString(
                R.string.wheel_picker_failed,
                failure.message ?: failure.javaClass.simpleName
            )
            outputView.text = failure.stackTraceToString()
        }
    }

    @Deprecated("Uses the platform Activity result callback to avoid adding another UI dependency.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_PICK_WHEEL || resultCode != RESULT_OK) return
        val uri = data?.data
        if (uri == null) {
            statusView.text = getString(R.string.wheel_selection_failed)
            return
        }
        installWheelFromUri(uri)
    }

    /** 在背景執行緒把 SAF URI 複製成 Installer 可讀取的真實檔案。 */
    private fun installWheelFromUri(uri: Uri) {
        runButton.isEnabled = false
        installWheelButton.isEnabled = false
        statusView.text = getString(R.string.wheel_installing)
        outputView.text = getString(R.string.wheel_install_wait)

        val app = application as CpythonApplication
        app.runtimeExecutor.execute {
            val temporaryDirectory = File(cacheDir, "wheel-import-${UUID.randomUUID()}")
            val result = runCatching {
                check(temporaryDirectory.mkdirs()) {
                    "Unable to create wheel import directory: ${temporaryDirectory.absolutePath}"
                }

                val displayName = queryDisplayName(uri)
                require(
                    displayName.endsWith(".whl", ignoreCase = true) &&
                        !displayName.contains('/') &&
                        !displayName.contains('\\')
                ) {
                    "Selected file is not a valid .whl filename: $displayName"
                }

                val wheelFile = File(temporaryDirectory, displayName)
                val input = contentResolver.openInputStream(uri)
                    ?: throw IllegalStateException("Unable to open selected wheel URI: $uri")
                input.use { source ->
                    wheelFile.outputStream().use { destination ->
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        var copiedBytes = 0L
                        while (true) {
                            val count = source.read(buffer)
                            if (count < 0) break
                            require(
                                copiedBytes <= AndroidWheelInstaller.MAX_ARCHIVE_BYTES - count.toLong()
                            ) {
                                "Wheel archive exceeds the maximum compressed size of " +
                                    "${AndroidWheelInstaller.MAX_ARCHIVE_BYTES} bytes."
                            }
                            destination.write(buffer, 0, count)
                            copiedBytes += count
                        }
                    }
                }
                require(
                    wheelFile.isFile &&
                        wheelFile.length() > 0L &&
                        wheelFile.length() <= AndroidWheelInstaller.MAX_ARCHIVE_BYTES
                ) {
                    "Copied wheel file is missing, empty, or exceeds the maximum size: ${wheelFile.absolutePath}"
                }

                app.packageService.installWheel(wheelFile)
            }

            // 安裝成功或失敗都清除 App 私有暫存，不影響已安裝的套件。
            runCatching {
                if (temporaryDirectory.exists() && !temporaryDirectory.deleteRecursively()) {
                    throw IllegalStateException(
                        "Unable to remove temporary wheel directory: ${temporaryDirectory.absolutePath}"
                    )
                }
            }.onFailure { cleanupFailure ->
                Log.w(TAG, "Wheel import temporary-file cleanup failed.", cleanupFailure)
            }

            mainHandler.post {
                if (activityDestroyed) return@post
                runButton.isEnabled = true
                installWheelButton.isEnabled = true
                result.onSuccess(::renderWheelInstallResult).onFailure { failure ->
                    Log.e(TAG, "Local wheel installation failed.", failure)
                    statusView.text = getString(
                        R.string.wheel_install_failed,
                        failure.message ?: failure.javaClass.simpleName
                    )
                    outputView.text = failure.stackTraceToString()
                }
            }
        }
    }

    private fun queryDisplayName(uri: Uri): String {
        val projection = arrayOf(OpenableColumns.DISPLAY_NAME)
        val displayName = contentResolver.query(uri, projection, null, null, null)?.use { cursor: Cursor ->
            val nameColumn = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (nameColumn >= 0 && cursor.moveToFirst()) cursor.getString(nameColumn) else null
        }
        return displayName?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("The selected document provider did not supply a filename.")
    }

    private fun renderWheelInstallResult(result: WheelInstallResult) {
        statusView.text = getString(
            R.string.wheel_install_succeeded,
            result.distribution,
            result.version
        )
        outputView.text = getString(
            R.string.wheel_install_summary,
            result.installedFiles,
            result.alreadyPresentFiles
        )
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

    companion object {
        private const val TAG = "CPythonWheelUI"
        private const val REQUEST_PICK_WHEEL = 4101
    }
}
