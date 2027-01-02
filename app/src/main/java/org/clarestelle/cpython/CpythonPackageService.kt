package org.clarestelle.cpython

import android.os.Build
import android.content.Context
import android.os.Looper
import android.util.Log
import org.clarestelle.cpython.api.RuntimeConfig
import org.clarestelle.cpython.ui.CpythonDesignTokens as T
import org.clarestelle.cpython.packages.AndroidWheelInstaller
import org.clarestelle.cpython.packages.AndroidWheelTarget
import org.clarestelle.cpython.packages.WheelInstallResult
import java.io.File

/**
 * Connects the app-owned Official CPython runtime paths to the standalone wheel installer.
 *
 * Call installWheel from CpythonApplication.runtimeExecutor; archive verification and extraction
 * are file I/O and must not run on Android's main thread.
 */
class CpythonPackageService(
    private val application: CpythonApplication,
    runtimeConfig: RuntimeConfig
) {
    // Wheel 選擇與安裝共用同一個 Target，避免 Editor 自行拼出另一套 Runtime 路徑。
    private val target: AndroidWheelTarget by lazy {
        val abi = Build.SUPPORTED_ABIS.firstOrNull { it in SUPPORTED_ABIS }
            ?: throw IllegalStateException(
                "No supported Official CPython ABI is available on this device: ${Build.SUPPORTED_ABIS.joinToString()}"
            )
        AndroidWheelTarget(
            pythonVersion = PYTHON_VERSION,
            abi = abi,
            // PEP 738 tags describe the device API floor, not the app's minSdk.
            minAndroidApi = Build.VERSION.SDK_INT,
            runtimeHome = File(runtimeConfig.runtimeHome),
            sitePackages = File(runtimeConfig.sitePackagesPath)
        )
    }

    // 每次安裝讀取最新偏好，避免 Settings 切換後仍沿用舊的 ABI 策略。
    private fun strictAbiEnabled(): Boolean =
        application.getSharedPreferences(T.EDITOR_PREFERENCES, Context.MODE_PRIVATE)
            .getBoolean(T.PYPI_STRICT_ABI, true)

    fun selectWheel(
        project: org.clarestelle.cpython.packages.PyPiProjectMetadata,
        requirement: org.clarestelle.cpython.packages.PythonRequirement
    ): org.clarestelle.cpython.packages.PyPiReleaseFile =
        org.clarestelle.cpython.packages.PyPiWheelSelector(target, strictAbiEnabled())
            .select(project, requirement)

    fun installWheel(wheel: File): WheelInstallResult {
        check(Looper.myLooper() != Looper.getMainLooper()) {
            "Wheel installation must run on a background thread."
        }
        require(wheel.isFile && wheel.length() > 0L) {
            "Wheel file is missing or empty: ${wheel.absolutePath}"
        }

        // 確保 Runtime 已建立相同的 site-packages，避免安裝到另一個環境。
        application.ensureRuntime()
        application.diagnosticsLogger.record(
            org.clarestelle.cpython.api.RuntimeDiagnosticLevel.INFO,
            "package-installer",
            "wheel.install_started",
            "filename=${wheel.name}, sizeBytes=${wheel.length()}"
        )
        Log.i(TAG, "Starting wheel installation: ${wheel.name}, size=${wheel.length()} bytes.")
        return try {
            AndroidWheelInstaller(target, strictAbiEnabled()).install(wheel).also { result ->
                application.diagnosticsLogger.record(
                    org.clarestelle.cpython.api.RuntimeDiagnosticLevel.INFO,
                    "package-installer",
                    "wheel.install_completed",
                    "distribution=${result.distribution}, version=${result.version}, installedFiles=${result.installedFiles}, alreadyPresentFiles=${result.alreadyPresentFiles}"
                )
                Log.i(
                    TAG,
                    "Wheel installation completed: distribution=${result.distribution}, version=${result.version}, installedFiles=${result.installedFiles}, alreadyPresentFiles=${result.alreadyPresentFiles}."
                )
            }
        } catch (failure: Exception) {
            application.diagnosticsLogger.record(
                org.clarestelle.cpython.api.RuntimeDiagnosticLevel.ERROR,
                "package-installer",
                "wheel.install_failed",
                "filename=${wheel.name}: ${failure.message ?: failure.javaClass.name}",
                failure
            )
            Log.e(TAG, "Wheel installation failed: ${wheel.name}.", failure)
            throw failure
        }
    }


    /**
     * Resolves the complete PyPI dependency graph and installs only after every wheel is verified.
     * Must be called from the app's runtimeExecutor, never from the UI thread.
     */
    fun installRequirement(
        requirementText: String,
        indexUrl: String = org.clarestelle.cpython.packages.PyPiJsonClient.API_ROOT,
        onProgress: (org.clarestelle.cpython.packages.PythonPackageInstallProgress) -> Unit = {}
    ): org.clarestelle.cpython.packages.PythonPackageInstallResult {
        check(Looper.myLooper() != Looper.getMainLooper()) {
            "PyPI dependency installation must run on a background thread."
        }
        application.ensureRuntime()

        // 由實際 Official CPython 回報 PEP 508 markers，不以 Android Build 常數猜測。
        val markerSource = """
            import json
            import os
            import platform
            import sys
            implementation_version = ".".join(str(part) for part in sys.implementation.version[:3])
            print(json.dumps({
                "implementation_name": sys.implementation.name,
                "implementation_version": implementation_version,
                "os_name": os.name,
                "platform_machine": platform.machine(),
                "platform_python_implementation": platform.python_implementation(),
                "platform_release": platform.release(),
                "platform_system": platform.system(),
                "platform_version": platform.version(),
                "python_full_version": platform.python_version(),
                "python_version": f"{sys.version_info.major}.{sys.version_info.minor}",
                "sys_platform": sys.platform,
                "extra": ""
            }))
        """.trimIndent()
        val markerExecution = application.executePython(markerSource)
        check(markerExecution.exitCode == 0) {
            "Unable to inspect Official CPython marker environment: exitCode=${markerExecution.exitCode}, stderr=${markerExecution.standardError}"
        }
        val markerJson = org.json.JSONObject(markerExecution.standardOutput.trim())
        val markerValues = org.clarestelle.cpython.packages.PythonMarkerEnvironment.SUPPORTED_VARIABLES
            .associateWith { key ->
                check(markerJson.has(key)) { "Official CPython marker output is missing '$key'." }
                markerJson.getString(key)
            }
        val environment = org.clarestelle.cpython.packages.PythonMarkerEnvironment(markerValues)

        // 沿用既有偏好鍵；未提供 UI 控制時使用 30 秒預設，並限制在安全範圍。
        val timeoutSeconds = application.getSharedPreferences(T.EDITOR_PREFERENCES, Context.MODE_PRIVATE)
            .getInt(T.PYPI_TIMEOUT_SECONDS, DEFAULT_PYPI_TIMEOUT_SECONDS)
            .coerceIn(MIN_PYPI_TIMEOUT_SECONDS, MAX_PYPI_TIMEOUT_SECONDS)
        val timeoutMs = timeoutSeconds * 1_000
        val strictAbi = strictAbiEnabled()
        val wheelInstaller = AndroidWheelInstaller(target, strictAbi)

        val packageInstaller = org.clarestelle.cpython.packages.PythonPackageInstaller(
            metadata = org.clarestelle.cpython.packages.PyPiJsonMetadataSource(
                org.clarestelle.cpython.packages.PyPiJsonClient(
                    apiRoot = indexUrl,
                    connectTimeoutMs = timeoutMs,
                    readTimeoutMs = timeoutMs
                )
            ),
            target = target,
            cacheRoot = application.cacheDir,
            downloader = org.clarestelle.cpython.packages.PyPiWheelDownloader(
                connectTimeoutMs = timeoutMs,
                readTimeoutMs = timeoutMs,
                // 自訂索引只額外信任其 HTTPS 同源下載；官方 PyPI CDN 維持白名單。
                allowedDownloadHosts = setOf(
                    "files.pythonhosted.org",
                    requireNotNull(java.net.URI(indexUrl).host) {
                        "PyPI index URL must contain a valid host."
                    }
                )
            ),
            installWheel = wheelInstaller::install,
            strictAbi = strictAbi
        )
        return packageInstaller.install(requirementText, environment, onProgress)
    }

    companion object {
        private const val TAG = "CPythonPackages"
        private const val PYTHON_VERSION = "3.15.3"
        private const val DEFAULT_PYPI_TIMEOUT_SECONDS = 30
        private const val MIN_PYPI_TIMEOUT_SECONDS = 5
        private const val MAX_PYPI_TIMEOUT_SECONDS = 180
        private val SUPPORTED_ABIS = setOf("arm64-v8a", "x86_64")
    }
}
