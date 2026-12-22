package org.clarestelle.cpython.packages

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID
import java.util.zip.ZipFile

data class AndroidWheelTarget(
    val pythonVersion: String,
    val abi: String,
    val minAndroidApi: Int,
    val runtimeHome: Path,
    val sitePackages: Path
) {
    init {
        require(pythonVersion.matches(Regex("""3\.\d+\.\d+"""))) { "Python version must be a full 3.x.y version." }
        require(abi in setOf("arm64-v8a", "x86_64")) { "Unsupported Android ABI: $abi" }
        require(minAndroidApi >= 24) { "Android API level must be at least 24." }
        val home = runtimeHome.toAbsolutePath().normalize()
        val packages = sitePackages.toAbsolutePath().normalize()
        require(packages != home && packages.startsWith(home)) { "sitePackages must be a child of runtimeHome." }
    }
}

data class WheelTag(val python: String, val abi: String, val platform: String)

data class WheelInspection(
    val filename: String,
    val distribution: String,
    val version: String,
    val compatibleTag: WheelTag,
    val fileCount: Int,
    val uncompressedBytes: Long
)

data class WheelInstallResult(
    val distribution: String,
    val version: String,
    val installedFiles: Int,
    val alreadyPresentFiles: Int
)

/**
 * Installs verified wheels into an app-private CPython environment.
 *
 * This first implementation deliberately accepts only wheel files and never
 * invokes a shell, Python executable, pip subprocess, or source build backend.
 */
class AndroidWheelInstaller(private val target: AndroidWheelTarget) {
    private data class WheelFilename(
        val distribution: String,
        val version: String,
        val pythonTags: List<String>,
        val abiTags: List<String>,
        val platformTags: List<String>
    )

    private data class InstallEntry(val archivePath: String, val targetPath: Path, val size: Long)

    private data class PreparedWheel(
        val inspection: WheelInspection,
        val entries: List<InstallEntry>
    )

    fun inspect(wheel: Path): WheelInspection = prepare(wheel).inspection

    @Synchronized
    fun install(wheel: Path): WheelInstallResult {
        val prepared = prepare(wheel)
        val home = target.runtimeHome.toAbsolutePath().normalize()
        val staging = home.resolve(".wheel-staging-" + UUID.randomUUID())
        val createdFiles = mutableListOf<Path>()
        val createdDirectories = mutableListOf<Path>()

        try {
            Files.createDirectories(staging)
            ZipFile(wheel.toFile()).use { archive ->
                for (entry in prepared.entries) {
                    val stagedFile = staging.resolve(entry.targetPath).normalize()
                    require(stagedFile.startsWith(staging)) { "Wheel staging path escaped its root: " + entry.archivePath }
                    Files.createDirectories(stagedFile.parent)
                    archive.getInputStream(archive.getEntry(entry.archivePath)).use { input ->
                        Files.newOutputStream(stagedFile).use { output ->
                            input.copyTo(output, DEFAULT_BUFFER_SIZE)
                        }
                    }
                    require(Files.isRegularFile(stagedFile) && Files.size(stagedFile) == entry.size) {
                        "Staged wheel file is missing or has an unexpected size: " + entry.archivePath
                    }
                }
            }

            var installed = 0
            var alreadyPresent = 0
            for (entry in prepared.entries) {
                val stagedFile = staging.resolve(entry.targetPath).normalize()
                val destination = home.resolve(entry.targetPath).normalize()
                require(destination.startsWith(home)) { "Wheel destination escaped runtimeHome: " + entry.archivePath }
                createDirectoriesTracked(destination.parent, home, createdDirectories)

                if (Files.exists(destination)) {
                    require(Files.isRegularFile(destination) && sha256(destination) == sha256(stagedFile)) {
                        "Wheel installation would overwrite an existing file: " + destination
                    }
                    alreadyPresent++
                    continue
                }

                try {
                    Files.move(stagedFile, destination, StandardCopyOption.ATOMIC_MOVE)
                } catch (_: AtomicMoveNotSupportedException) {
                    Files.move(stagedFile, destination)
                }
                createdFiles.add(destination)
                installed++
            }

            return WheelInstallResult(
                distribution = prepared.inspection.distribution,
                version = prepared.inspection.version,
                installedFiles = installed,
                alreadyPresentFiles = alreadyPresent
            )
        } catch (failure: Exception) {
            createdFiles.asReversed().forEach { runCatching { Files.deleteIfExists(it) } }
            createdDirectories.asReversed().forEach { directory ->
                runCatching {
                    if (Files.isDirectory(directory) && Files.list(directory).use { !it.findAny().isPresent }) {
                        Files.deleteIfExists(directory)
                    }
                }
            }
            throw IllegalStateException("Wheel installation failed for " + prepared.inspection.filename + ": " + failure.message, failure)
        } finally {
            deleteRecursively(staging.toFile())
        }
    }

