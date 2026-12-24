package org.clarestelle.cpython.terminal

import java.io.Closeable
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 一個獨立 PTY/Shell 工作階段。
 * 呼叫端自行決定讀取執行緒與 UI；本類別不依附編輯器或 CPython Runtime。
 */
class PtySession private constructor(
    private val masterFd: Int,
    val processId: Int
) : Closeable {
    private val closed = AtomicBoolean(false)

    /** timeout 時回傳 -1；PTY 結束時回傳 0；其他情況回傳實際讀取位元組數。 */
    @Throws(IOException::class)
    fun read(buffer: ByteArray, offset: Int = 0, length: Int = buffer.size, timeoutMillis: Int = 250): Int {
        require(offset >= 0 && length >= 0 && offset + length <= buffer.size) { "Invalid buffer range." }
        require(timeoutMillis >= 0) { "timeoutMillis must not be negative." }
        checkOpen()
        if (length == 0) return 0
        return NativePty.read(masterFd, buffer, offset, length, timeoutMillis)
    }

    /** 寫入完整命令資料；遇到部分寫入會繼續，避免截斷 UTF-8 或命令。 */
    @Throws(IOException::class)
    fun write(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size) {
        require(offset >= 0 && length >= 0 && offset + length <= bytes.size) { "Invalid buffer range." }
        checkOpen()
        var written = 0
        while (written < length) {
            val count = NativePty.write(masterFd, bytes, offset + written, length - written)
            if (count <= 0) throw IOException("PTY write returned an invalid byte count: $count")
            written += count
        }
    }

    @Throws(IOException::class)
    fun resize(columns: Int, rows: Int) {
        require(columns > 0 && rows > 0) { "Terminal dimensions must be positive." }
        checkOpen()
        NativePty.resize(masterFd, columns, rows)
    }

    /** 回傳程序退出碼；逾時則回傳 null。 */
    @Throws(IOException::class)
    fun waitFor(timeoutMillis: Int = -1): Int? {
        require(timeoutMillis >= -1) { "timeoutMillis must be -1 or non-negative." }
        checkOpen()
        val result = NativePty.waitFor(processId, timeoutMillis)
        return if (result == Int.MIN_VALUE) null else result
    }

    private fun checkOpen() {
        check(!closed.get()) { "PTY session is closed." }
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            NativePty.closeSession(masterFd, processId)
        }
    }

    companion object {
        /** 啟動 App sandbox 內的互動式 Android Shell，預設 80x24。 */
        @JvmStatic
        @Throws(IOException::class)
        fun startShell(columns: Int = 80, rows: Int = 24): PtySession {
            require(columns > 0 && rows > 0) { "Terminal dimensions must be positive." }
            val result = NativePty.openShell(columns, rows)
            check(result.size == 2 && result[0] >= 0 && result[1] > 0) {
                "Native PTY returned an invalid master descriptor or process ID."
            }
            return PtySession(result[0], result[1])
        }
    }
}
