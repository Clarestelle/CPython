package org.clarestelle.cpython.packages

import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WheelArchiveCacheTest {
    @Test
    fun copiesStreamAndVerifiesActualFileSize() = withTempDirectory { root ->
        val expected = "wheel archive bytes".toByteArray()
        val destination = root.resolve("package.whl").toFile()

        val result = WheelArchiveCache.copy(ByteArrayInputStream(expected), destination, 128L)

        assertEquals(destination, result)
        assertTrue(result.isFile)
        assertEquals(expected.size.toLong(), result.length())
        assertContentEquals(expected, result.readBytes())
    }

    @Test
    fun rejectsEmptyStreamAndRemovesEmptyCacheFile() = withTempDirectory { root ->
        val destination = root.resolve("empty.whl").toFile()

        assertFailsWith<IllegalArgumentException> {
            WheelArchiveCache.copy(ByteArrayInputStream(byteArrayOf()), destination, 16L)
        }

        assertFalse(destination.exists())
    }

    @Test
    fun rejectsArchiveOverLimitAndRemovesPartialCacheFile() = withTempDirectory { root ->
        val destination = root.resolve("oversized.whl").toFile()

        val failure = assertFailsWith<IllegalArgumentException> {
            WheelArchiveCache.copy(ByteArrayInputStream(ByteArray(6) { it.toByte() }), destination, 5L)
        }

        assertTrue(failure.message.orEmpty().contains("maximum compressed size"))
        assertFalse(destination.exists())
    }

    @Test
    fun retriesSingleByteReadWhenProviderReturnsZero() = withTempDirectory { root ->
        val expected = "provider-stream".toByteArray()
        val delegate = ByteArrayInputStream(expected)
        val source = object : InputStream() {
            private var returnZero = true

            override fun read(): Int = delegate.read()

            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                if (returnZero) {
                    returnZero = false
                    return 0
                }
                return delegate.read(buffer, offset, length)
            }
        }
        val destination = root.resolve("zero-read.whl").toFile()

        WheelArchiveCache.copy(source, destination, 64L)

        assertContentEquals(expected, destination.readBytes())
        assertEquals(expected.size.toLong(), destination.length())
    }

    @Test
    fun propagatesProviderReadFailureAndRemovesPartialCacheFile() = withTempDirectory { root ->
        val destination = root.resolve("failed-read.whl").toFile()
        val source = object : InputStream() {
            private var firstRead = true

            override fun read(): Int = throw IOException("provider read failed")

            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                if (firstRead) {
                    firstRead = false
                    buffer[offset] = 1
                    buffer[offset + 1] = 2
                    buffer[offset + 2] = 3
                    return 3
                }
                throw IOException("provider read failed")
            }
        }

        val failure = assertFailsWith<IOException> {
            WheelArchiveCache.copy(source, destination, 64L)
        }

        assertEquals("provider read failed", failure.message)
        assertFalse(destination.exists())
    }

    @Test
    fun rejectsInvalidLimitBeforeCreatingCacheFile() = withTempDirectory { root ->
        val destination = root.resolve("invalid-limit.whl").toFile()

        assertFailsWith<IllegalArgumentException> {
            WheelArchiveCache.copy(ByteArrayInputStream(byteArrayOf(1)), destination, 0L)
        }

        assertFalse(destination.exists())
    }

    @Test
    fun doesNotOverwriteAnExistingCacheDestination() = withTempDirectory { root ->
        val destination = root.resolve("existing.whl").toFile()
        val original = "existing content".toByteArray()
        destination.writeBytes(original)

        assertFailsWith<IllegalArgumentException> {
            WheelArchiveCache.copy(ByteArrayInputStream(byteArrayOf(1, 2, 3)), destination, 16L)
        }

        assertContentEquals(original, destination.readBytes())
    }

    private inline fun withTempDirectory(block: (Path) -> Unit) {
        val root = Files.createTempDirectory("cpython-wheel-cache-test-")
        try {
            block(root)
        } finally {
            root.toFile().deleteRecursively()
        }
    }
}
