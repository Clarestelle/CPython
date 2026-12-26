package org.clarestelle.cpython

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.ImageButton
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.app.AlertDialog
import android.os.Build
import android.os.Environment
import android.provider.Settings
import java.io.File
import org.clarestelle.cpython.api.PythonExecutionResult
import org.clarestelle.cpython.api.RuntimeDiagnosticLevel

/** Native Android host for editing, executing source, and installing local wheels. */
class MainActivity : Activity() {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val activityStateStore by lazy { ActivityStateStore(filesDir) }
    private var activityDestroyed = false
    private var runtimeReady = false
    private var executionRunning = false
    private var wheelInstallSubscription: AutoCloseable? = null
    private var activityStateRestored = false
    private var sourceRestoredFromDisk = false
    private var workspaceReady = false
    private var sharedWorkspaceLoaded = false
    private var permissionDialogVisible = false
    private var initialPermissionPromptShown = false
    private var workspaceRoot: File? = null
    private var projectFileStore: EditorProjectFileStore? = null
    private val sharedWorkspace by lazy { SharedPythonWorkspace(this) }
    private lateinit var documentNameView: TextView
    private lateinit var statusView: TextView
    private lateinit var sourceEditor: EditText
    private lateinit var runButton: ImageButton
    private lateinit var installWheelButton: Button
    private lateinit var executionOutputView: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildContent()
        if (savedInstanceState?.getBoolean(STATE_FILE_SAVED, false) == true) {
            try {
                val snapshot = activityStateStore.restore()
                if (snapshot != null) {
                    activityStateRestored = true
                    sourceRestoredFromDisk = true
                    sourceEditor.setText(snapshot.source)
                    executionOutputView.text = snapshot.output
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

    override fun onResume() {
        super.onResume()
        if (::sourceEditor.isInitialized) {
            // SettingsActivity 修改字體後返回此頁，立即套用保存的偏好。
            sourceEditor.textSize = getSharedPreferences("editor_preferences", MODE_PRIVATE)
                .getFloat("font_size_sp", 14f)
            refreshSharedWorkspace()
        }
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
        // 啟動頁只建立 Editor；Terminal 由獨立 Activity 顯示與管理。
        val views = EditorScreenViewFactory(this).create(
            onRunClick = {
                if (executionRunning) cancelSource() else executeSource()
            },
            onInstallWheelClick = ::openWheelPicker,
            onSaveFileClick = ::saveFilePicker,
            onOpenFileClick = ::openFilePicker,
            onCreateDocument = ::createSharedDocument,
            onDocumentExists = { name ->
                projectFileStore?.listPythonFiles()?.any { it.name.equals(name, true) } == true
            },
            onInstallPackage = ::installPackageFromPyPi,
            onOpenTerminal = {
                openTerminalWithSource(sourceEditor.text.toString())
            },
            onOpenSettings = {
                startActivity(Intent(this, SettingsActivity::class.java))
            }
        )
        statusView = views.statusView
        sourceEditor = views.sourceEditor
        runButton = views.runButton
        installWheelButton = views.installWheelButton
        executionOutputView = views.executionOutputView
        documentNameView = views.documentNameView
        setContentView(views.root)
    }

    private fun updateRuntimeStatus(message: String) {
        statusView.text = message
        (application as CpythonApplication).terminalSessionCoordinator.setRuntimeStatus(message)
    }

    private fun initializeRuntime() {
        val app = application as CpythonApplication
        app.runtimeExecutor.execute {
            val result = runCatching { app.ensureRuntime() }
            mainHandler.post {
                if (activityDestroyed) return@post
                result.onSuccess { snapshot ->
                    runtimeReady = true
                    updateRuntimeStatus(getString(R.string.runtime_ready))
                    updateActionButtons()
                }.onFailure { failure ->
                    Log.e(TAG, "Official CPython Runtime initialization failed.", failure)
                    updateRuntimeStatus(getString(
                        R.string.runtime_initialization_failed,
                        failure.message ?: failure.javaClass.simpleName
                    ))
                    runtimeReady = false
                    updateActionButtons()
                }
            }
        }
    }

    private fun cancelSource() {
        val app = application as CpythonApplication
        if (app.cancelPythonExecution()) {
            updateRuntimeStatus(getString(R.string.runtime_cancel_requested))
        } else {
            updateRuntimeStatus(getString(R.string.runtime_cancel_unavailable))
        }
    }

    private fun executeSource() {
        if (!ensureWorkspaceReady()) return
        val source = sourceEditor.text.toString()
        if (source.isBlank()) {
            statusView.text = getString(R.string.code_editor_hint)
            return
        }

        val workingDirectory = workspaceRoot
            ?: throw IllegalStateException("Shared CPython workspace is not initialized.")
        val saveResult = runCatching {
            projectFileStore?.writeNamed(documentNameView.text.toString(), source)
                ?: throw IllegalStateException("Shared CPython project file store is unavailable.")
        }
        saveResult.onFailure { failure ->
            Log.e(TAG, "Unable to save the active Python source before execution.", failure)
            statusView.text = "執行前儲存失敗：${failure.message ?: failure.javaClass.simpleName}"
        }
        if (saveResult.isFailure) return
        executionRunning = true
        updateActionButtons()
        updateRuntimeStatus(getString(R.string.runtime_executing))
        val app = application as CpythonApplication
        app.runtimeExecutor.execute {
            val result = runCatching { app.executePython(source, workingDirectory.absolutePath) }
            mainHandler.post {
                if (activityDestroyed) return@post
                executionRunning = false
                updateActionButtons()
                result.onSuccess { execution ->
                    renderExecutionResult(execution, source)
                }.onFailure { failure ->
                    Log.e(TAG, "Python source execution failed.", failure)
                    updateRuntimeStatus(getString(R.string.runtime_ready))
                    (application as CpythonApplication).terminalSessionCoordinator.apply {
                        start()
                        appendPythonOutput("\n[Python 執行例外]\n${failure.stackTraceToString()}\n")
                    }
                    openTerminalWithSource(source)
                }
            }
        }
    }

    private fun installPackageFromPyPi(name: String) {
        statusView.text = "正在從 PyPI 安裝 $name …"
        val app = application as CpythonApplication
        app.diagnosticsLogger.record(RuntimeDiagnosticLevel.INFO, "pypi-installer", "install.requested", "entry=editor, requirementChars=${name.length}")
        app.runtimeExecutor.execute {
            var phase = "metadata.fetch"
            val result = runCatching {
                app.diagnosticsLogger.record(RuntimeDiagnosticLevel.INFO, "pypi-installer", "$phase.started", "entry=editor")
                val client = org.clarestelle.cpython.packages.PyPiJsonClient()
                val project = client.getProject(name)
                app.diagnosticsLogger.record(RuntimeDiagnosticLevel.INFO, "pypi-installer", "$phase.completed", "entry=editor, package=$name")
                val requirement = org.clarestelle.cpython.packages.PythonRequirementParser.parse(name)
                val abi = android.os.Build.SUPPORTED_ABIS.first { it == "arm64-v8a" || it == "x86_64" }
                val target = org.clarestelle.cpython.packages.AndroidWheelTarget(
                    pythonVersion = "3.15.3",
                    abi = abi,
                    minAndroidApi = android.os.Build.VERSION.SDK_INT,
                    runtimeHome = java.io.File(filesDir, "runtime"),
                    sitePackages = java.io.File(filesDir, "runtime/lib/python3.15/site-packages")
                )
                phase = "wheel.select"
                app.diagnosticsLogger.record(RuntimeDiagnosticLevel.INFO, "pypi-installer", "$phase.started", "package=$name, abi=$abi")
                val file = org.clarestelle.cpython.packages.PyPiWheelSelector(target).select(project, requirement)
                app.diagnosticsLogger.record(RuntimeDiagnosticLevel.INFO, "pypi-installer", "$phase.completed", "filename=${file.filename}, expectedBytes=${file.size}")
                val dest = java.io.File(cacheDir, file.filename)
                phase = "wheel.download"
                app.diagnosticsLogger.record(RuntimeDiagnosticLevel.INFO, "pypi-installer", "$phase.started", "filename=${file.filename}, expectedBytes=${file.size}")
                org.clarestelle.cpython.packages.PyPiWheelDownloader().download(file, dest)
                check(dest.isFile && dest.length() > 0L && dest.length() == file.size) {
                    "PyPI Wheel download failed final file verification: ${dest.absolutePath}"
                }
                app.diagnosticsLogger.record(RuntimeDiagnosticLevel.INFO, "pypi-installer", "$phase.completed", "filename=${file.filename}, actualBytes=${dest.length()}")
                app.diagnosticsLogger.record(RuntimeDiagnosticLevel.INFO, "pypi-installer", "wheel.sha256.verified", "package=$name, sha256=${file.sha256}")
                dest
            }
            mainHandler.post {
                result.onSuccess { dest ->
                    app.diagnosticsLogger.record(RuntimeDiagnosticLevel.INFO, "pypi-installer", "download.ready_for_install", "filename=${dest.name}, bytes=${dest.length()}")
                    statusView.text = "已下載 ${dest.name}，安裝中…"
                    installWheelFromUri(android.net.Uri.fromFile(dest))
                }.onFailure { e ->
                    app.diagnosticsLogger.record(RuntimeDiagnosticLevel.ERROR, "pypi-installer", "install.failed", "phase=$phase, entry=editor, failure=${e.message ?: e.javaClass.name}", e)
                    Log.e(TAG, "Unable to install package from PyPI: $name", e)
                    statusView.text = "PyPI 安裝失敗：${e.message ?: e.javaClass.simpleName}"
                }
            }
        }
    }

    private fun openFilePicker(onOpened: (String, String) -> Unit) {
        if (!ensureWorkspaceReady()) return
        val files = projectFileStore?.listPythonFiles().orEmpty()
        if (files.isEmpty()) {
            statusView.text = "CPython 資料夾目前沒有 .py 檔案。"
            return
        }
        val names = files.map { it.name }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("開啟 Python 檔案")
            .setItems(names) { _, index ->
                val selected = files[index]
                runCatching { projectFileStore?.read(selected) ?: error("檔案庫尚未就緒。") }
                    .onSuccess { content ->
                        onOpened(selected.name, content)
                        statusView.text = "已開啟：${selected.name}"
                    }
                    .onFailure { failure ->
                        Log.e(TAG, "Unable to open shared Python file: ${selected.absolutePath}", failure)
                        statusView.text = "開啟失敗：${failure.message ?: failure.javaClass.simpleName}"
                    }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun createSharedDocument(fileName: String): Boolean {
        if (!ensureWorkspaceReady()) return false
        return runCatching {
            val created = projectFileStore?.createPythonFile(fileName)
                ?: error("共用 Python 檔案庫尚未就緒。")
            check(created.isFile && created.length() == 0L) {
                "新建檔案驗證失敗：${created.absolutePath}"
            }
            Log.i(TAG, "Created shared Python file: ${created.absolutePath}")
        }.onFailure { failure ->
            Log.e(TAG, "Unable to create shared Python file: $fileName", failure)
            statusView.text = "新建失敗：${failure.message ?: failure.javaClass.simpleName}"
        }.isSuccess
    }

    private fun saveFilePicker(fileName: String, source: String) {
        if (!ensureWorkspaceReady()) return
        runCatching {
            projectFileStore?.writeNamed(fileName, source)
                ?: error("共用 Python 檔案庫尚未就緒。")
        }.onSuccess { saved ->
            statusView.text = "已儲存：${saved.name}（${saved.length()} bytes）"
        }.onFailure { failure ->
            Log.e(TAG, "Unable to save shared Python file: $fileName", failure)
            statusView.text = "儲存失敗：${failure.message ?: failure.javaClass.simpleName}"
        }
    }

    /** 授權後建立共用目錄，並執行真實檔案存取驗證。 */
    private fun refreshSharedWorkspace() {
        if (!::sourceEditor.isInitialized) return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            workspaceReady = false
            statusView.text = "共用 CPython 資料夾需要 Android 11 或更新版本。"
            updateActionButtons()
            return
        }
        if (!sharedWorkspace.hasAccess()) {
            workspaceReady = false
            statusView.text = "需要授權「管理所有檔案」才能使用 /storage/emulated/0/CPython。"
            updateActionButtons()
            if (!initialPermissionPromptShown) {
                initialPermissionPromptShown = true
                showWorkspacePermissionDialog()
            }
            return
        }
        runCatching {
            val root = sharedWorkspace.ensureDirectory()
            val store = EditorProjectFileStore(filesDir, root)
            val mainFile = store.listPythonFiles().firstOrNull { it.name.equals("main.py", true) }
            if (mainFile == null) {
                store.writeNamed("main.py", sourceEditor.text.toString())
            } else if (!sharedWorkspaceLoaded && !sourceRestoredFromDisk &&
                documentNameView.text.toString() == "main.py"
            ) {
                sourceEditor.setText(store.read(mainFile))
            }
            workspaceRoot = root
            projectFileStore = store
            workspaceReady = true
            sharedWorkspaceLoaded = true
            Log.i(TAG, "Shared Python workspace ready: ${root.absolutePath}")
        }.onFailure { failure ->
            workspaceReady = false
            Log.e(TAG, "Unable to initialize shared CPython workspace.", failure)
            statusView.text = "共用資料夾初始化失敗：${failure.message ?: failure.javaClass.simpleName}"
        }
        updateActionButtons()
    }

    private fun ensureWorkspaceReady(): Boolean {
        if (workspaceReady && workspaceRoot?.isDirectory == true) return true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && sharedWorkspace.hasAccess()) {
            refreshSharedWorkspace()
            if (workspaceReady) return true
        }
        showWorkspacePermissionDialog()
        return false
    }

    private fun showWorkspacePermissionDialog() {
        if (permissionDialogVisible || isFinishing) return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            statusView.text = "共用資料夾功能需要 Android 11 或更新版本。"
            return
        }
        permissionDialogVisible = true
        AlertDialog.Builder(this)
            .setTitle("需要共用資料夾權限")
            .setMessage("CPython 會在手機共用儲存空間建立 CPython 資料夾，供 Editor、Python 腳本與 Terminal 共用。請在系統頁面啟用「允許管理所有檔案」。")
            .setPositiveButton("前往系統設定") { _, _ ->
                try {
                    startActivity(sharedWorkspace.permissionIntent())
                } catch (failure: Exception) {
                    Log.e(TAG, "Unable to open app-specific all-files access settings.", failure)
                    try {
                        startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                    } catch (fallbackFailure: Exception) {
                        Log.e(TAG, "Unable to open all-files access settings.", fallbackFailure)
                        statusView.text = "無法開啟權限設定：${fallbackFailure.message ?: fallbackFailure.javaClass.simpleName}"
                    }
                }
                permissionDialogVisible = false
            }
            .setNegativeButton("稍後") { _, _ -> permissionDialogVisible = false }
            .setOnCancelListener { permissionDialogVisible = false }
            .show()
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
        runButton.isEnabled = runtimeReady && workspaceReady && !installing
        runButton.setImageResource(
            if (executionRunning) android.R.drawable.ic_media_pause
            else android.R.drawable.ic_media_play
        )
        // Tooltip 僅在 API 26+ 設定；API 24/25 仍保留圖示與無障礙描述。
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            runButton.tooltipText = getString(
                if (executionRunning) R.string.cancel_python else R.string.run_python
            )
        }
        installWheelButton.isEnabled = runtimeReady && !executionRunning && !installing
    }

    override fun onSaveInstanceState(outState: Bundle) {
        try {
            // 大型文字寫入 App 私有檔案；Bundle 僅攜帶小型恢復標記。
            activityStateStore.save(
                source = sourceEditor.text.toString(),
                output = executionOutputView.text.toString(),
                status = statusView.text.toString()
            )
            outState.putBoolean(STATE_FILE_SAVED, true)
        } catch (failure: Exception) {
            Log.e(TAG, "Unable to persist Activity state outside the Bundle.", failure)
            outState.putBoolean(STATE_FILE_SAVED, false)
        }
        super.onSaveInstanceState(outState)
    }

    private fun renderExecutionResult(result: PythonExecutionResult, source: String) {
        // 單次執行結果與耗時只寫入 Terminal 輸出；Runtime 狀態回到已連接。
        updateRuntimeStatus(getString(R.string.runtime_ready))

        // Editor 與 Terminal 的再次執行共用同一個結果格式與 PTY 歷史。
        val terminal = (application as CpythonApplication).terminalSessionCoordinator
        terminal.start()
        terminal.appendPythonExecutionResult(result, this)
        openTerminalWithSource(source)
    }

    /** 開啟 Terminal 時同步目前編輯器內容，供 Terminal 的執行入口重複執行。 */
    private fun openTerminalWithSource(source: String) {
        if (!ensureWorkspaceReady()) return
        val root = workspaceRoot ?: run {
            statusView.text = "共用 Python 工作目錄尚未就緒。"
            return
        }
        startActivity(
            Intent(this, TerminalActivity::class.java)
                .putExtra(TerminalActivity.EXTRA_SOURCE, source)
                .putExtra(TerminalActivity.EXTRA_WORKING_DIRECTORY, root.absolutePath)
        )
    }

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