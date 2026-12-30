package org.clarestelle.cpython.packages

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

data class PyPiReleaseFile(
    val filename: String,
    val packageType: String,
    val pythonVersion: String,
    val url: String,
    val sha256: String,
    val size: Long,
    val requiresPython: String?,
    val yanked: Boolean
)

data class PyPiProjectInfo(
    val name: String,
    val version: String,
    val summary: String?,
    val requiresPython: String?,
    val requiresDist: List<String>,
    val projectUrls: Map<String, String>
)

data class PyPiProjectMetadata(
    val info: PyPiProjectInfo,
    val latestFiles: List<PyPiReleaseFile>,
    val releases: Map<String, List<PyPiReleaseFile>>
)

data class PyPiHttpResponse(val statusCode: Int, val body: String)

fun interface PyPiHttpTransport {
    fun get(url: URL, connectTimeoutMs: Int, readTimeoutMs: Int): PyPiHttpResponse
}

class PyPiApiException(
    val statusCode: Int,
    message: String
) : IOException("PyPI returned HTTP $statusCode: $message")

/**
 * Reads project metadata from the public PyPI JSON API.
 *
 * HTTP transport is injectable so JVM tests never need a live network connection.
 */
class PyPiJsonClient(
    private val transport: PyPiHttpTransport = UrlConnectionPyPiTransport(),
    apiRoot: String = API_ROOT,
    private val connectTimeoutMs: Int = DEFAULT_TIMEOUT_MS,
    private val readTimeoutMs: Int = DEFAULT_TIMEOUT_MS
) {
    private val apiRoot: String = apiRoot.trimEnd('/')

    init {
        require(connectTimeoutMs > 0) { "PyPI connect timeout must be greater than zero." }
        require(readTimeoutMs > 0) { "PyPI read timeout must be greater than zero." }
        val endpoint = URI(this.apiRoot)
        require(endpoint.scheme.equals("https", ignoreCase = true) && !endpoint.host.isNullOrBlank()) {
            "PyPI JSON API root must be an absolute HTTPS URL with a host."
        }
        require(endpoint.userInfo == null && endpoint.query == null && endpoint.fragment == null) {
            "PyPI JSON API root must not contain credentials, a query, or a fragment."
        }
    }

    fun getProject(projectName: String): PyPiProjectMetadata =
        fetch(projectName, version = null)

    fun getRelease(projectName: String, version: String): PyPiProjectMetadata {
        require(version.matches(VERSION_PATTERN)) { "Invalid PyPI version path segment: $version" }
        return fetch(projectName, version)
    }

    private fun fetch(projectName: String, version: String?): PyPiProjectMetadata {
        require(projectName.matches(PROJECT_NAME_PATTERN)) {
            "Invalid PyPI project name: $projectName"
        }
        val path = buildString {
            append(apiRoot)
            append('/')
            append(encodePathSegment(projectName))
            if (version != null) {
                append('/')
                append(encodePathSegment(version))
            }
            append("/json")
        }
        val response = transport.get(URL(path), connectTimeoutMs, readTimeoutMs)
        if (response.statusCode !in 200..299) {
            throw PyPiApiException(response.statusCode, extractErrorMessage(response.body))
        }
        require(response.body.isNotBlank()) { "PyPI returned an empty JSON response." }
        return try {
            parseProject(response.body)
        } catch (failure: Exception) {
            throw IOException("Unable to parse PyPI JSON response: ${failure.message}", failure)
        }
    }

    private fun parseProject(body: String): PyPiProjectMetadata {
        val root = JsonParser.parseString(body).asObject("PyPI response")
        val info = root.requiredObject("info")
        val projectInfo = PyPiProjectInfo(
            name = info.requiredString("name"),
            version = info.requiredString("version"),
            summary = info.optionalString("summary"),
            requiresPython = info.optionalString("requires_python"),
            requiresDist = info.optionalStringArray("requires_dist"),
            projectUrls = info.optionalStringMap("project_urls")
        )
        val latestFiles = root.optionalArray("urls").map { parseReleaseFile(it.asObject("release file")) }
        val releasesObject = root.optionalObject("releases")
        val releases = releasesObject?.entrySet()?.associate { (releaseVersion, files) ->
            releaseVersion to files.asArray("release files")
                .map { parseReleaseFile(it.asObject("release file")) }
        }.orEmpty()
        return PyPiProjectMetadata(projectInfo, latestFiles, releases)
    }

    private fun parseReleaseFile(file: JsonObject): PyPiReleaseFile {
        val digests = file.requiredObject("digests")
        val size = file.requiredLong("size")
        require(size >= 0L) { "PyPI release file has a negative size." }
        return PyPiReleaseFile(
            filename = file.requiredString("filename"),
            packageType = file.requiredString("packagetype"),
            pythonVersion = file.requiredString("python_version"),
            url = file.requiredString("url"),
            sha256 = digests.requiredString("sha256"),
            size = size,
            requiresPython = file.optionalString("requires_python"),
            yanked = file.optionalBoolean("yanked") ?: false
        )
    }

    private fun extractErrorMessage(body: String): String {
        if (body.isBlank()) return "empty error response"
        return try {
            val root = JsonParser.parseString(body).asObject("PyPI error response")
            root.optionalString("message")
                ?: root.optionalString("detail")
                ?: body.take(MAX_ERROR_MESSAGE_LENGTH)
        } catch (_: Exception) {
            body.take(MAX_ERROR_MESSAGE_LENGTH)
        }
    }

    private fun encodePathSegment(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8.name()).replace("+", "%20")

    companion object {
        const val API_ROOT = "https://pypi.org/pypi"
        const val DEFAULT_TIMEOUT_MS = 15_000
        private const val MAX_ERROR_MESSAGE_LENGTH = 512
        private val PROJECT_NAME_PATTERN = Regex("[A-Za-z0-9](?:[A-Za-z0-9._-]*[A-Za-z0-9])?")
        private val VERSION_PATTERN = Regex("[A-Za-z0-9][A-Za-z0-9.!+_-]*")
    }
}

