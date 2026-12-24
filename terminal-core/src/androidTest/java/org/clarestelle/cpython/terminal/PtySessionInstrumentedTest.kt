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
