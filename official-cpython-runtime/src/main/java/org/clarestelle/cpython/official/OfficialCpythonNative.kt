package org.clarestelle.cpython.official

import org.clarestelle.cpython.api.PythonHostCallbacks

internal class OfficialCpythonNative {
    companion object {
        init {
            System.loadLibrary("cpython_bridge")
        }

        @JvmStatic external fun initialize(home: String, standardLibrary: String, sitePackages: String, hostCallbacks: PythonHostCallbacks?, pythonUtf8Mode: Boolean, writeBytecode: Boolean)
        @JvmStatic external fun execute(code: String, sourceName: String, workingDirectory: String?): Array<String>
        @JvmStatic external fun cancelExecution(): Boolean
        @JvmStatic external fun shutdown()
    }
}