private class UrlConnectionPyPiTransport : PyPiHttpTransport {
    override fun get(url: URL, connectTimeoutMs: Int, readTimeoutMs: Int): PyPiHttpResponse {
        val connection = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutMs
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "CPython-Android-PackageManager")
        }
        try {
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.use { readBounded(it) } ?: ""
            return PyPiHttpResponse(status, body)
        } finally {
            connection.disconnect()
        }
    }

    private fun readBounded(input: java.io.InputStream): String {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            if (count == 0) {
                val singleByte = input.read()
                if (singleByte < 0) break
                require(output.size() < MAX_RESPONSE_BYTES) {
                    "PyPI JSON response exceeds $MAX_RESPONSE_BYTES bytes."
                }
                output.write(singleByte)
            } else {
                require(count <= MAX_RESPONSE_BYTES - output.size()) {
                    "PyPI JSON response exceeds $MAX_RESPONSE_BYTES bytes."
                }
                output.write(buffer, 0, count)
            }
        }
        return output.toString(StandardCharsets.UTF_8.name())
    }

    companion object {
        private const val MAX_RESPONSE_BYTES = 16 * 1024 * 1024
    }
}

private fun JsonElement.asObject(description: String): JsonObject {
    require(isJsonObject) { "$description must be a JSON object." }
    return asJsonObject
}

private fun JsonElement.asArray(description: String) =
    run {
        require(isJsonArray) { "$description must be a JSON array." }
        asJsonArray
    }

private fun JsonObject.requiredObject(name: String): JsonObject {
    val value = get(name) ?: throw IllegalArgumentException("PyPI JSON is missing '$name'.")
    return value.asObject("'$name'")
}

private fun JsonObject.optionalObject(name: String): JsonObject? =
    get(name)?.takeUnless { it.isJsonNull }?.asObject("'$name'")

private fun JsonObject.requiredString(name: String): String {
    val value = get(name)
    require(value != null && value.isJsonPrimitive && value.asJsonPrimitive.isString) {
        "PyPI JSON field '$name' must be a string."
    }
    return value.asString
}

private fun JsonObject.optionalString(name: String): String? {
    val value = get(name) ?: return null
    if (value.isJsonNull) return null
    require(value.isJsonPrimitive && value.asJsonPrimitive.isString) {
        "PyPI JSON field '$name' must be a string or null."
    }
    return value.asString
}

private fun JsonObject.requiredLong(name: String): Long {
    val value = get(name)
    require(value != null && value.isJsonPrimitive && value.asJsonPrimitive.isNumber) {
        "PyPI JSON field '$name' must be a number."
    }
    return value.asLong
}

private fun JsonObject.optionalBoolean(name: String): Boolean? {
    val value = get(name) ?: return null
    if (value.isJsonNull) return null
    require(value.isJsonPrimitive && value.asJsonPrimitive.isBoolean) {
        "PyPI JSON field '$name' must be a boolean or null."
    }
    return value.asBoolean
}

private fun JsonObject.optionalArray(name: String) =
    get(name)?.takeUnless { it.isJsonNull }?.asArray("'$name'") ?: com.google.gson.JsonArray()

private fun JsonObject.optionalStringArray(name: String): List<String> {
    val value = get(name) ?: return emptyList()
    if (value.isJsonNull) return emptyList()
    return value.asArray("'$name'").map { element ->
        require(element.isJsonPrimitive && element.asJsonPrimitive.isString) {
            "PyPI JSON array '$name' must contain only strings."
        }
        element.asString
    }
}

private fun JsonObject.optionalStringMap(name: String): Map<String, String> {
    val value = get(name) ?: return emptyMap()
    if (value.isJsonNull) return emptyMap()
    val objectValue = value.asObject("'$name'")
    return objectValue.entrySet().associate { (key, element) ->
        require(element.isJsonPrimitive && element.asJsonPrimitive.isString) {
            "PyPI JSON map '$name' must contain only string values."
        }
        key to element.asString
    }
}
