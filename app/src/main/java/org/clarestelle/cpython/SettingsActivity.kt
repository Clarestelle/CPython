package org.clarestelle.cpython

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toolbar
import org.clarestelle.cpython.api.RuntimeDiagnosticLevel
import android.util.Log
import org.clarestelle.cpython.ui.CpythonDesignTokens as T
import org.clarestelle.cpython.ui.CpythonDesignTokens.dp

/**
 * 基於原版 SettingsActivity.kt 進行視覺升級（整合時請保留原有 installFromPyPi / wheelInstallCoordinator 邏輯）：
 * 1. 完全相容原 SharedPreferences 鍵名（editor_preferences / font_size_sp）與 10–32 sp 範圍。
 * 2. 將系統預設灰色 Button 與無框 EditText 升級為暖紙卡片式群組排版。
 * 3. 將原版位於最底端的 status 內嵌進「Python 套件管理」卡片，小螢幕操作後立即看到進度。
 */
class SettingsActivity : Activity() {
    private val app get() = application as CpythonApplication
    private lateinit var status: TextView
    private lateinit var packageName: EditText
    private lateinit var pypiIndexInput: EditText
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
        val scroll = ScrollView(this).apply {
            setBackgroundColor(T.CanvasPaper)
            isFillViewport = true
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(24))
            setBackgroundColor(T.CanvasPaper)
        }

        val toolbar = Toolbar(this).apply {
            title = "設定"
            subtitle = "Official CPython 3.15.3 · 套件與進階功能"
            setTitleTextColor(T.InkPrimary)
            setSubtitleTextColor(T.InkMuted)
            setBackgroundColor(T.CanvasPaper)
            contentInsetStartWithNavigation = 0
            setNavigationIcon(android.R.drawable.ic_media_previous)
            setNavigationOnClickListener { finish() }
        }
        root.addView(toolbar, LinearLayout.LayoutParams(-1, dp(56)))

        // 群組 1：Python 套件管理（含內嵌狀態與進階 PyPI 選項）
        val prefs = getSharedPreferences(T.EDITOR_PREFERENCES, MODE_PRIVATE)
        val pkgCard = sectionCard(
            title = "Python 套件管理",
            subtitle = "低頻率操作收納於設定，支援 PyPI 條件安裝與本機 Wheel 匯入。"
        )
        packageName = EditText(this).apply {
            hint = "套件名稱或版本條件，例如 requests>=2.31"
            setSingleLine(true)
            textSize = 13.5f
            setTextColor(T.InkPrimary)
            setHintTextColor(T.InkMuted)
            contentDescription = "cpython.settings.package-name"
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = T.roundedSurface(T.CanvasPaper, T.Hairline, dp(T.RADIUS_CONTROL_DP), 1)
        }
        pkgCard.addView(packageName, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(10)
            bottomMargin = dp(10)
        })

        pkgCard.addView(primaryButton("從 PyPI 安裝", "cpython.settings.install-pypi") {
            val spec = packageName.text.toString().trim()
            if (spec.isBlank()) status.text = "請輸入套件名稱。" else installFromPyPi(spec)
        })
        pkgCard.addView(secondaryButton("匯入本機 Wheel", "cpython.settings.install-wheel") {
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

        pypiIndexInput = EditText(this).apply {
            hint = "https://pypi.org/pypi"
            setSingleLine(true)
            textSize = 12f
            setTextColor(T.InkPrimary)
            setText(prefs.getString(T.PYPI_INDEX_URL, "https://pypi.org/pypi"))
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = T.roundedSurface(T.CanvasPaper, T.Hairline, dp(T.RADIUS_CHIP_DP), 1)
            setOnFocusChangeListener { _, hasFocus ->
                if (!hasFocus) prefs.edit().putString(T.PYPI_INDEX_URL, text.toString().trim()).apply()
            }
        }
        pkgCard.addView(pypiIndexInput, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        pkgCard.addView(toggleRow("嚴格 ABI（SHA-256 始終驗證）", prefs.getBoolean(T.PYPI_STRICT_ABI, true)) { checked ->
            prefs.edit().putBoolean(T.PYPI_STRICT_ABI, checked).apply()
        })

        status = TextView(this).apply {
            contentDescription = "cpython.settings.status"
            text = "進階功能不會移除既有能力；操作結果會顯示在這裡。"
            textSize = 12f
            setTextColor(T.InkPrimary)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = T.roundedSurface(T.SettingsStatusBg, T.Hairline, dp(T.RADIUS_CHIP_DP), 1)
        }
        pkgCard.addView(status, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        root.addView(pkgCard, cardLayoutParams())

        // 群組 2：編輯器顯示與輸入（完全保留原鍵名與 10–32 sp 範圍）
        val editorCard = sectionCard(
            title = "編輯器顯示與輸入",
            subtitle = "調整程式碼字體、行號欄、縮排與符號列；返回編輯器時立即套用。"
        )
        val fontSize = TextView(this).apply {
            contentDescription = "cpython.settings.editor-font-size"
            val current = prefs.getFloat(T.EDITOR_FONT_SIZE_SP, T.DEFAULT_EDITOR_FONT_SP)
            text = "目前字體：${current.toInt()} sp"
            textSize = 13.5f
            setTextColor(T.InkPrimary)
        }
        editorCard.addView(fontSize, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(10)
            bottomMargin = dp(8)
        })

        val fontActions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(
                secondaryButton("字體－", "cpython.settings.font-decrease") {
                    val next = (prefs.getFloat(T.EDITOR_FONT_SIZE_SP, T.DEFAULT_EDITOR_FONT_SP) - 1f)
                        .coerceAtLeast(T.MIN_EDITOR_FONT_SP)
                    prefs.edit().putFloat(T.EDITOR_FONT_SIZE_SP, next).apply()
                    fontSize.text = "目前字體：${next.toInt()} sp"
                },
                LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) }
            )
            addView(
                secondaryButton("字體＋", "cpython.settings.font-increase") {
                    val next = (prefs.getFloat(T.EDITOR_FONT_SIZE_SP, T.DEFAULT_EDITOR_FONT_SP) + 1f)
                        .coerceAtMost(T.MAX_EDITOR_FONT_SP)
                    prefs.edit().putFloat(T.EDITOR_FONT_SIZE_SP, next).apply()
                    fontSize.text = "目前字體：${next.toInt()} sp"
                },
                LinearLayout.LayoutParams(0, -2, 1f)
            )
        }
        editorCard.addView(fontActions, LinearLayout.LayoutParams(-1, -2))
        editorCard.addView(toggleRow("顯示左側行號欄", prefs.getBoolean(T.EDITOR_SHOW_LINE_NUMBERS, true)) { checked ->
            prefs.edit().putBoolean(T.EDITOR_SHOW_LINE_NUMBERS, checked).apply()
        })
        editorCard.addView(toggleRow("完整 Python 語法高亮", prefs.getBoolean(T.EDITOR_SYNTAX_HIGHLIGHT, true)) { checked ->
            prefs.edit().putBoolean(T.EDITOR_SYNTAX_HIGHLIGHT, checked).apply()
        })
        editorCard.addView(toggleRow("自動縮排（冒號後加一層）", prefs.getBoolean(T.EDITOR_AUTO_INDENT, true)) { checked ->
            prefs.edit().putBoolean(T.EDITOR_AUTO_INDENT, checked).apply()
        })
        editorCard.addView(toggleRow("成對符號自動游標置中", prefs.getBoolean(T.EDITOR_AUTO_PAIR_CURSOR, true)) { checked ->
            prefs.edit().putBoolean(T.EDITOR_AUTO_PAIR_CURSOR, checked).apply()
        })
        editorCard.addView(toggleRow("預設展開 24 個常用符號列", prefs.getBoolean(T.EDITOR_SHOW_SYMBOLS_DEFAULT, false)) { checked ->
            prefs.edit().putBoolean(T.EDITOR_SHOW_SYMBOLS_DEFAULT, checked).apply()
        })
        root.addView(editorCard, cardLayoutParams())

        // 群組 3：終端機與執行環境（對應 RuntimeConfig.environment）
        val termCard = sectionCard(
            title = "終端機與執行環境",
            subtitle = "管理執行行為與 Python 環境變數（PYTHONUTF8 / PYTHONDONTWRITEBYTECODE）。"
        )
        termCard.addView(toggleRow("執行後自動切換至終端機", prefs.getBoolean(T.RUN_AUTO_OPEN_TERMINAL, true)) { checked ->
            prefs.edit().putBoolean(T.RUN_AUTO_OPEN_TERMINAL, checked).apply()
        })
        termCard.addView(toggleRow("PYTHONUTF8=1（強制 UTF-8）", prefs.getBoolean(T.ENV_PYTHON_UTF8, true)) { checked ->
            prefs.edit().putBoolean(T.ENV_PYTHON_UTF8, checked).apply()
        })
        termCard.addView(toggleRow("PYTHONDONTWRITEBYTECODE=1", prefs.getBoolean(T.ENV_DONT_WRITE_BYTECODE, true)) { checked ->
            prefs.edit().putBoolean(T.ENV_DONT_WRITE_BYTECODE, checked).apply()
        })
        root.addView(termCard, cardLayoutParams())

        // 群組 4：儲存空間與工作區（對應 SharedPythonWorkspace / ActivityStateStore）
        val storageCard = sectionCard(
            title = "儲存空間與工作區",
            subtitle = "管理共用內部儲存與啟動還原策略。"
        )
        storageCard.addView(TextView(this).apply {
            text = "/storage/emulated/0/CPython"
            textSize = 11.5f
            typeface = Typeface.MONOSPACE
            setTextColor(T.InkPrimary)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = T.roundedSurface(T.CanvasPaper, T.Hairline, dp(T.RADIUS_CHIP_DP), 1)
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        storageCard.addView(toggleRow("啟動時自動還原上次開啟檔案", prefs.getBoolean(T.WORKSPACE_RESTORE_LAST, true)) { checked ->
            prefs.edit().putBoolean(T.WORKSPACE_RESTORE_LAST, checked).apply()
        })
        root.addView(storageCard, cardLayoutParams())

        // 群組 5：診斷與 Runtime 資訊
        val infoCard = sectionCard(
            title = "Runtime 資訊",
            subtitle = "檢視目前裝置、Official CPython 3.15.3 與 FFmpeg JNI 環境。"
        )
        infoCard.addView(
            secondaryButton("查看 Runtime 狀態", "cpython.settings.runtime-info") {
                status.text = "正在檢查 Runtime…"
                app.runtimeExecutor.execute {
                    val result = runCatching { app.ensureRuntime() }
                    runOnUiThread {
                        result.onSuccess { snapshot ->
                            status.text = "Runtime：${snapshot.runtimeId ?: "Official CPython"}\n狀態：${snapshot.state}\nAndroid API：${Build.VERSION.SDK_INT}\nABI：${Build.SUPPORTED_ABIS.joinToString()}"
                        }.onFailure { failure ->
                            Log.e(TAG, "Unable to inspect CPython runtime.", failure)
                            status.text = "Runtime 檢查失敗：${failure.message ?: failure.javaClass.simpleName}"
                        }
                    }
                }
            },
            LinearLayout.LayoutParams(-1, dp(42)).apply { topMargin = dp(10) }
        )
        root.addView(infoCard, cardLayoutParams())

        // 群組 6：關於與檢查更新
        val aboutCard = sectionCard(
            title = "關於",
            subtitle = "版本資訊、原始碼倉庫與檢查更新。"
        )
        aboutCard.addView(TextView(this).apply {
            text = "目前版本：v1.0.0\n授權條款：PSF / MIT\n倉庫：https://github.com/EstelleAlden/CPython"
            textSize = 12f
            setTextColor(T.InkPrimary)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = T.roundedSurface(T.CanvasPaper, T.Hairline, dp(T.RADIUS_CHIP_DP), 1)
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        aboutCard.addView(
            primaryButton("檢查更新", "cpython.settings.check-update") {
                checkForUpdates()
            }
        )
        root.addView(aboutCard, cardLayoutParams())

        scroll.addView(root)
        setContentView(scroll)
    }

    private fun checkForUpdates() {
        status.text = "正在連接 GitHub Releases…"
        app.runtimeExecutor.execute {
            val result = runCatching {
                val connection = (java.net.URL(
                    "https://api.github.com/repos/EstelleAlden/CPython/releases/latest"
                ).openConnection() as java.net.HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 10000
                    readTimeout = 15000
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("User-Agent", "CPython-Android")
                    setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
                }
                try {
                    val code = connection.responseCode
                    val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                    val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                    check(code in 200..299) {
                        "GitHub Releases API HTTP $code: ${body.take(500)}"
                    }
                    val release = org.json.JSONObject(body)
                    val tag = release.optString("tag_name").trim()
                    val htmlUrl = release.optString("html_url").trim()
                    check(tag.isNotEmpty() && htmlUrl.startsWith("https://github.com/EstelleAlden/CPython/releases/")) {
                        "GitHub returned an invalid latest-release response."
                    }
                    tag to htmlUrl
                } finally {
                    connection.disconnect()
                }
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                result.onSuccess { (tag, url) ->
                    status.text = "GitHub 最新版本：$tag"
                    android.app.AlertDialog.Builder(this)
                        .setTitle("找到最新版本 $tag")
                        .setMessage("開啟 GitHub Release 查看更新內容與安裝檔。")
                        .setNegativeButton("稍後", null)
                        .setPositiveButton("查看 Release") { _, _ ->
                            try {
                                startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)))
                            } catch (failure: Exception) {
                                Log.e(TAG, "Unable to open GitHub release page.", failure)
                                status.text = "無法開啟 Release：${failure.message ?: failure.javaClass.simpleName}"
                            }
                        }
                        .show()
                }.onFailure { failure ->
                    Log.e(TAG, "GitHub release check failed.", failure)
                    status.text = "檢查更新失敗：${failure.message ?: failure.javaClass.simpleName}"
                }
            }
        }
    }

    private fun installFromPyPi(requirementText: String) {
        val indexUrl = pypiIndexInput.text.toString().trim()
        if (indexUrl.isBlank()) {
            status.text = "PyPI JSON API 位址不可空白。"
            return
        }
        val endpointValidation = runCatching {
            org.clarestelle.cpython.packages.PyPiJsonClient(apiRoot = indexUrl)
        }
        endpointValidation.onFailure { failure ->
            status.text = "PyPI 位址無效：${failure.message ?: failure.javaClass.simpleName}"
        }
        if (endpointValidation.isFailure) return

        // 只有通過 HTTPS/API 根位址驗證後，才保存本次真正使用的索引位址。
        getSharedPreferences(T.EDITOR_PREFERENCES, MODE_PRIVATE)
            .edit()
            .putString(T.PYPI_INDEX_URL, indexUrl)
            .apply()

        status.text = "正在解析 PyPI 套件與相依套件：$requirementText …"
        app.diagnosticsLogger.record(
            RuntimeDiagnosticLevel.INFO,
            "pypi-installer",
            "install.requested",
            "requirementChars=${requirementText.length}, indexHost=${runCatching { java.net.URI(indexUrl).host }.getOrNull() ?: "invalid"}"
        )

        app.runtimeExecutor.execute {
            val result = runCatching {
                // 使用 CpythonPackageService 的正式安裝流程，取得真實 CPython marker 與統一驗證。
                app.packageService.installRequirement(
                    requirementText = requirementText,
                    indexUrl = indexUrl,
                    onProgress = { progress ->
                        runOnUiThread {
                            if (!isFinishing && !isDestroyed) {
                                val packageLabel = progress.packageName?.let { "：$it" }.orEmpty()
                                status.text = when (progress.phase) {
                                    org.clarestelle.cpython.packages.PythonPackageInstallPhase.RESOLVE ->
                                        "正在解析依賴…"
                                    org.clarestelle.cpython.packages.PythonPackageInstallPhase.DOWNLOAD ->
                                        "正在下載 Wheel$packageLabel（${progress.completed}/${progress.total}）…"
                                    org.clarestelle.cpython.packages.PythonPackageInstallPhase.INSTALL ->
                                        "正在安裝套件$packageLabel（${progress.completed}/${progress.total}）…"
                                    org.clarestelle.cpython.packages.PythonPackageInstallPhase.CLEANUP ->
                                        "正在清理暫存檔…"
                                }
                            }
                        }
                    }
                )
            }

            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                result.onSuccess { installed ->
                    app.diagnosticsLogger.record(
                        RuntimeDiagnosticLevel.INFO,
                        "pypi-installer",
                        "install.completed",
                        "installedCount=${installed.installedPackages.size}"
                    )
                    status.text = buildString {
                        append("安裝完成：${installed.installedPackages.size} 個套件")
                        installed.installedPackages.forEach { item ->
                            append("\\n${item.distribution} ${item.version}（新增 ${item.installedFiles} 個檔案，已存在 ${item.alreadyPresentFiles} 個）")
                        }
                    }
                }.onFailure { failure ->
                    app.diagnosticsLogger.record(
                        RuntimeDiagnosticLevel.ERROR,
                        "pypi-installer",
                        "install.failed",
                        "failure=${failure.message ?: failure.javaClass.name}",
                        failure
                    )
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

    private fun toggleRow(label: String, initialValue: Boolean, onChanged: (Boolean) -> Unit): Switch =
        Switch(this).apply {
            text = label
            textSize = 13f
            setTextColor(T.InkPrimary)
            isChecked = initialValue
            minHeight = dp(42)
            setOnCheckedChangeListener { _, isChecked -> onChanged(isChecked) }
        }

    private fun sectionCard(title: String, subtitle: String): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = T.roundedSurface(T.SurfaceCard, T.Hairline, dp(T.RADIUS_CARD_DP), 1)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            addView(TextView(this@SettingsActivity).apply {
                text = title
                textSize = 15.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(T.InkPrimary)
            })
            addView(TextView(this@SettingsActivity).apply {
                text = subtitle
                textSize = 12f
                setTextColor(T.InkMuted)
                setPadding(0, dp(3), 0, 0)
            })
        }

    private fun cardLayoutParams() = LinearLayout.LayoutParams(-1, -2).apply {
        topMargin = dp(12)
    }

    private fun primaryButton(label: String, desc: String, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label
            isAllCaps = false
            textSize = 13.5f
            setTextColor(Color.WHITE)
            contentDescription = desc
            background = T.rippleSurface(T.BrandAccent, T.LauncherPlum, dp(T.RADIUS_CONTROL_DP))
            setOnClickListener { onClick() }
        }.also {
            it.layoutParams = LinearLayout.LayoutParams(-1, dp(44)).apply { bottomMargin = dp(8) }
        }

    private fun secondaryButton(label: String, desc: String, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label
            isAllCaps = false
            textSize = 13f
            setTextColor(T.InkPrimary)
            contentDescription = desc
            background = T.rippleSurface(T.CanvasPaper, T.BrandTint, dp(T.RADIUS_CONTROL_DP), T.Hairline, 1)
            setOnClickListener { onClick() }
        }.also {
            it.layoutParams = LinearLayout.LayoutParams(-1, dp(42))
        }

    companion object {
        private const val TAG = "CPythonSettings"
        private const val REQUEST_WHEEL = 4201
        private const val PYTHON_VERSION = "3.15.3"
    }
}