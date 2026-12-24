package org.clarestelle.cpython.terminal

import java.io.Closeable
import java.nio.charset.StandardCharsets
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * 管理獨立 PTY Shell 的生命週期與 I/O。
 *
 * 不持有 Android View、不依賴 CPython Runtime；UI 僅透過 Listener 接收原始終端位元組。
 * Listener 回呼在工作執行緒執行，呼叫端若更新畫面必須切回主執行緒。
 */
class TerminalSessionController(
    private val listener: Listener
) : Closeable {
    interface Listener {
        fun onStarted(processId: Int) {}
        fun onOutput(bytes: ByteArray)
        fun onClosed(exitCode: Int?)
        fun onFailure(failure: Throwable)
    }

    private val started = AtomicBoolean(false)
    private val closing = AtomicBoolean(false)
    private val session = AtomicReference<PtySession?>(null)
    private val readerExecutor: ExecutorService = Executors.newSingleThreadExecutor { task ->
        Thread(task, "CPython-Terminal-Reader")
    }
    private val writerExecutor: ExecutorService = Executors.newSingleThreadExecutor { task ->
        Thread(task, "CPython-Terminal-Writer")
    }

    /** 啟動互動式 Shell；每個 Controller 只允許啟動一次。 */
    fun start(columns: Int = 80, rows: Int = 24) {
        require(columns > 0 && rows > 0) { "Terminal dimensions must be positive." }
        check(started.compareAndSet(false, true)) { "Terminal session has already been started." }
        check(!closing.get()) { "Terminal session controller is closed." }

        readerExecutor.execute {
            var activeSession: PtySession? = null
            try {
                val openedSession = PtySession.startShell(columns, rows)
                activeSession = openedSession
                if (closing.get()) {
                    openedSession.close()
                    return@execute
                }
                check(session.compareAndSet(null, openedSession)) {
                    "A PTY session is already attached to this controller."
                }
                listener.onStarted(openedSession.processId)

                val buffer = ByteArray(8192)
                while (!closing.get()) {
                    val count = openedSession.read(buffer, timeoutMillis = READ_TIMEOUT_MILLIS)
                    when {
                        count > 0 -> listener.onOutput(buffer.copyOf(count))
                        count == 0 -> break
                    }
                }

                val exitCode = if (closing.get()) null else openedSession.waitFor(EXIT_WAIT_MILLIS)
                if (!closing.get()) listener.onClosed(exitCode)
            } catch (failure: Throwable) {
                if (!closing.get()) listener.onFailure(failure)
            } finally {
                session.compareAndSet(activeSession, null)
                runCatching { activeSession?.close() }
                    .onFailure { failure ->
                        if (!closing.get()) listener.onFailure(failure)
                    }
            }
        }
    }

    /** 傳送原始 UTF-8 文字；是否附加換行由呼叫端決定。 */
    fun sendText(text: String) {
        sendBytes(text.toByteArray(StandardCharsets.UTF_8))
    }

    /** 傳送原始位元組，保留控制字元及終端機輸入序列。 */
    fun sendBytes(bytes: ByteArray) {
        require(bytes.isNotEmpty()) { "Terminal input must not be empty." }
        check(!closing.get()) { "Terminal session controller is closed." }
        val input = bytes.copyOf()
        writerExecutor.execute {
            try {
                val activeSession = session.get()
                    ?: throw IllegalStateException("Terminal PTY session is not ready.")
                activeSession.write(input)
            } catch (failure: Throwable) {
                if (!closing.get()) listener.onFailure(failure)
            }
        }
    }

    /** 將終端視窗尺寸同步至 PTY，讓 Shell 收到正確的視窗大小。 */
    fun resize(columns: Int, rows: Int) {
        require(columns > 0 && rows > 0) { "Terminal dimensions must be positive." }
        check(!closing.get()) { "Terminal session controller is closed." }
        writerExecutor.execute {
            try {
                val activeSession = session.get()
                    ?: throw IllegalStateException("Terminal PTY session is not ready.")
                activeSession.resize(columns, rows)
            } catch (failure: Throwable) {
                if (!closing.get()) listener.onFailure(failure)
            }
        }
    }

    override fun close() {
        if (!closing.compareAndSet(false, true)) return
        // 先關閉 PTY 解除讀取等待，再停止工作執行緒；PtySession 自身會防止重複 close。
        runCatching { session.getAndSet(null)?.close() }
            .onFailure(listener::onFailure)
        readerExecutor.shutdownNow()
        writerExecutor.shutdownNow()
    }

    private companion object {
        const val READ_TIMEOUT_MILLIS = 250
        const val EXIT_WAIT_MILLIS = 1000
    }
}
