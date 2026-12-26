package org.clarestelle.cpython

import android.os.Build
import android.os.Looper
import android.util.Log
import org.clarestelle.cpython.api.RuntimeConfig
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

    private val installer: AndroidWheelInstaller by lazy {
        AndroidWheelInstaller(target)
    }

    fun selectWheel(
        project: org.clarestelle.cpython.packages.PyPiProjectMetadata,
        requirement: org.clarestelle.cpython.packages.PythonRequirement
    ): org.clarestelle.cpython.packages.PyPiReleaseFile =
        org.clarestelle.cpython.packages.PyPiWheelSelector(target).select(project, requirement)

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
            installer.install(wheel).also { result ->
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

    companion object {
        private const val TAG = "CPythonPackages"
        private const val PYTHON_VERSION = "3.15.3"
        private val SUPPORTED_ABIS = setOf("arm64-v8a", "x86_64")
    }
}
