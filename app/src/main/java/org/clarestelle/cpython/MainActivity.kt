package org.clarestelle.cpython

import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.text.InputType
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.clarestelle.cpython.api.PythonExecutionResult

/** Native Android host for editing, executing source, and installing local wheels. */
class MainActivity : Activity() {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val activityStateStore by lazy { ActivityStateStore(filesDir) }
    private var activityDestroyed = false
    private var runtimeReady = false
    private var executionRunning = false
    private var wheelInstallSubscription: AutoCloseable? = null
    private var activityStateRestored = false
    private lateinit var statusView: TextView
    private lateinit var sourceEditor: EditText
    private lateinit var runButton: Button
    private lateinit var installWheelButton: Button
    private lateinit var outputView: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildContent()
        if (savedInstanceState?.getBoolean(STATE_FILE_SAVED, false) == true) {
            try {
                val snapshot = activityStateStore.restore()
                if (snapshot != null) {
                    activityStateRestored = true
                    sourceEditor.setText(snapshot.source)
                    outputView.text = snapshot.output
                    statusView.text = snapshot.status
                } else {
                    Log.w(TAG, "Activity state restore was requested, but no saved state file exists.")
                }
            } catch (failure: Exception) {
                Log.e(TAG, "Unable to restore Activity state from the private state file.", failure)
                runCatching { activityStateStore.clear() }
                    .onFailure { cleanupFailure ->
                        Log.e(TAG, "Unable to remove the invalid Activity state file.", cleanupFailure)
                    }
            }
        }
        initializeRuntime()
    }

    override fun onStart() {
        super.onStart()
        val app = application as CpythonApplication
        val currentSnapshot = app.wheelInstallCoordinator.currentSnapshot()
        val restoredWheelInstallWasActive =
            activityStateRestored && statusView.text.toString() == getString(R.string.wheel_installing)
        val emitCurrentSnapshot =
            !activityStateRestored || restoredWheelInstallWasActive ||
                currentSnapshot.status == WheelInstallStatus.INSTALLING
        activityStateRestored = false
        // 已還原的畫面優先保留；若保存時仍在安裝，則同步目前快照以接上完成結果。
        wheelInstallSubscription = app.wheelInstallCoordinator.observe(
            ::renderWheelInstallSnapshot,
            emitCurrent = emitCurrentSnapshot
        )
    }

    override fun onStop() {
        wheelInstallSubscription?.close()
        wheelInstallSubscription = null
        super.onStop()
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
            // 文字狀態由 ActivityStateStore 保存，避免大型內容再次進入 Android Bundle。
            isSaveEnabled = false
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
            contentDescription = "cpython.run"
            isEnabled = false
            setOnClickListener { if (executionRunning) cancelSource() else executeSource() }
        }
        content.addView(runButton, matchWrap())

        installWheelButton = Button(this).apply {
            text = getString(R.string.install_wheel)
            // 穩定的無障礙識別名稱，避免測試依賴畫面翻譯文字。
            contentDescription = "cpython.install-wheel"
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
            // 輸出文字同樣由 ActivityStateStore 管理，不使用 View hierarchy 自動保存。
            isSaveEnabled = false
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

        // 保留既有 Runtime／編輯／執行／Wheel 流程，只替換工作區外層視覺框架。
        setContentView(buildWorkspaceShell(content))
    }

    private fun buildWorkspaceShell(workspaceContent: LinearLayout): LinearLayout {
        // 先保留既有 View 實例，再重新組織容器；不重新建立或替換任何功能控制項。
        // buildContent 的最後兩個子元件依序是輸出標題與輸出 ScrollView。
        val outputTitle = workspaceContent.getChildAt(5) as TextView
        val outputScroll = workspaceContent.getChildAt(6) as ScrollView
        workspaceContent.removeAllViews()

        val backgroundColor = android.graphics.Color.rgb(247, 244, 239)
        val surfaceColor = android.graphics.Color.rgb(255, 254, 251)
        val inkColor = android.graphics.Color.rgb(55, 47, 58)
        val mutedColor = android.graphics.Color.rgb(132, 121, 132)
        val accentColor = android.graphics.Color.rgb(105, 82, 119)
        val accentSoftColor = android.graphics.Color.rgb(239, 232, 243)
        val editorColor = android.graphics.Color.rgb(249, 247, 250)
        val borderColor = android.graphics.Color.rgb(232, 224, 234)
        val outputColor = android.graphics.Color.rgb(249, 247, 244)
        val wideLayout = resources.configuration.screenWidthDp >= 600

        fun roundedSurface(fill: Int, stroke: Int, radius: Int = 22) =
            android.graphics.drawable.GradientDrawable().apply {
                setColor(fill)
                cornerRadius = dp(radius).toFloat()
                setStroke(dp(1), stroke)
            }

        fun sectionLabel(text: String, color: Int, size: Float, medium: Boolean = false) =
            TextView(this).apply {
                this.text = text
                textSize = size
                setTextColor(color)
                if (medium) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            }

        // 頂部品牌列：狀態仍使用原本 statusView，Runtime 回報流程不變。
        val shell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(backgroundColor)
            setPadding(dp(20), dp(16), dp(20), dp(16))
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(18))
        }
        val brandMark = TextView(this).apply {
            text = "Py"
            textSize = 19f
            setTextColor(android.graphics.Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            gravity = Gravity.CENTER
            background = roundedSurface(accentColor, accentColor, 16)
        }
        header.addView(
            brandMark,
            LinearLayout.LayoutParams(dp(48), dp(48)).apply {
                rightMargin = dp(12)
            }
        )

        val brandText = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
        }
        brandText.addView(
            sectionLabel("CPython", inkColor, 24f, medium = true),
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )
        brandText.addView(
            sectionLabel("Python 開發工作台 · Official CPython 3.15.3", mutedColor, 11f),
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )
        header.addView(
            brandText,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )

        statusView.apply {
            textSize = 11f
            setTextColor(android.graphics.Color.rgb(72, 99, 79))
            gravity = Gravity.CENTER
            maxLines = 2
            setPadding(dp(11), dp(9), dp(11), dp(9))
            background = roundedSurface(
                android.graphics.Color.rgb(237, 244, 237),
                android.graphics.Color.rgb(220, 232, 220),
                14
            )
        }
        header.addView(
            statusView,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                leftMargin = dp(8)
            }
        )
        shell.addView(header, matchWrap())

        // 編輯器卡片：原本 EditText 與按鈕事件完整保留，只調整容器與外觀。
        val editorCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedSurface(surfaceColor, borderColor, 24)
            setPadding(dp(16), dp(16), dp(16), dp(16))
            clipToOutline = true
            elevation = dp(2).toFloat()
        }
        val editorHeading = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, dp(12))
        }
        editorHeading.addView(
            sectionLabel("程式編輯器", inkColor, 17f, medium = true),
            matchWrap()
        )
        editorHeading.addView(
            sectionLabel("撰寫程式，使用下方工具執行或安裝套件", mutedColor, 11f),
            matchWrap()
        )
        editorCard.addView(editorHeading, matchWrap())

        sourceEditor.apply {
            textSize = 14f
            setTextColor(inkColor)
            setHintTextColor(mutedColor)
            setPadding(dp(15), dp(15), dp(15), dp(15))
            background = roundedSurface(editorColor, borderColor, 16)
            gravity = Gravity.TOP or Gravity.START
            minHeight = dp(150)
        }
        editorCard.addView(
            sourceEditor,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            ).apply {
                bottomMargin = dp(14)
            }
        )

        val actionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        runButton.apply {
            textSize = 14f
            isAllCaps = false
            setTextColor(android.graphics.Color.WHITE)
            background = roundedSurface(accentColor, accentColor, 15)
            elevation = dp(2).toFloat()
            minHeight = dp(50)
        }
        actionRow.addView(
            runButton,
            LinearLayout.LayoutParams(0, dp(50), 1f).apply {
                rightMargin = dp(8)
            }
        )

        installWheelButton.apply {
            textSize = 13f
            isAllCaps = false
            setTextColor(accentColor)
            background = roundedSurface(accentSoftColor, borderColor, 15)
            elevation = 0f
            minHeight = dp(50)
        }
        actionRow.addView(
            installWheelButton,
            LinearLayout.LayoutParams(0, dp(50), 1f).apply {
                leftMargin = dp(8)
            }
        )
        editorCard.addView(actionRow, matchWrap())

        // 輸出卡片：保留原本 ScrollView 與 outputView，讓長輸出仍可捲動。
        val outputCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedSurface(surfaceColor, borderColor, 24)
            setPadding(dp(16), dp(16), dp(16), dp(16))
            clipToOutline = true
            elevation = dp(2).toFloat()
        }
        val outputHeading = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, dp(12))
        }
        outputTitle.apply {
            textSize = 17f
            setTextColor(inkColor)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(0, 0, 0, dp(3))
        }
        outputHeading.addView(outputTitle, matchWrap())
        outputHeading.addView(
            sectionLabel("Python 標準輸出與錯誤訊息", mutedColor, 11f),
            matchWrap()
        )
        outputCard.addView(outputHeading, matchWrap())

        outputView.apply {
            textSize = 12f
            setTextColor(android.graphics.Color.rgb(69, 63, 72))
            setPadding(dp(14), dp(14), dp(14), dp(14))
            background = roundedSurface(outputColor, borderColor, 16)
        }
        outputScroll.apply {
            isFillViewport = true
            clipToPadding = false
            background = null
        }
        outputCard.addView(
            outputScroll,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        )

        // 手機採上下分區；平板／寬螢幕採左右分欄，避免單一長表單佔滿畫面。
        val workspace = LinearLayout(this).apply {
            orientation = if (wideLayout) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        }
        if (wideLayout) {
            workspace.addView(
                editorCard,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1.12f).apply {
                    rightMargin = dp(10)
                }
            )
            workspace.addView(
                outputCard,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 0.88f).apply {
                    leftMargin = dp(10)
                }
            )
        } else {
            workspace.addView(
                editorCard,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    0,
                    1.15f
                ).apply {
                    bottomMargin = dp(12)
                }
            )
            workspace.addView(
                outputCard,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    0,
                    0.85f
                ).apply {
                    topMargin = dp(12)
                }
            )
        }
        shell.addView(
            workspace,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        )
        return shell
    }

    private fun initializeRuntime() {
        val app = application as CpythonApplication
        app.runtimeExecutor.execute {
            val result = runCatching { app.ensureRuntime() }
            mainHandler.post {
                if (activityDestroyed) return@post
                result.onSuccess { snapshot ->
                    val runtimeId = snapshot.runtimeId ?: "Official CPython"
                    runtimeReady = true
                    statusView.text = getString(R.string.runtime_ready, runtimeId)
                    updateActionButtons()
                }.onFailure { failure ->
                    statusView.text = getString(
                        R.string.runtime_initialization_failed,
                        failure.message ?: failure.javaClass.simpleName
                    )
                    outputView.text = failure.stackTraceToString()
                    runtimeReady = false
                    updateActionButtons()
                }
            }
        }
    }

    private fun cancelSource() {
        val app = application as CpythonApplication
        if (app.cancelPythonExecution()) {
            statusView.text = getString(R.string.runtime_cancel_requested)
        } else {
            statusView.text = getString(R.string.runtime_cancel_unavailable)
        }
    }

    private fun executeSource() {
        val source = sourceEditor.text.toString()
        if (source.isBlank()) {
            outputView.text = getString(R.string.code_editor_hint)
            return
        }

        executionRunning = true
        updateActionButtons()
        statusView.text = getString(R.string.runtime_executing)
        val app = application as CpythonApplication
        app.runtimeExecutor.execute {
            val result = runCatching { app.executePython(source) }
            mainHandler.post {
                if (activityDestroyed) return@post
                executionRunning = false
                updateActionButtons()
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
        if (requestCode != REQUEST_PICK_WHEEL) return
        if (resultCode == RESULT_CANCELED) {
            statusView.text = getString(R.string.wheel_selection_cancelled)
            return
        }
        if (resultCode != RESULT_OK) {
            statusView.text = getString(R.string.wheel_selection_failed)
            return
        }
        val uri = data?.data
        if (uri == null) {
            statusView.text = getString(R.string.wheel_selection_failed)
            return
        }
        installWheelFromUri(uri)
    }

    /** 將安裝工作交給 Application 管理，避免 Activity 重建時遺失結果。 */
    private fun installWheelFromUri(uri: Uri) {
        val app = application as CpythonApplication
        try {
            val started = app.wheelInstallCoordinator.start(uri)
            if (!started) {
                statusView.text = getString(R.string.wheel_install_already_running)
            } else {
                updateActionButtons()
            }
        } catch (failure: Exception) {
            Log.e(TAG, "Unable to start local wheel installation.", failure)
            statusView.text = getString(
                R.string.wheel_install_failed,
                failure.message ?: failure.javaClass.simpleName
            )
            outputView.text = failure.stackTraceToString()
        }
    }

    private fun renderWheelInstallSnapshot(snapshot: WheelInstallSnapshot) {
        when (snapshot.status) {
            WheelInstallStatus.IDLE -> Unit
            WheelInstallStatus.INSTALLING -> {
                statusView.text = getString(R.string.wheel_installing)
                outputView.text = getString(R.string.wheel_install_wait)
            }
            WheelInstallStatus.SUCCEEDED -> {
                val result = snapshot.result ?: return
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
            WheelInstallStatus.FAILED -> {
                statusView.text = getString(
                    R.string.wheel_install_failed,
                    snapshot.errorMessage ?: getString(R.string.unknown_error)
                )
                outputView.text = snapshot.errorStackTrace.orEmpty()
            }
            WheelInstallStatus.INTERRUPTED -> {
                statusView.text = getString(R.string.wheel_install_interrupted)
                outputView.text = getString(
                    R.string.wheel_install_interrupted_detail,
                    snapshot.errorMessage.orEmpty()
                )
            }
        }
        updateActionButtons()
    }

    private fun updateActionButtons() {
        val app = application as CpythonApplication
        val installing = app.wheelInstallCoordinator.currentSnapshot().status == WheelInstallStatus.INSTALLING
        runButton.isEnabled = runtimeReady && !installing
        runButton.text = getString(if (executionRunning) R.string.cancel_python else R.string.run_python)
        installWheelButton.isEnabled = runtimeReady && !executionRunning && !installing
    }

    override fun onSaveInstanceState(outState: Bundle) {
        try {
            // 大型文字寫入 App 私有檔案；Bundle 僅攜帶小型恢復標記。
            activityStateStore.save(
                source = sourceEditor.text.toString(),
                output = outputView.text.toString(),
                status = statusView.text.toString()
            )
            outState.putBoolean(STATE_FILE_SAVED, true)
        } catch (failure: Exception) {
            Log.e(TAG, "Unable to persist Activity state outside the Bundle.", failure)
            outState.putBoolean(STATE_FILE_SAVED, false)
        }
        super.onSaveInstanceState(outState)
    }

    private fun renderExecutionResult(result: PythonExecutionResult) {
        statusView.text = if (result.wasCancelled) {
            getString(R.string.runtime_execution_cancelled, result.durationMillis)
        } else if (result.exitCode == 0) {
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
        private const val STATE_FILE_SAVED = "activity_state_file_saved"
    }
}