    private fun prepare(wheel: Path): PreparedWheel {
        require(Files.isRegularFile(wheel) && Files.size(wheel) > 0L) {
            "Wheel file is missing or empty: " + wheel
        }
        val parsed = parseFilename(wheel.fileName.toString())
        val compatibleTag = findCompatibleTag(parsed)
            ?: throw IllegalArgumentException("Wheel is not compatible with Python " + target.pythonVersion + " on Android " + target.abi + ": " + wheel.fileName)

        ZipFile(wheel.toFile()).use { archive ->
            val entries = archive.entries().asSequence().toList()
            require(entries.isNotEmpty() && entries.size <= MAX_ENTRIES) { "Wheel has an invalid number of ZIP entries." }

            val seen = mutableSetOf<String>()
            var totalBytes = 0L
            for (entry in entries) {
                validateArchivePath(entry.name)
                require(seen.add(entry.name)) { "Wheel contains a duplicate ZIP path: " + entry.name }
                if (!entry.isDirectory) {
                    require(entry.size >= 0L && entry.size <= MAX_ENTRY_BYTES) {
                        "Wheel entry has an invalid or excessive uncompressed size: " + entry.name
                    }
                    totalBytes = Math.addExact(totalBytes, entry.size)
                    require(totalBytes <= MAX_TOTAL_BYTES) { "Wheel exceeds the maximum uncompressed size." }
                }
            }

            val metadataPaths = entries.filter { !it.isDirectory && it.name.endsWith(".dist-info/METADATA") }
            require(metadataPaths.size == 1) { "Wheel must contain exactly one .dist-info/METADATA file." }
            val distInfo = metadataPaths.single().name.removeSuffix("METADATA")
            val expectedDistInfo = normalizeName(parsed.distribution).replace('-', '_') + "-" + parsed.version + ".dist-info/"
            require(distInfo.equals(expectedDistInfo, ignoreCase = true)) {
                "Wheel .dist-info directory does not match its filename."
            }
            val wheelMetadataPath = distInfo + "WHEEL"
            val recordPath = distInfo + "RECORD"
            require(archive.getEntry(wheelMetadataPath) != null) { "Wheel metadata is missing: " + wheelMetadataPath }
            require(archive.getEntry(recordPath) != null) { "Wheel RECORD is missing: " + recordPath }

            val metadata = readText(archive, metadataPaths.single().name)
            val name = headerValue(metadata, "Name") ?: error("Wheel METADATA is missing Name.")
            val version = headerValue(metadata, "Version") ?: error("Wheel METADATA is missing Version.")
            require(normalizeName(name) == normalizeName(parsed.distribution)) {
                "Wheel filename distribution does not match METADATA Name."
            }
            require(version == parsed.version) { "Wheel filename version does not match METADATA Version." }

            val wheelMetadata = readText(archive, wheelMetadataPath)
            require((headerValue(wheelMetadata, "Wheel-Version") ?: "").startsWith("1.")) {
                "Unsupported or missing Wheel-Version metadata."
            }
            val declaredTags = wheelMetadata.lineSequence()
                .filter { it.startsWith("Tag:") }
                .map { it.substringAfter(':').trim() }
                .toSet()
            require(declaredTags.isNotEmpty()) { "Wheel WHEEL metadata contains no Tag entries." }
            require(declaredTags.any { it in expandTags(parsed) }) {
                "Wheel WHEEL Tag metadata does not match its filename tags."
            }

            val record = parseRecord(readText(archive, recordPath))
            val fileEntries = entries.filter { !it.isDirectory }
            val installEntries = mutableListOf<InstallEntry>()
            for (entry in fileEntries) {
                if (entry.name.endsWith(".dist-info/RECORD.jws") || entry.name.endsWith(".dist-info/RECORD.p7s")) continue
                val row = record[entry.name] ?: error("Wheel RECORD does not list " + entry.name)
                if (entry.name == recordPath) {
                    require(row.first.isEmpty() && row.second.isEmpty()) { "Wheel RECORD must not hash itself." }
                } else {
                    verifyRecordEntry(archive, entry.name, row.first, row.second, entry.size)
                }
                installEntries += InstallEntry(entry.name, mapInstallPath(entry.name, distInfo), entry.size)
            }
            require(record.keys.all { key -> fileEntries.any { it.name == key } }) {
                "Wheel RECORD references a file that is not present in the archive."
            }

            val inspection = WheelInspection(
                filename = wheel.fileName.toString(),
                distribution = name,
                version = version,
                compatibleTag = compatibleTag,
                fileCount = installEntries.size,
                uncompressedBytes = totalBytes
            )
            return PreparedWheel(inspection, installEntries)
        }
    }

