package org.clarestelle.cpython

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Button
import android.widget.EditText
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
    private var terminalSubscription: AutoCloseable? = null
    private var lastRenderedTerminalOutput = ""
    private var activityStateRestored = false
    private lateinit var statusView: TextView
    private lateinit var sourceEditor: EditText
    private lateinit var runButton: Button
    private lateinit var installWheelButton: Button
    private lateinit var terminalStatusView: TextView
    private lateinit var terminalOutputView: TerminalTextView
    private lateinit var terminalCommandInput: EditText
    private lateinit var sendTerminalCommandButton: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildContent()
        if (savedInstanceState?.getBoolean(STATE_FILE_SAVED, false) == true) {
            try {
                val snapshot = activityStateStore.restore()
                if (snapshot != null) {
                    activityStateRestored = true
                    sourceEditor.setText(snapshot.source)
                    if (snapshot.output.isNotBlank()) {
                        (application as CpythonApplication).terminalSessionCoordinator.importLegacyOutput(snapshot.output)
                    }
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
        terminalSubscription?.close()
        terminalSubscription = app.terminalSessionCoordinator.observe(::renderTerminalSnapshot)
        app.terminalSessionCoordinator.start()
    }

    override fun onStop() {
        wheelInstallSubscription?.close()
        wheelInstallSubscription = null
        terminalSubscription?.close()
        terminalSubscription = null
        runCatching { (application as CpythonApplication).terminalSessionCoordinator.persist() }
            .onFailure { failure -> Log.e(TAG, "Unable to persist shared Terminal output.", failure) }
        super.onStop()
    }

    private fun buildContent() {
        // 主工作區同時保留 Editor 與 Terminal；手機切換、平板橫向並列。
        val app = application as CpythonApplication
        val views = WorkspaceViewFactory(this).create(
            onRunClick = {
                if (executionRunning) cancelSource() else executeSource()
            },
            onInstallWheelClick = ::openWheelPicker,
            onTerminalCommand = { command ->
                if (app.terminalSessionCoordinator.sendCommand(command)) {
                    terminalCommandInput.text.clear()
                } else {
                    terminalStatusView.text = "Shell 尚未就緒，命令未送出。"
                }
            },
            onSaveFileClick = ::saveFilePicker,
            onOpenFileClick = ::openFilePicker,
            onInstallPackage = ::installPackageFromPyPi,
            onClearOutput = app.terminalSessionCoordinator::clearOutput
        )
        statusView = views.statusView
        sourceEditor = views.sourceEditor
        runButton = views.runButton
        installWheelButton = views.installWheelButton
        terminalStatusView = views.terminalStatusView
        terminalOutputView = views.outputView
        terminalCommandInput = views.terminalCommandInput
        sendTerminalCommandButton = views.sendTerminalCommandButton
        setContentView(views.root)
    }

    private fun renderTerminalSnapshot(snapshot: TerminalSessionSnapshot) {
        if (!::terminalOutputView.isInitialized) return
        if (snapshot.output.startsWith(lastRenderedTerminalOutput)) {
            val appended = snapshot.output.substring(lastRenderedTerminalOutput.length)
            if (appended.isNotEmpty()) terminalOutputView.appendTerminalText(appended)
        } else {
            terminalOutputView.replaceTerminalText(snapshot.output)
        }
        lastRenderedTerminalOutput = snapshot.output
        terminalStatusView.text = snapshot.status
        sendTerminalCommandButton.isEnabled = snapshot.ready
        val parent = terminalOutputView.parent as? android.widget.ScrollView
        parent?.post { parent.fullScroll(android.view.View.FOCUS_DOWN) }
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
                    Log.e(TAG, "Official CPython Runtime initialization failed.", failure)
                    statusView.text = getString(
                        R.string.runtime_initialization_failed,
                        failure.message ?: failure.javaClass.simpleName
                    )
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
            statusView.text = getString(R.string.code_editor_hint)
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
                    Log.e(TAG, "Python source execution failed.", failure)
                    statusView.text = getString(
                        R.string.runtime_execution_failed,
                        failure.message ?: failure.javaClass.simpleName
                    )
                    app.terminalSessionCoordinator.appendPythonOutput(
                        "[Python 執行例外]\n${failure.stackTraceToString()}\n"
                    )
                }
            }
        }
    }

    private fun installPackageFromPyPi(name: String) {
        statusView.text = "正在從 PyPI 安裝 $name …"
        val app = application as CpythonApplication
        app.runtimeExecutor.execute {
            val result = runCatching {
                val client = org.clarestelle.cpython.packages.PyPiJsonClient()
                val project = client.getProject(name)
                val requirement = org.clarestelle.cpython.packages.PythonRequirementParser.parse(name)
                val abi = android.os.Build.SUPPORTED_ABIS.first { it == "arm64-v8a" || it == "x86_64" }
                val target = org.clarestelle.cpython.packages.AndroidWheelTarget(
                    pythonVersion = "3.15.3",
                    abi = abi,
                    minAndroidApi = android.os.Build.VERSION.SDK_INT,
                    runtimeHome = java.io.File(filesDir, "runtime"),
                    sitePackages = java.io.File(filesDir, "runtime/lib/python3.15/site-packages")
                )
                val file = org.clarestelle.cpython.packages.PyPiWheelSelector(target).select(project, requirement)
                val dest = java.io.File(cacheDir, file.filename)
                org.clarestelle.cpython.packages.PyPiWheelDownloader().download(file, dest)
                dest
            }
            mainHandler.post {
                result.onSuccess { dest ->
                    statusView.text = "已下載 ${dest.name}，安裝中…"
                    installWheelFromUri(android.net.Uri.fromFile(dest))
                }.onFailure { e ->
                    Log.e(TAG, "Unable to install package from PyPI: $name", e)
                    statusView.text = "PyPI 安裝失敗：${e.message ?: e.javaClass.simpleName}"
                }
            }
        }
    }

    private fun openFilePicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = "text/*"
        }
        runCatching { startActivityForResult(intent, REQUEST_OPEN_FILE) }
    }

    private fun saveFilePicker() {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = "text/x-python"
            putExtra(Intent.EXTRA_TITLE, "main.py")
        }
        runCatching { startActivityForResult(intent, REQUEST_SAVE_FILE) }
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
        }
    }

    @Deprecated("Uses the platform Activity result callback to avoid adding another UI dependency.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_OPEN_FILE && resultCode == RESULT_OK) {
            data?.data?.let { uri ->
                runCatching {
                    contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                }.onSuccess { text -> if (text != null) sourceEditor.setText(text) }
            }
            return
        }
        if (requestCode == REQUEST_SAVE_FILE && resultCode == RESULT_OK) {
            data?.data?.let { uri ->
                runCatching {
                    contentResolver.openOutputStream(uri, "wt")?.use {
                        it.write(sourceEditor.text.toString().toByteArray(Charsets.UTF_8))
                    }
                }
            }
            return
        }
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
        }
    }

    private fun renderWheelInstallSnapshot(snapshot: WheelInstallSnapshot) {
        when (snapshot.status) {
            WheelInstallStatus.IDLE -> Unit
            WheelInstallStatus.INSTALLING -> {
                statusView.text = getString(R.string.wheel_installing)
            }
            WheelInstallStatus.SUCCEEDED -> {
                val result = snapshot.result ?: return
                statusView.text = getString(
                    R.string.wheel_install_succeeded,
                    result.distribution,
                    result.version
                )
                Log.i(TAG, "Wheel installed: ${result.distribution} ${result.version}; " +
                    "newFiles=${result.installedFiles}, existingFiles=${result.alreadyPresentFiles}")
            }
            WheelInstallStatus.FAILED -> {
                statusView.text = getString(
                    R.string.wheel_install_failed,
                    snapshot.errorMessage ?: getString(R.string.unknown_error)
                )
                Log.e(TAG, "Wheel installation failed:\n${snapshot.errorStackTrace.orEmpty()}")
            }
            WheelInstallStatus.INTERRUPTED -> {
                statusView.text = getString(R.string.wheel_install_interrupted)
                Log.w(TAG, "Wheel installation was interrupted: ${snapshot.errorMessage.orEmpty()}")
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
                output = "",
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
        (application as CpythonApplication).terminalSessionCoordinator.appendPythonOutput(buildString {
            append("\n[Python 執行結果]\n")
            if (result.standardOutput.isNotEmpty()) append(result.standardOutput)
            if (result.standardError.isNotEmpty()) {
                if (result.standardOutput.isNotEmpty()) append("\n")
                append(getString(R.string.stderr_label))
                append("\n")
                append(result.standardError)
            }
            if (result.standardOutput.isEmpty() && result.standardError.isEmpty()) {
                append(getString(R.string.output_empty))
            }
            append("\n")
            append(getString(R.string.exit_code_label, result.exitCode))
            append("\n")
        })
    }

    override fun onDestroy() {
        activityDestroyed = true
        super.onDestroy()
    }

    companion object {
        private const val TAG = "CPythonWheelUI"
        private const val REQUEST_PICK_WHEEL = 4101
        private const val REQUEST_OPEN_FILE = 4102
        private const val REQUEST_SAVE_FILE = 4103
        private const val STATE_FILE_SAVED = "activity_state_file_saved"
    }
}