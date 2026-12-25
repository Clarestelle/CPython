package org.clarestelle.cpython

import android.util.AtomicFile
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.util.zip.CRC32
import java.util.zip.CheckedInputStream
import java.util.zip.CheckedOutputStream

data class ActivityStateSnapshot(val source: String, val output: String, val status: String)

/** 用 AtomicFile 將大型 Activity 文字狀態存入 App 私有目錄。 */
internal class ActivityStateStore(
    filesDirectory: File,
    fileName: String = FILE_NAME
) {
    private val stateFile = File(filesDirectory, fileName)
    private val atomicFile = AtomicFile(stateFile)

    fun save(source: String, output: String, status: String) {
        val values = listOf(source, output, status).map { it.toByteArray(Charsets.UTF_8) }
        val payloadBytes = values.sumOf { it.size.toLong() }
        val recordBytes =
            HEADER_BYTES + STRING_LENGTH_BYTES * STRING_COUNT + payloadBytes + CHECKSUM_BYTES
        if (recordBytes > MAX_STATE_BYTES) {
            throw IOException("Activity state exceeds the ${MAX_STATE_BYTES}-byte persistence limit.")
        }

        val stream = atomicFile.startWrite()
        var finished = false
        try {
            val checksum = CRC32()
            val checkedStream = CheckedOutputStream(stream, checksum)
            val data = DataOutputStream(checkedStream)
            data.writeInt(FILE_MAGIC)
            data.writeInt(FILE_VERSION)
            values.forEach { value ->
                data.writeInt(value.size)
                data.write(value)
            }
            data.flush()
            // 校驗碼本身不納入 CRC32，避免讀取時產生循環計算。
            DataOutputStream(stream).apply {
                writeInt(checksum.value.toInt())
                flush()
            }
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
            if (actualBytes < HEADER_BYTES + STRING_LENGTH_BYTES * STRING_COUNT || actualBytes > MAX_STATE_BYTES) {
                throw IOException("Activity state file has an invalid size: $actualBytes bytes.")
            }
            val checksum = CRC32()
            val checkedStream = CheckedInputStream(stream, checksum)
            val data = DataInputStream(checkedStream)
            if (data.readInt() != FILE_MAGIC) throw IOException("Activity state file magic does not match.")
            val version = data.readInt()
            if (version != LEGACY_FILE_VERSION && version != FILE_VERSION) {
                throw IOException("Unsupported Activity state file version: $version.")
            }
            val checksumBytes = if (version == FILE_VERSION) CHECKSUM_BYTES else 0L
            val minimumBytes = HEADER_BYTES + STRING_LENGTH_BYTES * STRING_COUNT + checksumBytes
            if (actualBytes < minimumBytes) {
                throw IOException("Activity state file is truncated: $actualBytes bytes; expected at least $minimumBytes.")
            }

            var payloadBytes = HEADER_BYTES.toLong()
            fun readValue(): String {
                val length = data.readInt()
                if (
                    length < 0 ||
                    length.toLong() + payloadBytes + STRING_LENGTH_BYTES + checksumBytes > MAX_STATE_BYTES
                ) {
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
            if (version == FILE_VERSION) {
                val actualChecksum = checksum.value
                val expectedChecksum = data.readInt().toLong() and 0xffffffffL
                if (actualChecksum != expectedChecksum) {
                    throw IOException(
                        "Activity state file checksum does not match: expected $expectedChecksum, " +
                            "calculated $actualChecksum."
                    )
                }
            }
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
        private const val LEGACY_FILE_VERSION = 1
        private const val FILE_VERSION = 2
        private const val HEADER_BYTES = 8L
        private const val STRING_LENGTH_BYTES = 4L
        private const val STRING_COUNT = 3
        private const val CHECKSUM_BYTES = 4L
        private const val MAX_STATE_BYTES = 64L * 1024L * 1024L
    }
}