    private fun mapInstallPath(archivePath: String, distInfo: String): Path {
        val dataPrefix = distInfo.removeSuffix(".dist-info/") + ".data/"
        val relative: String
        val base: Path
        if (archivePath.startsWith(dataPrefix)) {
            val dataPath = archivePath.removePrefix(dataPrefix)
            val scheme = dataPath.substringBefore('/')
            relative = dataPath.substringAfter('/', "")
            require(relative.isNotBlank()) { "Wheel .data entry has no destination path: " + archivePath }
            base = when (scheme) {
                "purelib", "platlib" -> target.sitePackages.toAbsolutePath().normalize()
                "data" -> target.runtimeHome.toAbsolutePath().normalize()
                "scripts" -> target.runtimeHome.toAbsolutePath().normalize().resolve("bin")
                "headers" -> target.runtimeHome.toAbsolutePath().normalize().resolve("include")
                else -> throw IllegalArgumentException("Unsupported wheel .data scheme: " + scheme)
            }
        } else {
            relative = archivePath
            base = target.sitePackages.toAbsolutePath().normalize()
        }
        val destination = base.resolve(relative).normalize()
        val home = target.runtimeHome.toAbsolutePath().normalize()
        require(destination.startsWith(home) && destination != home) {
            "Wheel install path escapes runtimeHome: " + archivePath
        }
        return home.relativize(destination)
    }

    private fun findCompatibleTag(filename: WheelFilename): WheelTag? {
        val targetParts = target.pythonVersion.split('.')
        val targetMajor = targetParts[0].toInt()
        val targetMinor = targetParts[1].toInt()
        val cpTag = "cp" + targetMajor + targetMinor
        val androidAbi = target.abi.replace('-', '_')

        for (python in filename.pythonTags) {
            for (abi in filename.abiTags) {
                for (platform in filename.platformTags) {
                    if (platform == "any" && abi == "none" &&
                        (python == "py3" || python == cpTag)) {
                        return WheelTag(python, abi, platform)
                    }
                    val android = ANDROID_PLATFORM.matchEntire(platform) ?: continue
                    val wheelApi = android.groupValues[1].toInt()
                    val wheelAbi = android.groupValues[2]
                    if (wheelAbi != androidAbi || wheelApi > target.minAndroidApi) continue

                    val pythonCompatible = when {
                        python == "py3" -> abi == "none"
                        python == cpTag -> abi == cpTag || abi == "abi3" || abi == "none"
                        else -> {
                            val olderCp = CP_TAG.matchEntire(python)
                            olderCp != null &&
                                olderCp.groupValues[1].toInt() == targetMajor &&
                                olderCp.groupValues[2].toInt() <= targetMinor &&
                                abi == "abi3"
                        }
                    }
                    if (pythonCompatible) return WheelTag(python, abi, platform)
                }
            }
        }
        return null
    }

    private fun parseFilename(filename: String): WheelFilename {
        val match = WHEEL_FILENAME.matchEntire(filename)
            ?: throw IllegalArgumentException("Invalid wheel filename: " + filename)
        return WheelFilename(
            distribution = match.groupValues[1],
            version = match.groupValues[2],
            pythonTags = match.groupValues[4].split('.'),
            abiTags = match.groupValues[5].split('.'),
            platformTags = match.groupValues[6].split('.')
        )
    }

    private fun expandTags(filename: WheelFilename): Set<String> =
        filename.pythonTags.flatMap { python ->
            filename.abiTags.flatMap { abi ->
                filename.platformTags.map { platform -> "$python-$abi-$platform" }
            }
        }.toSet()

    private fun validateArchivePath(name: String) {
        val normalized = if (name.endsWith('/')) name.dropLast(1) else name
        require(normalized.isNotBlank() && !normalized.startsWith('/') && !normalized.contains('\\') && !normalized.contains('\u0000')) {
            "Wheel contains an unsafe archive path: " + name
        }
        val segments = normalized.split('/')
        require(segments.none { it.isBlank() || it == "." || it == ".." }) {
            "Wheel contains an unsafe archive path: " + name
        }
    }

