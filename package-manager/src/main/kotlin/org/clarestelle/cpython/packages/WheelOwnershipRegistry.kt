package org.clarestelle.cpython.packages

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.Properties
import java.util.UUID

data class WheelFileFingerprint(val sha256: String, val sizeBytes: Long)

data class WheelOwnershipManifest(
    val packageId: String,
    val createdPaths: Set<String>,
    val claimedPaths: Set<String>,
    val createdFileFingerprints: Map<String, WheelFileFingerprint> = emptyMap()
)

/**
 * Persists which installed wheel files were created by the installer and which
 * were already present when a package claimed them.
 *
 * The registry is app-private and deliberately separate from site-packages.
 * It is the ownership prerequisite for safe future package removal and upgrades.
 */
class WheelOwnershipRegistry(runtimeHome: File) {
    private val home = runtimeHome.canonicalFile
    private val directory = File(home, INTERNAL_DIRECTORY_NAME)

    @Synchronized
    fun register(
        packageId: String,
        createdPaths: Set<String>,
        claimedPaths: Set<String>,
        createdFileFingerprints: Map<String, WheelFileFingerprint> = emptyMap()
    ) {
        require(packageId.isNotBlank()) { "Package identity must not be blank." }
        val created = createdPaths.toSet()
        val claimed = claimedPaths - created
        require(created.size + claimed.size <= MAX_PATHS) {
            "Package ownership manifest contains too many paths."
        }
        (created + claimed).forEach(::validateRelativePath)
        require(createdFileFingerprints.keys.all { it in created }) {
            "Install-time fingerprints may only reference files created by this installation."
        }
        createdFileFingerprints.forEach { (path, fingerprint) ->
            validateRelativePath(path)
            require(fingerprint.sha256.matches(Regex("[0-9a-f]{64}")) && fingerprint.sizeBytes >= 0L) {
                "Package ownership fingerprint is invalid: $path"
            }
        }

        ensureDirectory()
        val destination = manifestFile(packageId)
        val previous = if (destination.exists()) {
            readManifest(destination)
        } else {
            WheelOwnershipManifest(packageId, emptySet(), emptySet(), emptyMap())
        }
        require(previous.packageId == packageId) {
            "Package ownership manifest identity mismatch: " + destination.absolutePath
        }

        val mergedCreated = previous.createdPaths + created
        val mergedClaimed = (previous.claimedPaths + claimed) - mergedCreated
        val mergedFingerprints = previous.createdFileFingerprints + createdFileFingerprints
        saveManifest(
            destination,
            WheelOwnershipManifest(packageId, mergedCreated, mergedClaimed, mergedFingerprints)
        )
    }

    @Synchronized
    fun remove(packageId: String) {
        require(packageId.isNotBlank()) { "Package identity must not be blank." }
        if (!directory.exists()) return
        ensureDirectory()
        val manifest = manifestFile(packageId)
        if (manifest.exists()) {
            require(manifest.isFile && manifest.canonicalFile.parentFile == directory) {
                "Package ownership manifest is not a regular file inside its directory: " + manifest.absolutePath
            }
            require(manifest.delete() && !manifest.exists()) {
                "Unable to remove package ownership manifest: " + manifest.absolutePath
            }
        }
    }

    @Synchronized
    fun readAll(): List<WheelOwnershipManifest> {
        if (!directory.exists()) return emptyList()
        ensureDirectory()
        val files = directory.listFiles()
            ?: throw IllegalStateException("Unable to list package ownership manifests: " + directory.absolutePath)
        return files
            .filter { it.isFile && it.name.endsWith(".properties") }
            .sortedBy { it.name }
            .map(::readManifest)
    }

    private fun ensureDirectory() {
        if (!directory.exists()) {
            require(directory.mkdirs()) {
                "Unable to create package ownership directory: " + directory.absolutePath
            }
        }
        require(
            directory.isDirectory &&
                directory.canonicalFile.parentFile == home &&
                directory.absoluteFile.path == directory.canonicalFile.path
        ) {
            "Package ownership path is not a private directory inside Runtime Home: " + directory.absolutePath
        }
    }

    private fun manifestFile(packageId: String): File =
        File(directory, sha256Hex(packageId.toByteArray(Charsets.UTF_8)) + ".properties")

