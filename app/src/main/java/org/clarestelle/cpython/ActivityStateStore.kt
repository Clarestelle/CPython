package org.clarestelle.cpython

import android.util.AtomicFile
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.IOException

data class ActivityStateSnapshot(val source: String, val output: String, val status: String)

/** 用 AtomicFile 將大型 Activity 文字狀態存入 App 私有目錄。 */
internal class ActivityStateStore(filesDirectory: File) {
    private val stateFile = File(filesDirectory, FILE_NAME)
    private val atomicFile = AtomicFile(stateFile)

    fun save(source: String, output: String, status: String) {
        val values = listOf(source, output, status).map { it.toByteArray(Charsets.UTF_8) }
        val payloadBytes = values.sumOf { it.size.toLong() }
        val recordBytes = HEADER_BYTES + STRING_LENGTH_BYTES * STRING_COUNT + payloadBytes
        if (recordBytes > MAX_STATE_BYTES) {
            throw IOException("Activity state exceeds the ${MAX_STATE_BYTES}-byte persistence limit.")
        }

        val stream = atomicFile.startWrite()
        var finished = false
        try {
            val data = DataOutputStream(stream)
            data.writeInt(FILE_MAGIC)
            data.writeInt(FILE_VERSION)
            values.forEach { value ->
                data.writeInt(value.size)
                data.write(value)
            }
            data.flush()
            stream.fd.sync()
            atomicFile.finishWrite(stream)
            finished = true
            if (!stateFile.isFile || stateFile.length() <= 0L || stateFile.length() > MAX_STATE_BYTES) {
                throw IOException("Activity state file verification failed: ${stateFile.absolutePath}")
            }
        } catch (failure: Exception) {
            if (!finished) {
                runCatching { atomicFile.failWrite(stream) }
                    .exceptionOrNull()?.let(failure::addSuppressed)
            }
            throw failure
        }
    }

    fun restore(): ActivityStateSnapshot? {
        val backupFile = File(stateFile.path + ".bak")
        if (!stateFile.exists() && !backupFile.exists()) return null

        atomicFile.openRead().use { stream ->
            val actualBytes = stream.channel.size()
            if (actualBytes < HEADER_BYTES || actualBytes > MAX_STATE_BYTES) {
                throw IOException("Activity state file has an invalid size: $actualBytes bytes.")
            }
            val data = DataInputStream(stream)
            if (data.readInt() != FILE_MAGIC) throw IOException("Activity state file magic does not match.")
            val version = data.readInt()
            if (version != FILE_VERSION) throw IOException("Unsupported Activity state file version: $version.")

            var payloadBytes = HEADER_BYTES.toLong()
            fun readValue(): String {
                val length = data.readInt()
                if (length < 0 || length.toLong() + payloadBytes + STRING_LENGTH_BYTES > MAX_STATE_BYTES) {
                    throw IOException("Activity state string has an invalid length: $length.")
                }
                val bytes = ByteArray(length)
                try {
                    data.readFully(bytes)
                } catch (failure: EOFException) {
                    throw IOException("Activity state file ended before a string was complete.", failure)
                }
                payloadBytes += STRING_LENGTH_BYTES + length
                return String(bytes, Charsets.UTF_8)
            }

            val source = readValue()
            val output = readValue()
            val status = readValue()
            if (data.read() != -1) throw IOException("Activity state file contains unexpected trailing data.")
            return ActivityStateSnapshot(source, output, status)
        }
    }

    fun clear() {
        atomicFile.delete()
    }

    companion object {
        internal const val FILE_NAME = "activity-state-v1.bin"
        private const val FILE_MAGIC = 0x43505953
        private const val FILE_VERSION = 1
        private const val HEADER_BYTES = 8L
        private const val STRING_LENGTH_BYTES = 4L
        private const val STRING_COUNT = 3
        private const val MAX_STATE_BYTES = 64L * 1024L * 1024L
    }
}