    private fun readText(archive: ZipFile, path: String): String {
        val entry = archive.getEntry(path) ?: error("Wheel file is missing: " + path)
        require(entry.size in 0..MAX_METADATA_BYTES) { "Wheel metadata file is too large: " + path }
        archive.getInputStream(entry).use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                require(output.size().toLong() + count <= MAX_METADATA_BYTES) {
                    "Wheel metadata file exceeds the maximum size: " + path
                }
                output.write(buffer, 0, count)
            }
            return output.toString(Charsets.UTF_8.name())
        }
    }

    private fun headerValue(content: String, header: String): String? =
        content.lineSequence().firstOrNull { it.startsWith(header + ":") }?.substringAfter(':')?.trim()

    private fun parseRecord(content: String): Map<String, Pair<String, String>> {
        val rows = linkedMapOf<String, Pair<String, String>>()
        for (line in content.lineSequence()) {
            if (line.isEmpty()) continue
            val columns = parseCsvRow(line)
            require(columns.size == 3 && columns[0].isNotBlank()) { "Wheel RECORD contains an invalid row." }
            validateArchivePath(columns[0])
            require(rows.put(columns[0], columns[1] to columns[2]) == null) {
                "Wheel RECORD contains a duplicate path: " + columns[0]
            }
        }
        return rows
    }

    private fun parseCsvRow(line: String): List<String> {
        val columns = mutableListOf<String>()
        val value = StringBuilder()
        var quoted = false
        var index = 0
        while (index < line.length) {
            val character = line[index]
            when {
                character == '"' && quoted && index + 1 < line.length && line[index + 1] == '"' -> {
                    value.append('"')
                    index++
                }
                character == '"' -> quoted = !quoted
                character == ',' && !quoted -> {
                    columns += value.toString()
                    value.setLength(0)
                }
                else -> value.append(character)
            }
            index++
        }
        require(!quoted) { "Wheel RECORD contains an unterminated quoted field." }
        columns += value.toString()
        return columns
    }

    private fun verifyRecordEntry(
        archive: ZipFile,
        path: String,
        hash: String,
        size: String,
        declaredSize: Long
    ) {
        require(hash.startsWith("sha256=")) { "Wheel RECORD entry does not use SHA-256: " + path }
        val expectedHash = hash.substringAfter('=')
        val expectedSize = size.toLongOrNull() ?: error("Wheel RECORD has an invalid size for " + path)
        require(expectedSize == declaredSize) { "Wheel RECORD size mismatch: " + path }
        val digest = MessageDigest.getInstance("SHA-256")
        var actualSize = 0L
        archive.getInputStream(archive.getEntry(path)).use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                actualSize += count
                require(actualSize <= MAX_ENTRY_BYTES) { "Wheel entry exceeds the maximum size: " + path }
                digest.update(buffer, 0, count)
            }
        }
        val actualHash = Base64.getUrlEncoder().withoutPadding().encodeToString(digest.digest())
        require(actualSize == expectedSize && actualHash == expectedHash) {
            "Wheel RECORD SHA-256 verification failed: " + path
        }
    }

    private fun createDirectoriesTracked(path: Path, root: Path, created: MutableList<Path>) {
        val missing = mutableListOf<Path>()
        var current: Path? = path
        while (current != null && current.startsWith(root) && !Files.exists(current)) {
            missing.add(current)
            current = current.parent
        }
        Files.createDirectories(path)
        created += missing.asReversed()
    }

    private fun sha256(path: Path): String {
        val digest = MessageDigest.getInstance("SHA-256")
        Files.newInputStream(path).use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun deleteRecursively(file: File) {
        if (!file.exists()) return
        if (file.isDirectory) file.listFiles()?.forEach(::deleteRecursively)
        Files.deleteIfExists(file.toPath())
    }

    private fun normalizeName(value: String): String =
        value.lowercase().replace(Regex("[-_.]+"), "-")

    companion object {
        private const val MAX_ENTRIES = 50_000
        private const val MAX_ENTRY_BYTES = 512L * 1024 * 1024
        private const val MAX_TOTAL_BYTES = 1024L * 1024 * 1024
        private const val MAX_METADATA_BYTES = 4L * 1024 * 1024
        private val WHEEL_FILENAME = Regex("""^([A-Za-z0-9_.]+)-([A-Za-z0-9_.+!]+)-(?:(\d[A-Za-z0-9_.]*)-)?([A-Za-z0-9_.]+)-([A-Za-z0-9_.]+)-([A-Za-z0-9_.]+)\.whl$""")
        private val ANDROID_PLATFORM = Regex("""android_(\d+)_(arm64_v8a|x86_64)""")
        private val CP_TAG = Regex("""cp(\d)(\d+)""")
    }
}