    private fun saveManifest(destination: File, manifest: WheelOwnershipManifest) {
        val properties = Properties()
        properties.setProperty("format", FORMAT_VERSION.toString())
        properties.setProperty("package", encodeHex(manifest.packageId))
        properties.setProperty("created.count", manifest.createdPaths.size.toString())
        manifest.createdPaths.sorted().forEachIndexed { index, path ->
            properties.setProperty("created." + index, encodeHex(path))
        }
        properties.setProperty("claimed.count", manifest.claimedPaths.size.toString())
        manifest.claimedPaths.sorted().forEachIndexed { index, path ->
            properties.setProperty("claimed." + index, encodeHex(path))
        }
        properties.setProperty("fingerprint.count", manifest.createdFileFingerprints.size.toString())
        manifest.createdFileFingerprints.toSortedMap().entries.forEachIndexed { index, entry ->
            properties.setProperty("fingerprint." + index + ".path", encodeHex(entry.key))
            properties.setProperty("fingerprint." + index + ".sha256", entry.value.sha256)
            properties.setProperty("fingerprint." + index + ".size", entry.value.sizeBytes.toString())
        }

        val temporary = File(directory, destination.name + "." + UUID.randomUUID() + ".tmp")
        try {
            FileOutputStream(temporary).use { output ->
                properties.store(output, "CPython wheel file ownership")
            }
            require(temporary.isFile && temporary.length() > 0L) {
                "Package ownership manifest temporary file is missing or empty: " + temporary.absolutePath
            }

            if (destination.exists()) {
                val backup = File(directory, destination.name + "." + UUID.randomUUID() + ".backup")
                require(destination.renameTo(backup)) {
                    "Unable to preserve previous package ownership manifest: " + destination.absolutePath
                }
                if (!temporary.renameTo(destination)) {
                    val restored = backup.renameTo(destination)
                    val failure = IllegalStateException(
                        "Unable to publish package ownership manifest: " + destination.absolutePath
                    )
                    if (!restored) {
                        failure.addSuppressed(
                            IllegalStateException("Unable to restore previous package ownership manifest: " + backup.absolutePath)
                        )
                    }
                    throw failure
                }
                // A stale backup is harmless and is ignored by readAll; do not lose the new manifest.
                backup.delete()
            } else {
                require(temporary.renameTo(destination)) {
                    "Unable to publish package ownership manifest: " + destination.absolutePath
                }
            }
            require(destination.isFile && destination.length() > 0L) {
                "Published package ownership manifest is missing or empty: " + destination.absolutePath
            }
        } catch (failure: Exception) {
            if (temporary.exists() && !temporary.delete()) {
                failure.addSuppressed(
                    IllegalStateException("Unable to remove temporary package ownership manifest: " + temporary.absolutePath)
                )
            }
            throw failure
        }
    }

    private fun readManifest(file: File): WheelOwnershipManifest {
        require(file.isFile && file.length() in 1..MAX_MANIFEST_BYTES) {
            "Package ownership manifest is missing, empty, or too large: " + file.absolutePath
        }
        require(file.canonicalFile.parentFile == directory) {
            "Package ownership manifest escapes its directory: " + file.absolutePath
        }
        val properties = Properties()
        FileInputStream(file).use { input -> properties.load(input) }
        val format = properties.getProperty("format")?.toIntOrNull()
        require(format == LEGACY_FORMAT_VERSION || format == FORMAT_VERSION) {
            "Unsupported package ownership manifest format: " + file.absolutePath
        }
        val packageId = decodeHex(
            properties.getProperty("package")
                ?: throw IllegalArgumentException("Package ownership manifest has no package identity.")
        )
        require(packageId.isNotBlank() && file.name == manifestFile(packageId).name) {
            "Package ownership manifest filename does not match its identity: " + file.absolutePath
        }
        val created = readPathSet(properties, "created")
        val claimed = readPathSet(properties, "claimed")
        require(created.intersect(claimed).isEmpty()) {
            "Package ownership manifest marks a path as both created and pre-existing: " + file.absolutePath
        }
        val fingerprints = if (format == LEGACY_FORMAT_VERSION) {
            emptyMap()
        } else {
            readFingerprints(properties, created)
        }
        return WheelOwnershipManifest(packageId, created, claimed, fingerprints)
    }

