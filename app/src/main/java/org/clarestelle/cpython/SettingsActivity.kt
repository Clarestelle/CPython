package org.clarestelle.cpython

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File
import java.util.UUID
import org.clarestelle.cpython.api.RuntimeDiagnosticLevel

/** 低頻率與進階操作集中於此；不讓套件管理控制項擠壓日常編輯畫面。 */
class SettingsActivity : Activity() {
    private val app get() = application as CpythonApplication
    private lateinit var status: TextView
    private lateinit var packageName: EditText
    private var wheelSubscription: AutoCloseable? = null

    override fun onStop() {
        wheelSubscription?.close()
        wheelSubscription = null
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildSettings()
    }

    private fun buildSettings() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(16))
            setBackgroundColor(android.graphics.Color.rgb(247, 244, 239))
        }
        val toolbar = android.widget.Toolbar(this).apply {
            title = "設定"
            subtitle = "套件與進階功能"
            setTitleTextColor(android.graphics.Color.rgb(55, 47, 58))
            setSubtitleTextColor(android.graphics.Color.rgb(132, 121, 132))
            setBackgroundColor(android.graphics.Color.rgb(247, 244, 239))
            contentInsetStartWithNavigation = 0
            setNavigationIcon(android.R.drawable.ic_media_previous)
            setNavigationOnClickListener { finish() }
        }
        root.addView(toolbar, LinearLayout.LayoutParams(-1, dp(56)))

        root.addView(sectionTitle("Python 套件管理", "低頻率操作收納於設定，不影響編輯器工作空間。"))
        packageName = EditText(this).apply {
            hint = "套件名稱或版本條件，例如 requests>=2.31"
            setSingleLine(true)
            contentDescription = "cpython.settings.package-name"
        }
        root.addView(packageName, LinearLayout.LayoutParams(-1, -2))
        root.addView(actionButton("從 PyPI 安裝", "cpython.settings.install-pypi") {
            val name = packageName.text.toString().trim()
            if (name.isBlank()) {
                status.text = "請輸入套件名稱。"
            } else {
                installFromPyPi(name)
            }
        })
        root.addView(actionButton("匯入本機 Wheel", "cpython.settings.install-wheel") {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
            }
            try {
                startActivityForResult(intent, REQUEST_WHEEL)
            } catch (failure: Exception) {
                Log.e(TAG, "Unable to open Wheel document picker.", failure)
                status.text = "無法開啟檔案選擇器：${failure.message ?: failure.javaClass.simpleName}"
            }
        })

        root.addView(sectionTitle("編輯器", "調整程式碼字體；返回編輯器時立即套用。"))
        val fontPreferences = getSharedPreferences(EDITOR_PREFERENCES, MODE_PRIVATE)
        val fontSize = TextView(this).apply {
            contentDescription = "cpython.settings.editor-font-size"
            textSize = 14f
            setTextColor(android.graphics.Color.rgb(55, 47, 58))
            text = "目前字體：${fontPreferences.getFloat(EDITOR_FONT_SIZE_SP, 14f).toInt()} sp"
        }
        val fontActions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(actionButton("字體－", "cpython.settings.font-decrease") {
                val next = (fontPreferences.getFloat(EDITOR_FONT_SIZE_SP, 14f) - 1f).coerceAtLeast(10f)
                fontPreferences.edit().putFloat(EDITOR_FONT_SIZE_SP, next).apply()
                fontSize.text = "目前字體：${next.toInt()} sp"
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(actionButton("字體＋", "cpython.settings.font-increase") {
                val next = (fontPreferences.getFloat(EDITOR_FONT_SIZE_SP, 14f) + 1f).coerceAtMost(32f)
                fontPreferences.edit().putFloat(EDITOR_FONT_SIZE_SP, next).apply()
                fontSize.text = "目前字體：${next.toInt()} sp"
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        root.addView(fontSize, LinearLayout.LayoutParams(-1, -2))
        root.addView(fontActions, LinearLayout.LayoutParams(-1, -2))

        root.addView(sectionTitle("Runtime 資訊", "檢視目前裝置與 Python 環境。"))
        root.addView(actionButton("查看 Runtime 狀態", "cpython.settings.runtime-info") {
            app.runtimeExecutor.execute {
                val result = runCatching { app.ensureRuntime() }
                runOnUiThread {
                    result.onSuccess { snapshot ->
                        status.text = "Runtime：${snapshot.runtimeId ?: "Official CPython"}\n狀態：${snapshot.state}\nAndroid API：${android.os.Build.VERSION.SDK_INT}\nABI：${android.os.Build.SUPPORTED_ABIS.joinToString()}"
                    }.onFailure { failure ->
                        Log.e(TAG, "Unable to inspect CPython runtime.", failure)
                        status.text = "Runtime 檢查失敗：${failure.message ?: failure.javaClass.simpleName}"
                    }
                }
            }
        })

        // 法律資訊獨立收納，不改動既有設定操作。
        root.addView(sectionTitle("法律與授權", "檢視 CPython 專案與隨附開源元件的授權條款。"))
        root.addView(actionButton("查看開源授權", "cpython.settings.license") {
            startActivity(Intent(this@SettingsActivity, LicenseActivity::class.java))
        })

        status = TextView(this).apply {
            contentDescription = "cpython.settings.status"
            text = "進階功能不會移除既有能力；操作結果會顯示在這裡。"
            textSize = 13f
            setTextColor(android.graphics.Color.rgb(55, 47, 58))
            setPadding(dp(12), dp(12), dp(12), dp(12))
            setBackgroundColor(android.graphics.Color.rgb(255, 253, 250))
        }
        root.addView(status, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        // 小螢幕設定頁可自然捲動，避免鍵盤或較長內容把操作項目擠出畫面。
        val scroll = android.widget.ScrollView(this).apply {
            isFillViewport = true
            addView(root)
        }
        setContentView(scroll)
    }

    private fun installFromPyPi(requirementText: String) {
        status.text = "正在解析 PyPI 套件與相依套件：$requirementText …"
        app.diagnosticsLogger.record(RuntimeDiagnosticLevel.INFO, "pypi-installer", "install.requested", "requirementChars=${requirementText.length}")
        app.runtimeExecutor.execute {
            var phase = "runtime.initialize"
            val result = runCatching {
                app.diagnosticsLogger.record(RuntimeDiagnosticLevel.INFO, "pypi-installer", "$phase.started", "Initializing Official CPython.")
                app.ensureRuntime()
                app.diagnosticsLogger.record(RuntimeDiagnosticLevel.INFO, "pypi-installer", "$phase.completed", "Official CPython is ready.")

                val abi = android.os.Build.SUPPORTED_ABIS.firstOrNull {
                    it == "arm64-v8a" || it == "x86_64"
                } ?: throw IllegalStateException(
                    "沒有可用的 Official CPython ABI：${android.os.Build.SUPPORTED_ABIS.joinToString()}"
                )
                val home = File(filesDir, "official-cpython")
                val target = org.clarestelle.cpython.packages.AndroidWheelTarget(
                    pythonVersion = PYTHON_VERSION,
                    abi = abi,
                    minAndroidApi = android.os.Build.VERSION.SDK_INT,
                    runtimeHome = home,
                    sitePackages = File(home, "site-packages")
                )

                // PEP 508 標記必須以手機上的 Android／CPython 環境評估，不能使用 CI 主機資訊。
                val markerEnvironment = org.clarestelle.cpython.packages.PythonMarkerEnvironment(
                    mapOf(
                        "implementation_name" to "cpython",
                        "implementation_version" to PYTHON_VERSION,
                        "os_name" to "posix",
                        "platform_machine" to if (abi == "arm64-v8a") "aarch64" else "x86_64",
                        "platform_python_implementation" to "CPython",
                        "platform_release" to android.os.Build.VERSION.RELEASE,
                        "platform_system" to "Android",
                        "platform_version" to android.os.Build.VERSION.RELEASE,
                        "python_full_version" to PYTHON_VERSION,
                        "python_version" to "3.15",
                        "sys_platform" to "android",
                        "extra" to ""
                    )
                )

                val client = org.clarestelle.cpython.packages.PyPiJsonClient()
                val metadata = org.clarestelle.cpython.packages.PyPiJsonMetadataSource(client)
                phase = "dependency.resolve"
                app.diagnosticsLogger.record(RuntimeDiagnosticLevel.INFO, "pypi-installer", "$phase.started", "Resolving requested dependencies.")
                val plan = org.clarestelle.cpython.packages.PythonDependencyResolver(
                    metadata,
                    markerEnvironment
                ).resolve(requirementText)
                check(plan.packages.isNotEmpty()) {
                    "PyPI dependency resolver returned an empty installation plan."
                }
                app.diagnosticsLogger.record(
                    RuntimeDiagnosticLevel.INFO,
                    "pypi-installer",
                    "$phase.completed",
                    "packageCount=${plan.packages.size}, packages=${plan.packages.joinToString { "${it.name}==${it.version}" }}"
                )

                // 先把整份依賴圖下載並驗證，網路或 Wheel 不相容時不開始修改 site-packages。
                val downloadDirectory = File(cacheDir, "pypi-install-${UUID.randomUUID()}")
                check(downloadDirectory.mkdirs()) {
                    "Unable to create temporary PyPI installation directory: ${downloadDirectory.absolutePath}"
                }
                var operationFailure: Throwable? = null
                try {
                    val selector = org.clarestelle.cpython.packages.PyPiWheelSelector(target)
                    val downloader = org.clarestelle.cpython.packages.PyPiWheelDownloader()
                    val wheels = plan.packages.map { resolved ->
                        phase = "metadata.fetch"
                        app.diagnosticsLogger.record(RuntimeDiagnosticLevel.DEBUG, "pypi-installer", "$phase.started", "package=${resolved.name}, version=${resolved.version}")
                        val release = metadata.getRelease(resolved.name, resolved.version)
                        app.diagnosticsLogger.record(RuntimeDiagnosticLevel.DEBUG, "pypi-installer", "$phase.completed", "package=${resolved.name}, version=${resolved.version}")
                        val exactRequirement = org.clarestelle.cpython.packages.PythonRequirementParser.parse(
                            "${resolved.name}==${resolved.version}"
                        )
                        val selected = selector.select(release, exactRequirement)
                        val destination = File(downloadDirectory, selected.filename)
                        phase = "wheel.download"
                        app.diagnosticsLogger.record(RuntimeDiagnosticLevel.INFO, "pypi-installer", "$phase.started", "package=${resolved.name}, filename=${selected.filename}, expectedBytes=${selected.size}")
                        downloader.download(selected, destination)
                        check(destination.isFile && destination.length() == selected.size && destination.length() > 0L) {
                            "PyPI Wheel download failed final file verification: ${destination.absolutePath}"
                        }
                        app.diagnosticsLogger.record(RuntimeDiagnosticLevel.INFO, "pypi-installer", "$phase.completed", "package=${resolved.name}, actualBytes=${destination.length()}")
                        app.diagnosticsLogger.record(RuntimeDiagnosticLevel.INFO, "pypi-installer", "wheel.sha256.verified", "package=${resolved.name}, sha256=${selected.sha256}")
                        destination
                    }

                    // 所有 ZIP、相容標籤、METADATA、RECORD 與檔案雜湊都先通過檢查。
                    phase = "wheel.verify"
                    app.diagnosticsLogger.record(RuntimeDiagnosticLevel.INFO, "pypi-installer", "$phase.started", "wheelCount=${wheels.size}")
                    val verifier = org.clarestelle.cpython.packages.AndroidWheelInstaller(target)
                    val inspections = wheels.map(verifier::inspect)
                    check(inspections.size == plan.packages.size) {
                        "Downloaded Wheel count does not match the resolved dependency count."
                    }
                    inspections.zip(plan.packages).forEach { (inspection, resolved) ->
                        check(
                            org.clarestelle.cpython.packages.PythonVersion.parse(inspection.version) ==
                                org.clarestelle.cpython.packages.PythonVersion.parse(resolved.version)
                        ) {
                            "Resolved version mismatch for ${resolved.name}: expected ${resolved.version}, received ${inspection.version}."
                        }
                    }
                    app.diagnosticsLogger.record(RuntimeDiagnosticLevel.INFO, "pypi-installer", "$phase.completed", "verifiedWheelCount=${inspections.size}")

                    // 每個 Wheel 都保留原有安裝器的單包回滾與檔案衝突保護。
                    phase = "wheel.install"
                    plan.packages.zip(wheels).map { (_, wheel) ->
                        app.packageService.installWheel(wheel)
                    }.also { installed ->
                        app.diagnosticsLogger.record(RuntimeDiagnosticLevel.INFO, "pypi-installer", "$phase.completed", "installedCount=${installed.size}")
                    }
                } catch (failure: Throwable) {
                    operationFailure = failure
                    throw failure
                } finally {
                    if (downloadDirectory.exists() && !downloadDirectory.deleteRecursively()) {
                        val cleanupFailure = IllegalStateException(
                            "Unable to remove temporary PyPI installation directory: ${downloadDirectory.absolutePath}"
                        )
                        app.diagnosticsLogger.record(RuntimeDiagnosticLevel.ERROR, "pypi-installer", "cleanup.failed", cleanupFailure.message.orEmpty(), cleanupFailure)
                        if (operationFailure != null) {
                            operationFailure.addSuppressed(cleanupFailure)
                        } else {
                            throw cleanupFailure
                        }
                    }
                }
            }
            runOnUiThread {
                result.onSuccess { installed ->
                    app.diagnosticsLogger.record(RuntimeDiagnosticLevel.INFO, "pypi-installer", "install.completed", "installedCount=${installed.size}")
                    status.text = buildString {
                        append("安裝完成：${installed.size} 個套件")
                        installed.forEach { item ->
                            append("\n${item.distribution} ${item.version}（新增 ${item.installedFiles} 個檔案，已存在 ${item.alreadyPresentFiles} 個）")
                        }
                    }
                }.onFailure { failure ->
                    app.diagnosticsLogger.record(RuntimeDiagnosticLevel.ERROR, "pypi-installer", "install.failed", "phase=$phase, failure=${failure.message ?: failure.javaClass.name}", failure)
                    Log.e(TAG, "PyPI dependency installation failed: $requirementText", failure)
                    status.text = "安裝失敗：${failure.message ?: failure.javaClass.simpleName}"
                }
            }
        }
    }

    @Deprecated("Uses platform document picker to avoid another dependency.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_WHEEL || resultCode != RESULT_OK) return
        val uri = data?.data ?: run {
            status.text = "沒有取得所選檔案。"
            return
        }
        try {
            if (!app.wheelInstallCoordinator.start(uri)) {
                status.text = "已有 Wheel 安裝工作正在執行。"
            } else {
                status.text = "已提交 Wheel 安裝；請稍候。"
                wheelSubscription?.close()
                wheelSubscription = app.wheelInstallCoordinator.observe(listener = { snapshot ->
                    when (snapshot.status) {
                        WheelInstallStatus.SUCCEEDED -> status.text =
                            "Wheel 安裝完成：${snapshot.result?.distribution} ${snapshot.result?.version}"
                        WheelInstallStatus.FAILED -> status.text =
                            "Wheel 安裝失敗：${snapshot.errorMessage}"
                        WheelInstallStatus.INTERRUPTED -> status.text =
                            "Wheel 安裝中斷：${snapshot.errorMessage}"
                        WheelInstallStatus.INSTALLING -> status.text = "正在安裝 Wheel…"
                        WheelInstallStatus.IDLE -> Unit
                    }
                }, emitCurrent = true)
            }
        } catch (failure: Exception) {
            Log.e(TAG, "Unable to start Wheel installation.", failure)
            status.text = "Wheel 安裝失敗：${failure.message ?: failure.javaClass.simpleName}"
        }
    }

    private fun sectionTitle(title: String, description: String) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, dp(16), 0, dp(8))
        addView(TextView(this@SettingsActivity).apply {
            text = title
            textSize = 17f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(android.graphics.Color.rgb(55, 47, 58))
        })
        addView(TextView(this@SettingsActivity).apply {
            text = description
            textSize = 12f
            setTextColor(android.graphics.Color.rgb(132, 121, 132))
        })
    }

    private fun actionButton(label: String, id: String, action: () -> Unit) = Button(this).apply {
        text = label
        contentDescription = id
        isAllCaps = false
        minHeight = dp(48)
        gravity = Gravity.CENTER
        setOnClickListener { action() }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private companion object {
        const val TAG = "CPythonSettings"
        const val REQUEST_WHEEL = 4201
        const val PYTHON_VERSION = "3.15.3"
        const val EDITOR_PREFERENCES = "editor_preferences"
        const val EDITOR_FONT_SIZE_SP = "font_size_sp"
    }
}
