package org.clarestelle.cpython

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

/** Android 共用儲存空間的權限與實體目錄邊界；不持有 Editor 或 Runtime 狀態。 */
internal class SharedPythonWorkspace(context: Context) {
    private val appContext = context.applicationContext

    fun hasAccess(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && Environment.isExternalStorageManager()

    fun permissionIntent(): Intent {
        check(Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            "All-files access requires Android 11 or newer."
        }
        return Intent(
            Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
            Uri.parse("package:${appContext.packageName}")
        )
    }

    /** 建立 CPython 根目錄，並以實際寫入、大小、讀回及刪除驗證權限。 */
    fun ensureDirectory(): File {
        check(Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            "Shared CPython workspace requires Android 11 or newer."
        }
        check(hasAccess()) {
            "All-files access has not been granted. Enable it in Android app settings."
        }
        @Suppress("DEPRECATION")
        val externalRoot = Environment.getExternalStorageDirectory().canonicalFile
        val directory = File(externalRoot, "CPython").canonicalFile
        check(directory.parentFile == externalRoot) {
            "Shared Python workspace escaped shared-storage root: ${directory.absolutePath}"
        }
        if (!directory.exists() && !directory.mkdirs()) {
            throw IllegalStateException("Unable to create shared Python workspace: ${directory.absolutePath}")
        }
        check(directory.isDirectory && directory.canRead() && directory.canWrite()) {
            "Shared Python workspace is not readable and writable: ${directory.absolutePath}"
        }
        val probe = File(directory, ".cpython-access-check-${UUID.randomUUID()}.tmp")
        val payload = "CPython shared storage verification".toByteArray(Charsets.UTF_8)
        try {
            FileOutputStream(probe).use { stream ->
                stream.write(payload)
                stream.fd.sync()
            }
            check(probe.isFile && probe.length() == payload.size.toLong() && probe.length() > 0L) {
                "Shared storage write verification failed: ${probe.absolutePath}"
            }
            check(probe.readBytes().contentEquals(payload)) {
                "Shared storage read-back verification failed: ${probe.absolutePath}"
            }
        } finally {
            if (probe.exists() && !probe.delete()) {
                throw IllegalStateException("Unable to remove shared storage verification file: ${probe.absolutePath}")
            }
        }
        check(!probe.exists()) { "Shared storage verification file remains: ${probe.absolutePath}" }
        return directory
    }
}
