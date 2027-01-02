package org.clarestelle.cpython.packages

/**
 * Selects a PyPI wheel that can be installed by the configured Android CPython target.
 *
 * This stage deliberately selects only binary wheels. Source distributions are not
 * buildable by AndroidWheelInstaller and are never treated as successful candidates.
 * Environment markers on a requirement must be evaluated by the dependency resolver
 * before calling this selector.
 */
class PyPiWheelSelector(
    private val target: AndroidWheelTarget,
    strictAbi: Boolean = false
) {
    private val installer = AndroidWheelInstaller(target, strictAbi)

    fun select(
        project: PyPiProjectMetadata,
        requirement: PythonRequirement
    ): PyPiReleaseFile {
        require(requirement.directUrl == null) {
            "Direct URL requirements are not supported by the PyPI wheel selector: ${requirement.original}"
        }
        require(normalizeName(project.info.name) == requirement.normalizedName) {
            "PyPI project name does not match the requirement: expected ${requirement.name}, received ${project.info.name}."
        }

        val versionSpecifiers = requirement.versionSpecifier?.let(PythonVersionSpecifiers::parse)
        val releases = project.releases.toMutableMap()
        if (project.info.version !in releases) {
            releases[project.info.version] = project.latestFiles
        }

        val orderedReleases = releases.entries.mapNotNull { (versionText, files) ->
            val version = try {
                PythonVersion.parse(versionText)
            } catch (_: IllegalArgumentException) {
                null
            }
            version?.let { Triple(versionText, it, files) }
        }.sortedWith { left, right -> right.second.compareTo(left.second) }

        var matchingVersionCount = 0
        for ((versionText, _, files) in orderedReleases) {
            if (versionSpecifiers != null && !versionSpecifiers.contains(versionText)) continue
            matchingVersionCount++

            // 先用 Installer 的同一套標籤規則篩選，避免解析器與實際安裝器判斷不一致。
            val compatibleFiles = files.mapNotNull { file ->
                if (file.packageType != "bdist_wheel" ||
                    !file.filename.endsWith(".whl", ignoreCase = true) ||
                    file.yanked ||
                    file.size !in 1..AndroidWheelInstaller.MAX_ARCHIVE_BYTES ||
                    !file.sha256.matches(SHA256_PATTERN) ||
                    !supportsPython(file.requiresPython)
                ) {
                    return@mapNotNull null
                }

                val tag = installer.compatibleTagFor(file.filename) ?: return@mapNotNull null
                file to tag
            }.sortedWith(
                compareBy<Pair<PyPiReleaseFile, WheelTag>> { compatibilityRank(it.second.python) }
                    .thenBy { compatibilityRank(it.second.abi) }
                    .thenBy { platformRank(it.second.platform) }
                    .thenByDescending { androidApiLevel(it.second.platform) }
                    .thenBy { it.first.filename }
            )

            if (compatibleFiles.isNotEmpty()) return compatibleFiles.first().first
        }

        if (matchingVersionCount == 0) {
            throw IllegalArgumentException(
                "No PyPI release of ${project.info.name} satisfies version requirement '${requirement.versionSpecifier ?: "*"}'."
            )
        }
        throw IllegalArgumentException(
            "No compatible Android CPython ${target.pythonVersion} ${target.abi} Wheel was found for ${project.info.name}; source distributions are not built."
        )
    }

    private fun supportsPython(specifier: String?): Boolean {
        if (specifier.isNullOrBlank()) return true
        return PythonVersionSpecifiers.parse(specifier).contains(target.pythonVersion)
    }

    private fun compatibilityRank(tag: String): Int {
        val targetParts = target.pythonVersion.split('.')
        val cpTag = "cp${targetParts[0]}${targetParts[1]}"
        return when (tag) {
            cpTag -> 0
            "abi3" -> 1
            "none" -> 2
            "py3" -> 3
            else -> 4
        }
    }

    private fun platformRank(platform: String): Int =
        if (platform.startsWith("android_")) 0 else 1

    private fun androidApiLevel(platform: String): Int =
        ANDROID_PLATFORM.matchEntire(platform)?.groupValues?.get(1)?.toIntOrNull() ?: 0

    private fun normalizeName(value: String): String =
        value.lowercase().replace(Regex("[-_.]+"), "-")

    companion object {
        private val SHA256_PATTERN = Regex("[A-Fa-f0-9]{64}")
        private val ANDROID_PLATFORM = Regex("""android_(\d+)_(?:arm64_v8a|x86_64)""")
    }
}
