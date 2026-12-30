package org.clarestelle.cpython.packages

import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.UUID

data class PyPiDownloadResponse(
    val statusCode: Int,
    val finalUrl: URL,
    val body: InputStream?,
    val errorMessage: String?
)

fun interface PyPiDownloadTransport {
    fun get(url: URL, connectTimeoutMs: Int, readTimeoutMs: Int): PyPiDownloadResponse
}

/**
 * Downloads a PyPI wheel into a verified file before publishing it to the cache path.
 *
 * The transport is injectable so JVM tests can cover failures without network access.
 */
class PyPiWheelDownloader(
    private val transport: PyPiDownloadTransport = UrlConnectionPyPiDownloadTransport(),
    private val connectTimeoutMs: Int = DEFAULT_TIMEOUT_MS,
    private val readTimeoutMs: Int = DEFAULT_TIMEOUT_MS,
    allowedDownloadHosts: Set<String> = setOf(TRUSTED_DOWNLOAD_HOST)
) {
    private val allowedDownloadHosts = allowedDownloadHosts
        .map { it.trim().lowercase() }
        .filter { it.isNotEmpty() }
        .toSet()

    init {
        require(connectTimeoutMs > 0) { "Wheel download connect timeout must be greater than zero." }
        require(readTimeoutMs > 0) { "Wheel download read timeout must be greater than zero." }
        require(this.allowedDownloadHosts.isNotEmpty()) { "At least one trusted Wheel download host is required." }
    }

    fun download(releaseFile: PyPiReleaseFile, destination: java.io.File): java.io.File {
        require(releaseFile.packageType == "bdist_wheel" && releaseFile.filename.endsWith(".whl")) {
            "PyPI release file is not a Wheel: ${releaseFile.filename}"
        }
        require(releaseFile.size in 1..AndroidWheelInstaller.MAX_ARCHIVE_BYTES) {
            "PyPI Wheel has an invalid or excessive file size: ${releaseFile.size}"
        }
        require(releaseFile.sha256.matches(SHA256_PATTERN)) {
            "PyPI Wheel has an invalid SHA-256 digest: ${releaseFile.filename}"
        }

        val sourceUrl = URL(releaseFile.url)
        validateDownloadUrl(sourceUrl)
        val output = destination.absoluteFile
        val parent = output.parentFile
        require(parent != null && parent.isDirectory) {
            "Wheel download destination directory does not exist: ${parent?.absolutePath}"
        }
        require(!output.exists()) {
            "Wheel download destination already exists: ${output.absolutePath}"
        }

        val temporary = java.io.File(parent, ".${output.name}.${UUID.randomUUID()}.part")
        var published = false
        try {
            val response = transport.get(sourceUrl, connectTimeoutMs, readTimeoutMs)
            validateDownloadUrl(response.finalUrl)
            if (response.statusCode !in 200..299) {
                response.body?.close()
                throw IOException(
                    "PyPI Wheel download failed: HTTP ${response.statusCode}: ${response.errorMessage ?: "empty error response"}"
                )
            }
            val body = response.body
                ?: throw IOException("PyPI Wheel download returned an empty response body.")
            body.use {
                WheelArchiveCache.copy(it, temporary, releaseFile.size)
            }

            require(temporary.isFile && temporary.length() > 0L) {
                "Downloaded Wheel is missing or empty: ${temporary.absolutePath}"
            }
            require(temporary.length() == releaseFile.size) {
                "Downloaded Wheel size mismatch: expected ${releaseFile.size}, received ${temporary.length()} bytes."
            }
            val actualDigest = sha256(temporary)
            require(actualDigest.equals(releaseFile.sha256, ignoreCase = true)) {
                "Downloaded Wheel SHA-256 mismatch: expected ${releaseFile.sha256}, received $actualDigest."
            }

            // 同目錄 rename 避免跨磁碟複製；先檢查目標，絕不主動覆蓋既有檔案。
            require(!output.exists() && temporary.renameTo(output)) {
                "Unable to publish verified Wheel without replacing an existing file: ${output.absolutePath}"
            }
            published = true
            require(output.isFile && output.length() == releaseFile.size && sha256(output) == actualDigest) {
                "Published Wheel failed its final file verification: ${output.absolutePath}"
            }
            return output
        } catch (failure: Throwable) {
            if (temporary.exists() && !temporary.delete()) {
                failure.addSuppressed(IOException("Unable to remove incomplete Wheel download: ${temporary.absolutePath}"))
            }
            if (published && output.exists()) {
                if (!output.delete()) {
                    failure.addSuppressed(IOException("Unable to remove invalid published Wheel: ${output.absolutePath}"))
                }
            }
            throw failure
        }
    }

    private fun sha256(file: java.io.File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun validateDownloadUrl(url: URL) {
        require(
            url.protocol.equals("https", ignoreCase = true) &&
                url.host.lowercase() in allowedDownloadHosts &&
                url.userInfo == null &&
                (url.port == -1 || url.port == 443)
        ) {
            "Untrusted PyPI Wheel download URL: $url"
        }
    }

    companion object {
        const val DEFAULT_TIMEOUT_MS = 30_000
        private const val TRUSTED_DOWNLOAD_HOST = "files.pythonhosted.org"
        private val SHA256_PATTERN = Regex("[A-Fa-f0-9]{64}")
    }
}

private class UrlConnectionPyPiDownloadTransport : PyPiDownloadTransport {
    override fun get(url: URL, connectTimeoutMs: Int, readTimeoutMs: Int): PyPiDownloadResponse {
        var currentUrl = url
        val initialHost = url.host.lowercase()
        repeat(MAX_REDIRECTS + 1) { redirectCount ->
            val connection = (currentUrl.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                instanceFollowRedirects = false
                setRequestProperty("Accept", "application/octet-stream")
                setRequestProperty("User-Agent", "CPython-Android-PackageManager")
            }
            val status = connection.responseCode
            if (status in REDIRECT_CODES) {
                val location = connection.getHeaderField("Location")
                connection.disconnect()
                if (redirectCount == MAX_REDIRECTS || location.isNullOrBlank()) {
                    throw IOException("PyPI Wheel download exceeded the redirect limit or omitted Location.")
                }
                currentUrl = URL(currentUrl, location)
                validateRedirectTarget(currentUrl, initialHost)
                return@repeat
            }

            if (status !in 200..299) {
                val message = connection.errorStream?.use { readErrorMessage(it) } ?: "empty error response"
                connection.disconnect()
                return PyPiDownloadResponse(status, currentUrl, null, message)
            }

            val stream = connection.inputStream
            val disconnectingStream = object : FilterInputStream(stream) {
                override fun close() {
                    try {
                        super.close()
                    } finally {
                        connection.disconnect()
                    }
                }
            }
            return PyPiDownloadResponse(status, currentUrl, disconnectingStream, null)
        }
        throw IOException("PyPI Wheel download redirect handling did not produce a response.")
    }

    private fun validateRedirectTarget(url: URL, initialHost: String) {
        require(
            url.protocol.equals("https", ignoreCase = true) &&
                (url.host.equals(initialHost, ignoreCase = true) ||
                    url.host.equals("files.pythonhosted.org", ignoreCase = true)) &&
                url.userInfo == null &&
                (url.port == -1 || url.port == 443)
        ) {
            "Untrusted PyPI Wheel redirect target: $url"
        }
    }

    private fun readErrorMessage(input: InputStream): String {
        val bytes = ByteArray(512)
        val count = input.read(bytes)
        return if (count <= 0) "empty error response" else String(bytes, 0, count, Charsets.UTF_8)
    }

    companion object {
        private const val MAX_REDIRECTS = 5
        private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
    }
}
