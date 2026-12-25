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
            hint = "PyPI 套件名稱，例如 requests"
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

    private fun installFromPyPi(name: String) {
        status.text = "正在解析 PyPI 套件 $name …"
        app.runtimeExecutor.execute {
            val result = runCatching {
                app.ensureRuntime()
                val client = org.clarestelle.cpython.packages.PyPiJsonClient()
                val project = client.getProject(name)
                val requirement = org.clarestelle.cpython.packages.PythonRequirementParser.parse(name)
                val abi = android.os.Build.SUPPORTED_ABIS.first {
                    it == "arm64-v8a" || it == "x86_64"
                }
                val home = File(filesDir, "official-cpython")
                val target = org.clarestelle.cpython.packages.AndroidWheelTarget(
                    pythonVersion = "3.15.3",
                    abi = abi,
                    minAndroidApi = android.os.Build.VERSION.SDK_INT,
                    runtimeHome = home,
                    sitePackages = File(home, "site-packages")
                )
                val wheel = org.clarestelle.cpython.packages.PyPiWheelSelector(target)
                    .select(project, requirement)
                val destination = File(cacheDir, wheel.filename)
                org.clarestelle.cpython.packages.PyPiWheelDownloader().download(wheel, destination)
                check(destination.isFile && destination.length() > 0L) {
                    "PyPI download did not produce a non-empty wheel: ${destination.absolutePath}"
                }
                app.packageService.installWheel(destination)
            }
            runOnUiThread {
                result.onSuccess { installed ->
                    status.text = "安裝完成：${installed.distribution} ${installed.version}\n新增檔案：${installed.installedFiles}；已存在：${installed.alreadyPresentFiles}"
                }.onFailure { failure ->
                    Log.e(TAG, "PyPI package installation failed: $name", failure)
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
        const val EDITOR_PREFERENCES = "editor_preferences"
        const val EDITOR_FONT_SIZE_SP = "font_size_sp"
    }
}
