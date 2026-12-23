package org.clarestelle.cpython.packages

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream

/**
 * Copies a selected Wheel stream into an app-private cache file.
 *
 * This class is Android-independent so stream edge cases can be tested on the JVM.
 */
object WheelArchiveCache {
    const val MAX_ARCHIVE_BYTES = AndroidWheelInstaller.MAX_ARCHIVE_BYTES
    private const val BUFFER_SIZE = 8 * 1024

    fun copy(input: InputStream, destination: File, maxBytes: Long = MAX_ARCHIVE_BYTES): File {
        require(maxBytes > 0L) { "Maximum Wheel archive size must be greater than zero." }
        val parent = destination.absoluteFile.parentFile
        require(parent != null && parent.isDirectory) {
            "Wheel cache parent directory does not exist: ${parent?.absolutePath}"
        }
        require(!destination.exists()) {
            "Wheel cache destination already exists: ${destination.absolutePath}"
        }

        var copiedBytes = 0L
        try {
            FileOutputStream(destination).use { output ->
                val buffer = ByteArray(BUFFER_SIZE)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (count == 0) {
                        // 避免非典型 Provider 持續回傳 0 而造成背景執行緒空轉。
                        val singleByte = input.read()
                        if (singleByte < 0) break
                        require(copiedBytes < maxBytes) {
                            "Wheel archive exceeds the maximum compressed size of $maxBytes bytes."
                        }
                        output.write(singleByte)
                        copiedBytes++
                        continue
                    }

                    require(count.toLong() <= maxBytes - copiedBytes) {
                        "Wheel archive exceeds the maximum compressed size of $maxBytes bytes."
                    }
                    output.write(buffer, 0, count)
                    copiedBytes += count
                }
            }

            require(copiedBytes > 0L) { "Selected Wheel archive is empty." }
            require(destination.isFile && destination.length() == copiedBytes) {
                "Copied Wheel file is missing or has an unexpected size: ${destination.absolutePath}"
            }
            return destination
        } catch (failure: Throwable) {
            if (destination.exists() && !destination.delete()) {
                failure.addSuppressed(
                    IOException("Unable to remove incomplete Wheel cache file: ${destination.absolutePath}")
                )
            }
            throw failure
        }
    }
}
