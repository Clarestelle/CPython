package org.clarestelle.cpython.terminal

/** JNI 邊界只暴露 PTY 與子程序原語，不承擔 UI 或 Python Runtime 工作。 */
internal class NativePty private constructor() {
    companion object {
        init {
            System.loadLibrary("terminal_core")
        }

        @JvmStatic external fun openShell(columns: Int, rows: Int): IntArray
        @JvmStatic external fun read(fd: Int, buffer: ByteArray, offset: Int, length: Int, timeoutMillis: Int): Int
        @JvmStatic external fun write(fd: Int, buffer: ByteArray, offset: Int, length: Int): Int
        @JvmStatic external fun resize(fd: Int, columns: Int, rows: Int)
        @JvmStatic external fun waitFor(pid: Int, timeoutMillis: Int): Int
        @JvmStatic external fun closeSession(fd: Int, pid: Int)
    }
}