    private fun readPathSet(properties: Properties, prefix: String): Set<String> {
        val count = properties.getProperty(prefix + ".count")?.toIntOrNull()
            ?: throw IllegalArgumentException("Package ownership manifest has an invalid " + prefix + " count.")
        require(count in 0..MAX_PATHS) {
            "Package ownership manifest " + prefix + " count is out of range."
        }
        val paths = linkedSetOf<String>()
        repeat(count) { index ->
            val encoded = properties.getProperty(prefix + "." + index)
                ?: throw IllegalArgumentException("Package ownership manifest is missing " + prefix + " entry " + index + ".")
            val path = decodeHex(encoded)
            validateRelativePath(path)
            require(paths.add(path)) {
                "Package ownership manifest contains a duplicate path: " + path
            }
        }
        return paths
    }

    private fun readFingerprints(
        properties: Properties,
        createdPaths: Set<String>
    ): Map<String, WheelFileFingerprint> {
        val count = properties.getProperty("fingerprint.count")?.toIntOrNull()
            ?: throw IllegalArgumentException("Package ownership manifest has an invalid fingerprint count.")
        require(count in 0..MAX_PATHS) { "Package ownership manifest fingerprint count is out of range." }
        val fingerprints = linkedMapOf<String, WheelFileFingerprint>()
        repeat(count) { index ->
            val path = decodeHex(properties.getProperty("fingerprint." + index + ".path")
                ?: throw IllegalArgumentException("Package ownership manifest is missing fingerprint path $index."))
            validateRelativePath(path)
            require(path in createdPaths && !fingerprints.containsKey(path)) {
                "Package ownership manifest has an unexpected or duplicate fingerprint path: $path"
            }
            val hash = properties.getProperty("fingerprint." + index + ".sha256")
                ?: throw IllegalArgumentException("Package ownership manifest is missing fingerprint hash $index.")
            val size = properties.getProperty("fingerprint." + index + ".size")?.toLongOrNull()
                ?: throw IllegalArgumentException("Package ownership manifest has an invalid fingerprint size $index.")
            require(hash.matches(Regex("[0-9a-f]{64}")) && size >= 0L) {
                "Package ownership manifest contains an invalid fingerprint: $path"
            }
            fingerprints[path] = WheelFileFingerprint(hash, size)
        }
        return fingerprints
    }

    private fun validateRelativePath(path: String) {
        require(
            path.isNotBlank() &&
                !path.startsWith("/") &&
                !path.contains('\\') &&
                !path.contains('\u0000')
        ) { "Package ownership path is invalid: " + path }
        val segments = path.split('/')
        require(segments.none { it.isBlank() || it == "." || it == ".." }) {
            "Package ownership path is unsafe: " + path
        }
        val first = segments.first()
        require(
            first != INTERNAL_DIRECTORY_NAME &&
                !first.startsWith(".wheel-staging-") &&
                !first.startsWith(".wheel-uninstall-")
        ) {
            "Package ownership path targets a reserved Runtime Home directory: " + path
        }
        val candidate = File(home, path.replace('/', File.separatorChar)).absoluteFile
        require(candidate.canonicalFile.path == candidate.path) {
            "Package ownership path resolves through a symbolic link: " + path
        }
        require(candidate.canonicalFile.path.startsWith(home.path + File.separator)) {
            "Package ownership path escapes Runtime Home: " + path
        }
    }

    private fun encodeHex(value: String): String =
        value.toByteArray(Charsets.UTF_8).joinToString("") {
            (it.toInt() and 0xff).toString(16).padStart(2, '0')
        }

    private fun decodeHex(value: String): String {
        require(value.isNotEmpty() && value.length % 2 == 0 && value.all { it in '0'..'9' || it in 'a'..'f' }) {
            "Package ownership manifest contains invalid hexadecimal data."
        }
        val bytes = ByteArray(value.length / 2) { index ->
            value.substring(index * 2, index * 2 + 2).toInt(16).toByte()
        }
        return String(bytes, Charsets.UTF_8)
    }

    private fun sha256Hex(value: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(value).joinToString("") {
            (it.toInt() and 0xff).toString(16).padStart(2, '0')
        }

    companion object {
        const val INTERNAL_DIRECTORY_NAME = ".cpython-package-ownership"
        private const val LEGACY_FORMAT_VERSION = 1
        private const val FORMAT_VERSION = 2
        private const val MAX_PATHS = 100_000
        private const val MAX_MANIFEST_BYTES = 16L * 1024 * 1024
    }
}
