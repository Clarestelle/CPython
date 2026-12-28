package org.clarestelle.cpython.packages

/**
 * Network boundary for dependency resolution. Tests inject an in-memory implementation.
 */
interface PyPiMetadataSource {
    fun getProject(projectName: String): PyPiProjectMetadata
    fun getRelease(projectName: String, version: String): PyPiProjectMetadata
}

class PyPiJsonMetadataSource(
    private val client: PyPiJsonClient
) : PyPiMetadataSource {
    override fun getProject(projectName: String): PyPiProjectMetadata =
        client.getProject(projectName)

    override fun getRelease(projectName: String, version: String): PyPiProjectMetadata =
        client.getRelease(projectName, version)
}

data class ResolvedPythonPackage(
    val name: String,
    val version: String,
    val extras: Set<String>,
    val requiresDist: List<String>
)

data class PythonInstallPlan(
    val rootRequirement: String,
    val packages: List<ResolvedPythonPackage>
)

/**
 * Resolves a complete dependency graph without downloading or modifying the environment.
 *
 * Candidate versions are tried newest-first. If a later dependency makes a selected
 * version invalid, resolution backtracks to the next candidate instead of accepting
 * an inconsistent plan.
 */
class PythonDependencyResolver(
    private val metadata: PyPiMetadataSource,
    private val environment: PythonMarkerEnvironment,
    private val maxPackages: Int = DEFAULT_MAX_PACKAGES,
    private val maxResolutionAttempts: Int = DEFAULT_MAX_RESOLUTION_ATTEMPTS,
    // App 可注入目標 wheel 相容性檢查；純 JVM 呼叫端預設維持原有版本解析行為。
    private val candidateFilter: (PyPiProjectMetadata, List<PythonRequirement>) -> Boolean = { _, _ -> true }
) {
    init {
        require(maxPackages > 0) { "Maximum package count must be positive." }
        require(maxResolutionAttempts > 0) { "Maximum resolution attempts must be positive." }
    }

    fun resolve(requirementText: String): PythonInstallPlan {
        val root = PythonRequirementParser.parse(requirementText)
        require(root.directUrl == null) {
            "Direct URL requirements are not supported by PyPI dependency resolution: ${root.original}"
        }
        require(root.marker == null || PythonEnvironmentMarker.evaluate(
            root.marker,
            environment.withExtra("")
        )) {
            "Root requirement marker does not match the target Python environment: ${root.original}"
        }

        val context = ResolutionContext()
        val initial = ResolutionState(root)
        initial.pending += root.copy(marker = null)
        val resolved = resolveState(initial, context)
            ?: throw IllegalArgumentException(
                "Unable to resolve compatible PyPI dependency versions for '${root.original}'."
            )

        val packages = resolved.selected.entries
            .sortedBy { it.key }
            .map { (name, project) ->
                ResolvedPythonPackage(
                    name = name,
                    version = project.info.version,
                    extras = resolved.extras[name].orEmpty().toSortedSet(),
                    requiresDist = project.info.requiresDist
                )
            }
        return PythonInstallPlan(root.original, packages)
    }

    private fun resolveState(
        state: ResolutionState,
        context: ResolutionContext
    ): ResolutionState? {
        context.attempts++
        require(context.attempts <= maxResolutionAttempts) {
            "Dependency resolution exceeded $maxResolutionAttempts candidate attempts."
        }

        while (true) {
            while (state.pending.isNotEmpty()) {
                val requirement = state.pending.removeAt(0)
                if (requirement.directUrl != null) {
                    throw IllegalArgumentException(
                        "Direct URL dependency is not supported: ${requirement.original}"
                    )
                }
                val name = requirement.normalizedName
                val requirements = state.constraints.getOrPut(name) { mutableListOf() }
                if (requirements.none { it.original == requirement.original }) {
                    requirements += requirement
                }
                state.extras.getOrPut(name) { linkedSetOf() }.addAll(requirement.extras)

                val selected = state.selected[name]
                if (selected != null && !satisfiesAll(selected.info.version, requirements)) {
                    return null
                }
            }

            var expandedAny = false
            for ((name, project) in state.selected) {
                val contexts = (listOf("") + state.extras[name].orEmpty().sorted()).distinct()
                val expanded = state.expandedExtras.getOrPut(name) { linkedSetOf() }
                for (extra in contexts) {
                    if (!expanded.add(extra)) continue
                    val markerEnvironment = environment.withExtra(extra)
                    for (declaration in project.info.requiresDist) {
                        val dependency = PythonRequirementParser.parse(declaration)
                        val marker = dependency.marker
                        if (marker != null &&
                            !PythonEnvironmentMarker.evaluate(marker, markerEnvironment)
                        ) {
                            continue
                        }
                        state.pending += dependency.copy(marker = null)
                        expandedAny = true
                    }
                }
            }
            if (state.pending.isNotEmpty() || expandedAny) continue
            break
        }

        for ((name, project) in state.selected) {
            if (!satisfiesAll(project.info.version, state.constraints[name].orEmpty())) {
                return null
            }
        }

        if (state.selected.size > maxPackages) {
            throw IllegalArgumentException(
                "Dependency graph exceeds the maximum of $maxPackages packages."
            )
        }

        val unresolved = state.constraints.keys
            .filterNot { it in state.selected }
            .minByOrNull { state.constraints[it].orEmpty().size }
            ?: return state

        val requirements = state.constraints.getValue(unresolved)
        val project = context.projects.getOrPut(unresolved) {
            metadata.getProject(requirements.first().name).also {
                require(normalizeName(it.info.name) == unresolved) {
                    "PyPI project name mismatch for requirement '${requirements.first().name}'."
                }
            }
        }
        val candidates = project.releases.keys
            .plus(project.info.version)
            .distinct()
            .mapNotNull { version ->
                try {
                    PythonVersion.parse(version)
                } catch (_: IllegalArgumentException) {
                    null
                }?.let { version to it }
            }
            .filter { (version, _) -> satisfiesAll(version, requirements) }
            .sortedWith { left, right -> right.second.compareTo(left.second) }

        if (candidates.isEmpty()) return null

        for ((version, _) in candidates) {
            val release = context.releases.getOrPut(unresolved to version) {
                metadata.getRelease(project.info.name, version).also { result ->
                    require(normalizeName(result.info.name) == unresolved) {
                        "PyPI release project name mismatch: expected ${project.info.name}, received ${result.info.name}."
                    }
                    require(PythonVersion.parse(result.info.version) == PythonVersion.parse(version)) {
                        "PyPI returned release ${result.info.version} when ${project.info.name} $version was requested."
                    }
                }
            }
            // 先排除沒有目標平台安裝檔的版本，再進入依賴分支回溯。
            if (!candidateFilter(release, requirements.toList())) continue

            val branch = state.deepCopy()
            branch.selected[unresolved] = release
            val resolved = resolveState(branch, context)
            if (resolved != null) return resolved
        }
        return null
    }

    private fun satisfiesAll(
        version: String,
        requirements: List<PythonRequirement>
    ): Boolean = requirements.all { requirement ->
        requirement.versionSpecifier?.let {
            PythonVersionSpecifiers.parse(it).contains(version)
        } ?: true
    }

    private fun normalizeName(value: String): String =
        value.lowercase().replace(Regex("[-_.]+"), "-")

    private class ResolutionContext {
        val projects = mutableMapOf<String, PyPiProjectMetadata>()
        val releases = mutableMapOf<Pair<String, String>, PyPiProjectMetadata>()
        var attempts = 0
    }

    private class ResolutionState(val root: PythonRequirement) {
        val constraints = linkedMapOf<String, MutableList<PythonRequirement>>()
        val extras = linkedMapOf<String, MutableSet<String>>()
        val selected = linkedMapOf<String, PyPiProjectMetadata>()
        val expandedExtras = linkedMapOf<String, MutableSet<String>>()
        val pending = mutableListOf<PythonRequirement>()

        fun deepCopy(): ResolutionState {
            val copy = ResolutionState(root)
            constraints.forEach { (key, value) -> copy.constraints[key] = value.toMutableList() }
            extras.forEach { (key, value) -> copy.extras[key] = value.toMutableSet() }
            copy.selected.putAll(selected)
            expandedExtras.forEach { (key, value) -> copy.expandedExtras[key] = value.toMutableSet() }
            copy.pending.addAll(pending)
            return copy
        }
    }

    companion object {
        const val DEFAULT_MAX_PACKAGES = 256
        const val DEFAULT_MAX_RESOLUTION_ATTEMPTS = 4096
    }
}

private fun PythonMarkerEnvironment.withExtra(extra: String): PythonMarkerEnvironment =
    PythonMarkerEnvironment(values + ("extra" to extra))
