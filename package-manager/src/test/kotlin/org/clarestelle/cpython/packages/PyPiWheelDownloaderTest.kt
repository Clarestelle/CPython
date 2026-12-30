package org.clarestelle.cpython.packages

import java.io.ByteArrayInputStream
import java.io.File
import java.net.URL
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PyPiWheelDownloaderTest {
    @Test
    fun downloadsAndPublishesOnlyTheVerifiedWheel() {
        val bytes = "verified-wheel-content".toByteArray()
        val directory = Files.createTempDirectory("pypi-wheel-download").toFile()
        try {
            val destination = File(directory, "demo-1.0-py3-none-any.whl")
            val transport = FakeTransport(
                PyPiDownloadResponse(200, trustedUrl(), ByteArrayInputStream(bytes), null)
            )

            val result = PyPiWheelDownloader(transport).download(releaseFile(bytes), destination)

            assertEquals(destination.canonicalFile, result.canonicalFile)
            assertTrue(result.isFile)
            assertEquals(bytes.size.toLong(), result.length())
            assertEquals(sha256(bytes), sha256(result.readBytes()))
            assertEquals(1, directory.listFiles()?.size)
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun acceptsConfiguredSameHostPyPiMirrorDownload() {
        val bytes = "mirror-wheel".toByteArray()
        val directory = Files.createTempDirectory("pypi-wheel-mirror").toFile()
        try {
            val mirrorUrl = URL("https://mirror.example/packages/demo.whl")
            val destination = File(directory, "demo-1.0-py3-none-any.whl")
            val transport = FakeTransport(
                PyPiDownloadResponse(200, mirrorUrl, ByteArrayInputStream(bytes), null)
            )
            val result = PyPiWheelDownloader(
                transport,
                allowedDownloadHosts = setOf("mirror.example", "files.pythonhosted.org")
            ).download(releaseFile(bytes).copy(url = mirrorUrl.toString()), destination)

            assertTrue(result.isFile && result.length() > 0L)
            assertEquals(bytes.size.toLong(), result.length())
            assertEquals(sha256(bytes), sha256(result.readBytes()))
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun forwardsConfiguredConnectAndReadTimeoutsToTransport() {
        val bytes = "wheel".toByteArray()
        val directory = Files.createTempDirectory("pypi-wheel-timeouts").toFile()
        try {
            val transport = FakeTransport(
                PyPiDownloadResponse(200, trustedUrl(), ByteArrayInputStream(bytes), null)
            )
            PyPiWheelDownloader(
                transport,
                connectTimeoutMs = 30_000,
                readTimeoutMs = 45_000
            ).download(releaseFile(bytes), File(directory, "demo-1.0-py3-none-any.whl"))

            assertEquals(30_000, transport.requestedConnectTimeoutMs)
            assertEquals(45_000, transport.requestedReadTimeoutMs)
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun rejectsDigestMismatchAndRemovesTemporaryFile() {
        val bytes = "tampered-wheel".toByteArray()
        val directory = Files.createTempDirectory("pypi-wheel-bad-digest").toFile()
        try {
            val destination = File(directory, "demo-1.0-py3-none-any.whl")
            val failure = assertFailsWith<IllegalArgumentException> {
                PyPiWheelDownloader(
                    FakeTransport(PyPiDownloadResponse(200, trustedUrl(), ByteArrayInputStream(bytes), null))
                ).download(releaseFile(bytes, sha256("different".toByteArray())), destination)
            }

            assertTrue(failure.message.orEmpty().contains("SHA-256 mismatch"))
            assertFalse(destination.exists())
            assertTrue(directory.listFiles().orEmpty().isEmpty())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun rejectsSizeMismatchAndRemovesTemporaryFile() {
        val bytes = "short".toByteArray()
        val directory = Files.createTempDirectory("pypi-wheel-bad-size").toFile()
        try {
            val destination = File(directory, "demo-1.0-py3-none-any.whl")
            val failure = assertFailsWith<IllegalArgumentException> {
                PyPiWheelDownloader(
                    FakeTransport(PyPiDownloadResponse(200, trustedUrl(), ByteArrayInputStream(bytes), null))
                ).download(releaseFile(bytes).copy(size = bytes.size + 1L), destination)
            }

            assertTrue(failure.message.orEmpty().contains("size mismatch"))
            assertFalse(destination.exists())
            assertTrue(directory.listFiles().orEmpty().isEmpty())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun preservesHttpStatusAndErrorMessage() {
        val directory = Files.createTempDirectory("pypi-wheel-http-error").toFile()
        try {
            val destination = File(directory, "demo-1.0-py3-none-any.whl")
            val failure = assertFailsWith<java.io.IOException> {
                PyPiWheelDownloader(
                    FakeTransport(PyPiDownloadResponse(403, trustedUrl(), null, "Access denied"))
                ).download(releaseFile(byteArrayOf(1)), destination)
            }

            assertTrue(failure.message.orEmpty().contains("HTTP 403"))
            assertTrue(failure.message.orEmpty().contains("Access denied"))
            assertFalse(destination.exists())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun rejectsUntrustedInitialAndRedirectUrlsBeforePublishing() {
        val bytes = "wheel".toByteArray()
        val directory = Files.createTempDirectory("pypi-wheel-url-check").toFile()
        try {
            val destination = File(directory, "demo-1.0-py3-none-any.whl")
            val initialTransport = FakeTransport(
                PyPiDownloadResponse(200, trustedUrl(), ByteArrayInputStream(bytes), null)
            )
            val invalidInitial = releaseFile(bytes).copy(url = "http://files.pythonhosted.org/demo.whl")
            assertFailsWith<IllegalArgumentException> {
                PyPiWheelDownloader(initialTransport).download(invalidInitial, destination)
            }
            assertEquals(0, initialTransport.calls)

            val redirectTransport = FakeTransport(
                PyPiDownloadResponse(200, URL("https://example.com/demo.whl"), ByteArrayInputStream(bytes), null)
            )
            assertFailsWith<IllegalArgumentException> {
                PyPiWheelDownloader(redirectTransport).download(releaseFile(bytes), destination)
            }
            assertFalse(destination.exists())
            assertTrue(directory.listFiles().orEmpty().isEmpty())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun neverOverwritesAnExistingDestination() {
        val bytes = "wheel".toByteArray()
        val directory = Files.createTempDirectory("pypi-wheel-existing").toFile()
        try {
            val destination = File(directory, "demo-1.0-py3-none-any.whl")
            destination.writeText("keep-existing-file")
            val transport = FakeTransport(
                PyPiDownloadResponse(200, trustedUrl(), ByteArrayInputStream(bytes), null)
            )

            assertFailsWith<IllegalArgumentException> {
                PyPiWheelDownloader(transport).download(releaseFile(bytes), destination)
            }

            assertEquals("keep-existing-file", destination.readText())
            assertEquals(0, transport.calls)
        } finally {
            directory.deleteRecursively()
        }
    }

    private fun releaseFile(bytes: ByteArray, digest: String = sha256(bytes)) = PyPiReleaseFile(
        filename = "demo-1.0-py3-none-any.whl",
        packageType = "bdist_wheel",
        pythonVersion = "py3",
        url = trustedUrl().toString(),
        sha256 = digest,
        size = bytes.size.toLong(),
        requiresPython = null,
        yanked = false
    )

    private fun trustedUrl() = URL("https://files.pythonhosted.org/packages/demo.whl")

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private class FakeTransport(
        private val response: PyPiDownloadResponse
    ) : PyPiDownloadTransport {
        var calls = 0
            private set
        var requestedConnectTimeoutMs: Int = 0
            private set
        var requestedReadTimeoutMs: Int = 0
            private set

        override fun get(url: URL, connectTimeoutMs: Int, readTimeoutMs: Int): PyPiDownloadResponse {
            calls++
            requestedConnectTimeoutMs = connectTimeoutMs
            requestedReadTimeoutMs = readTimeoutMs
            assertTrue(connectTimeoutMs > 0)
            assertTrue(readTimeoutMs > 0)
            return response
        }
    }
}
