package org.clarestelle.cpython.terminal

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PtySessionInstrumentedTest {
    @Test
    fun interactiveShellReadsWritesResizesAndReapsChild() {
        val session = PtySession.startShell(columns = 100, rows = 30)
        try {
            // 必須收到獨立輸出行；不能把 PTY 對輸入命令的回顯當成執行結果。
            val firstOutput = sendAndRead(session, "echo CPYTHON_TERMINAL_OK\n", "CPYTHON_TERMINAL_OK")
            assertTrue(
                "Shell did not execute the echo command: $firstOutput",
                firstOutput.lineSequence().any { it.trim() == "CPYTHON_TERMINAL_OK" }
            )

            session.resize(columns = 120, rows = 40)
            val directoryOutput = sendAndRead(
                session,
                "pwd; printf 'CPYTHON_PWD_DONE\\n'\n",
                "CPYTHON_PWD_DONE"
            )
            val outputLines = directoryOutput.lineSequence().map { it.trim() }.toList()
            assertTrue(
                "Shell pwd did not return a working directory: $directoryOutput",
                outputLines.any { it.startsWith("/") }
            )

            session.write("exit\n".toByteArray(Charsets.UTF_8))
            assertEquals("Interactive shell should exit cleanly.", 0, session.waitFor(5000))
        } finally {
            session.close()
        }
    }

    @Test
    fun controllerOwnsShellIoResizeAndShutdown() {
        val started = CountDownLatch(1)
        val resizedOutputReady = CountDownLatch(1)
        val markerOutputReady = CountDownLatch(1)
        val closed = CountDownLatch(1)
        val output = ByteArrayOutputStream()
        val exitCode = AtomicReference<Int?>(null)
        val failure = AtomicReference<Throwable?>(null)
        val controller = TerminalSessionController(
            object : TerminalSessionController.Listener {
                override fun onStarted(processId: Int) {
                    if (processId <= 0) failure.compareAndSet(null, AssertionError("Shell process id must be positive."))
                    started.countDown()
                }

                override fun onOutput(bytes: ByteArray) {
                    synchronized(output) {
                        output.write(bytes)
                        // 只接受已完成的獨立輸出行，避免把 Shell 命令回顯誤判為執行結果。
                        val completeLines = output.toString(Charsets.UTF_8.name())
                            .split('\n')
                            .map { it.trim().trimEnd('\r') }
                        if (completeLines.any { it == "35 110" }) resizedOutputReady.countDown()
                        if (completeLines.any { it == "CPYTHON_CONTROLLER_OK" }) markerOutputReady.countDown()
                    }
                }

                override fun onClosed(code: Int?) {
                    exitCode.set(code)
                    closed.countDown()
                }

                override fun onFailure(cause: Throwable) {
                    failure.compareAndSet(null, cause)
                    resizedOutputReady.countDown()
                    markerOutputReady.countDown()
                    started.countDown()
                    closed.countDown()
                }
            }
        )

        try {
            controller.start(columns = 100, rows = 30)
            assertTrue("Controller did not start the shell.", started.await(10, TimeUnit.SECONDS))
            failure.get()?.let { throw AssertionError("Controller failed to start.", it) }

            // resize 與輸入由同一 writer queue 排序，Shell 應回報 35 rows、110 columns。
            controller.resize(columns = 110, rows = 35)
            controller.sendText("stty size; printf 'CPYTHON_CONTROLLER_OK\\n'\n")
            assertTrue(
                "PTY did not report resized dimensions within 10 seconds. Output: ${synchronized(output) { output.toString(Charsets.UTF_8.name()) }}",
                resizedOutputReady.await(10, TimeUnit.SECONDS)
            )
            failure.get()?.let { throw AssertionError("Controller I/O failed while waiting for resized dimensions.", it) }

            assertTrue(
                "Controller marker was not emitted as a standalone output line within 10 seconds. Output: ${synchronized(output) { output.toString(Charsets.UTF_8.name()) }}",
                markerOutputReady.await(10, TimeUnit.SECONDS)
            )
            failure.get()?.let { throw AssertionError("Controller I/O failed while waiting for command completion.", it) }

            val captured = synchronized(output) { output.toString(Charsets.UTF_8.name()) }
            assertTrue("PTY did not report resized dimensions: $captured", captured.lineSequence().any { it.trim() == "35 110" })
            assertTrue("Controller marker was not executed: $captured", captured.lineSequence().any { it.trim() == "CPYTHON_CONTROLLER_OK" })

            controller.sendText("exit\n")
            assertTrue("Controller did not report shell shutdown.", closed.await(10, TimeUnit.SECONDS))
            failure.get()?.let { throw AssertionError("Controller failed during shutdown.", it) }
            assertEquals("Controller shell should exit cleanly.", 0, exitCode.get())
        } finally {
            controller.close()
        }
    }

    private fun sendAndRead(session: PtySession, command: String, marker: String): String {
        session.write(command.toByteArray(Charsets.UTF_8))
        val output = StringBuilder()
        val buffer = ByteArray(4096)
        val deadline = System.nanoTime() + 10_000_000_000L
        while (System.nanoTime() < deadline) {
            val count = session.read(buffer, timeoutMillis = 300)
            if (count > 0) {
                output.append(String(buffer, 0, count, Charsets.UTF_8))
                if (output.lineSequence().any { it.trim() == marker }) return output.toString()
            } else if (count == 0) {
                throw AssertionError("PTY reached EOF before marker $marker. Output: $output")
            }
        }
        throw AssertionError("Timed out waiting for $marker. Output: $output")
    }
}
