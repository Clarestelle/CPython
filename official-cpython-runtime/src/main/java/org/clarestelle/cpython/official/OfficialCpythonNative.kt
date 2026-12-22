package org.clarestelle.cpython.official

internal class OfficialCpythonNative {
    companion object {
        init {
            System.loadLibrary("cpython_bridge")
        }

        @JvmStatic external fun initialize(home: String, standardLibrary: String, sitePackages: String)
        @JvmStatic external fun execute(code: String, sourceName: String, workingDirectory: String?): Array<String>
        @JvmStatic external fun shutdown()
    }
}
