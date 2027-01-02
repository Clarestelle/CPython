package org.clarestelle.cpython

import android.app.Activity
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.app.AlertDialog
import android.os.Build
import android.os.Environment
import android.provider.Settings
import java.io.File
import org.clarestelle.cpython.api.RuntimeDiagnosticLevel

/** Native Android host for editing, executing source, and installing local wheels. */
class MainActivity : Activity() {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val activityStateStore by lazy { ActivityStateStore(filesDir) }
    private var activityDestroyed = false
    private var runtimeReady = false
    private var executionRunning = false
    private var wheelInstallSubscription: AutoCloseable? = null
    private var executionSubscription: AutoCloseable? = null
    private var landscapeTerminalPanel: LandscapeTerminalPanel? = null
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
    private lateinit var refreshEditorPreferences: () -> Unit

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
            refreshEditorPreferences()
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
        executionSubscription = app.observePythonExecution { active ->
            mainHandler.post {
                if (activityDestroyed) return@post
                executionRunning = active
                updateActionButtons()
            }
        }
        landscapeTerminalPanel?.start()
    }

    override fun onStop() {
        wheelInstallSubscription?.close()
        wheelInstallSubscription = null
        executionSubscription?.close()
        executionSubscription = null
        landscapeTerminalPanel?.stop()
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
            },
            initialDocumentName = getSharedPreferences(
                org.clarestelle.cpython.ui.CpythonDesignTokens.EDITOR_PREFERENCES,
                MODE_PRIVATE
            ).let { prefs ->
                if (prefs.getBoolean(
                        org.clarestelle.cpython.ui.CpythonDesignTokens.WORKSPACE_RESTORE_LAST,
                        true
                    )
                ) prefs.getString("last_document_name", "main.py") ?: "main.py"
                else "main.py"
            }
        )
        statusView = views.statusView
        sourceEditor = views.sourceEditor
        runButton = views.runButton
        installWheelButton = views.installWheelButton
        executionOutputView = views.executionOutputView
        documentNameView = views.documentNameView
        refreshEditorPreferences = views.refreshPreferences
        val contentRoot = if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) {
            // 橫屏保留 ZIP Editor 原始 root，僅在右側並列加入既有 Terminal Factory。
            val terminalPanel = LandscapeTerminalPanel(
                activity = this,
                sourceProvider = { sourceEditor.text.toString() },
                onRunPython = {
                    if (executionRunning) cancelSource() else executeSource()
                }
            )
            landscapeTerminalPanel = terminalPanel
            // 編輯內容改變時即時更新 Terminal 執行鍵狀態。
            sourceEditor.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    terminalPanel.refreshSourceAvailability()
                }
                override fun afterTextChanged(s: Editable?) = Unit
            })
            LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setBackgroundColor(android.graphics.Color.rgb(20, 27, 36))
                addView(views.root, LinearLayout.LayoutParams(0, -1, 1.15f))
                addView(terminalPanel.panel, LinearLayout.LayoutParams(0, -1, 0.85f))
            }
        } else {
            landscapeTerminalPanel = null
            views.root
        }
        setContentView(contentRoot)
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
        val app = application as CpythonApplication
        if (!app.beginPythonExecution()) {
            executionRunning = true
            updateActionButtons()
            return
        }
        executionRunning = true
        updateActionButtons()
        updateRuntimeStatus(getString(R.string.runtime_executing))
        try {
            app.runtimeExecutor.execute {
                try {
                    val result = runCatching { app.executePython(source, workingDirectory.absolutePath) }

                // 執行結果先寫入 Application-scoped Terminal；不依賴目前 Activity 是否仍存活。
                val terminal = app.terminalSessionCoordinator
                terminal.start()
                val failure = result.exceptionOrNull()
                val runtimeStatus = failure?.let {
                    "Python 執行失敗：${it.message ?: it.javaClass.simpleName}"
                } ?: app.getString(R.string.runtime_ready)
                terminal.setRuntimeStatus(runtimeStatus)
                result.onSuccess { execution ->
                    terminal.appendPythonExecutionResult(execution, app)
                }.onFailure { failure ->
                    Log.e(TAG, "Python source execution failed.", failure)
                    terminal.appendPythonOutput("\n[Python 執行例外]\n${failure.stackTraceToString()}\n")
                }

                // Activity 僅負責更新仍存活的 UI；依 Settings 偏好決定是否切換 Terminal。
                mainHandler.post {
                    if (activityDestroyed) return@post
                    updateRuntimeStatus(runtimeStatus)
                    val autoOpenTerminal = getSharedPreferences(
                        "editor_preferences",
                        MODE_PRIVATE
                    ).getBoolean(
                        org.clarestelle.cpython.ui.CpythonDesignTokens.RUN_AUTO_OPEN_TERMINAL,
                        true
                    )
                    if (autoOpenTerminal) {
                        openTerminalWithSource(source)
                    }
                }
            } finally {
                app.finishPythonExecution()
                }
            }
        } catch (failure: Exception) {
            // 任務提交遭拒時，沒有 worker 的 finally 可釋放全域執行鎖。
            app.finishPythonExecution()
            executionRunning = false
            Log.e(TAG, "Unable to schedule Python source execution.", failure)
            updateRuntimeStatus("Python 執行工作提交失敗：${failure.message ?: failure.javaClass.simpleName}")
            updateActionButtons()
        }
    }

    private fun installPackageFromPyPi(name: String) {
        statusView.text = "正在解析 $name 的完整依賴…"
        val app = application as CpythonApplication
        app.diagnosticsLogger.record(
            RuntimeDiagnosticLevel.INFO,
            "pypi-installer",
            "install.requested",
            "entry=editor, requirementChars=${name.length}"
        )
        app.runtimeExecutor.execute {
            val result = runCatching {
                app.packageService.installRequirement(name) { progress ->
                    app.diagnosticsLogger.record(
                        RuntimeDiagnosticLevel.INFO,
                        "pypi-installer",
                        "phase.progress",
                        "phase=${progress.phase}, package=${progress.packageName.orEmpty()}, completed=${progress.completed}, total=${progress.total}"
                    )
                    mainHandler.post {
                        if (activityDestroyed) return@post
                        statusView.text = when (progress.phase) {
                            org.clarestelle.cpython.packages.PythonPackageInstallPhase.RESOLVE ->
                                "正在解析依賴：$name"
                            org.clarestelle.cpython.packages.PythonPackageInstallPhase.DOWNLOAD ->
                                "下載 ${progress.packageName.orEmpty()}（${progress.completed}/${progress.total}）"
                            org.clarestelle.cpython.packages.PythonPackageInstallPhase.INSTALL ->
                                "安裝 ${progress.packageName.orEmpty()}（${progress.completed}/${progress.total}）"
                            org.clarestelle.cpython.packages.PythonPackageInstallPhase.CLEANUP ->
                                "清理安裝暫存…"
                        }
                    }
                }
            }
            mainHandler.post {
                if (activityDestroyed) return@post
                result.onSuccess { installed ->
                    val names = installed.installedPackages.joinToString { "${it.distribution} ${it.version}" }
                    app.diagnosticsLogger.record(
                        RuntimeDiagnosticLevel.INFO,
                        "pypi-installer",
                        "install.completed",
                        "root=${installed.rootRequirement}, installedCount=${installed.installedPackages.size}, packages=$names"
                    )
                    statusView.text = "安裝完成：$names"
                }.onFailure { failure ->
                    val partial = (failure as? org.clarestelle.cpython.packages.PythonPackageInstallException)
                        ?.installedPackages.orEmpty()
                    val partialText = if (partial.isEmpty()) "" else
                        "；已完成：${partial.joinToString { "${it.distribution} ${it.version}" }}"
                    app.diagnosticsLogger.record(
                        RuntimeDiagnosticLevel.ERROR,
                        "pypi-installer",
                        "install.failed",
                        "requirement=$name, partialInstalled=${partial.size}, failure=${failure.message ?: failure.javaClass.name}",
                        failure
                    )
                    Log.e(TAG, "Unable to install package and dependencies from PyPI: $name", failure)
                    statusView.text = "PyPI 安裝失敗：${failure.message ?: failure.javaClass.simpleName}$partialText"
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
            var pythonFiles = store.listPythonFiles()
            var mainFile = pythonFiles.firstOrNull { it.name.equals("main.py", true) }
            if (mainFile == null) {
                store.writeNamed("main.py", sourceEditor.text.toString())
                pythonFiles = store.listPythonFiles()
                mainFile = pythonFiles.firstOrNull { it.name.equals("main.py", true) }
            }
            if (!sharedWorkspaceLoaded && !sourceRestoredFromDisk) {
                val prefs = getSharedPreferences(
                    org.clarestelle.cpython.ui.CpythonDesignTokens.EDITOR_PREFERENCES,
                    MODE_PRIVATE
                )
                val restoreLast = prefs.getBoolean(
                    org.clarestelle.cpython.ui.CpythonDesignTokens.WORKSPACE_RESTORE_LAST,
                    true
                )
                val requestedName = if (restoreLast) {
                    prefs.getString("last_document_name", "main.py") ?: "main.py"
                } else {
                    "main.py"
                }
                val selectedFile = pythonFiles.firstOrNull {
                    it.name.equals(requestedName, ignoreCase = true)
                } ?: mainFile
                if (selectedFile != null) {
                    val restoredSource = store.read(selectedFile)
                    check(selectedFile.isFile && (selectedFile.length() > 0L || restoredSource.isEmpty())) {
                        "Restored document failed file verification: ${selectedFile.absolutePath}"
                    }
                    documentNameView.text = selectedFile.name
                    sourceEditor.setText(restoredSource)
                    sourceEditor.setSelection(sourceEditor.text.length)
                }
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

    /** 開啟 Terminal 時同步目前編輯器內容，供 Terminal 的執行入口重複執行。 */
    private fun openTerminalWithSource(source: String) {
        // 橫屏 Terminal 已嵌入主工作區，不再額外啟動 TerminalActivity。
        if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) return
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
        landscapeTerminalPanel?.close()
        landscapeTerminalPanel = null
        super.onDestroy()
    }

    companion object {
        private const val TAG = "CPythonWheelUI"
        private const val REQUEST_PICK_WHEEL = 4101
        private const val STATE_FILE_SAVED = "activity_state_file_saved"
    }
}