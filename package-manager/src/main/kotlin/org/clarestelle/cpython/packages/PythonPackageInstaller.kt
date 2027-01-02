package org.clarestelle.cpython.packages

import java.io.File
import java.io.IOException
import java.util.UUID

enum class PythonPackageInstallPhase {
    RESOLVE,
    DOWNLOAD,
    INSTALL,
    CLEANUP
}

data class PythonPackageInstallProgress(
    val phase: PythonPackageInstallPhase,
    val packageName: String?,
    val completed: Int,
    val total: Int
)

data class PythonPackageInstallResult(
    val rootRequirement: String,
    val installedPackages: List<WheelInstallResult>
)

class PythonPackageInstallException(
    val phase: PythonPackageInstallPhase,
    val failedPackage: String?,
    val installedPackages: List<WheelInstallResult>,
    cause: Throwable
) : Exception(
    "Python package installation failed during ${phase.name.lowercase()}" +
        (failedPackage?.let { " for $it" } ?: "") +
        ": ${cause.message ?: cause.javaClass.simpleName}",
    cause
)

/**
 * Resolves and downloads the complete PyPI dependency graph before changing site-packages.
 *
 * The caller supplies the real target marker environment and the install callback, so this
 * orchestration remains JVM-testable and does not own an Android Runtime or Activity.
 */
class PythonPackageInstaller(
    private val metadata: PyPiMetadataSource,
    private val target: AndroidWheelTarget,
    private val cacheRoot: File,
    private val downloader: PyPiWheelDownloader = PyPiWheelDownloader(),
    private val installWheel: (File) -> WheelInstallResult,
    private val strictAbi: Boolean = false
) {
    fun install(
        requirementText: String,
        environment: PythonMarkerEnvironment,
        onProgress: (PythonPackageInstallProgress) -> Unit = {}
    ): PythonPackageInstallResult {
        var phase = PythonPackageInstallPhase.RESOLVE
        var currentPackage: String? = null
        val installed = mutableListOf<WheelInstallResult>()
        var transactionDirectory: File? = null
        var completed: PythonPackageInstallResult? = null
        var failure: PythonPackageInstallException? = null

        try {
            require(cacheRoot.isDirectory || cacheRoot.mkdirs()) {
                "Unable to create PyPI package cache directory: ${cacheRoot.absolutePath}"
            }
            val transaction = File(cacheRoot, "pypi-install-${UUID.randomUUID()}")
            check(transaction.mkdirs()) {
                "Unable to create isolated PyPI transaction directory: ${transaction.absolutePath}"
            }
            transactionDirectory = transaction

            val selector = PyPiWheelSelector(target, strictAbi)
            onProgress(PythonPackageInstallProgress(phase, null, 0, 1))
            val resolver = PythonDependencyResolver(
                metadata = metadata,
                environment = environment,
                candidateFilter = { release, requirements ->
                    // 每個有效 constraint 都必須能在同一個 release 找到目標 Android wheel。
                    requirements.all { requirement ->
                        runCatching { selector.select(release, requirement) }.isSuccess
                    }
                }
            )
            val plan = resolver.resolve(requirementText)
            require(plan.packages.isNotEmpty()) {
                "PyPI dependency resolution produced an empty installation plan."
            }
            onProgress(PythonPackageInstallProgress(phase, null, 1, 1))

            phase = PythonPackageInstallPhase.DOWNLOAD
            val selectedWheels = plan.packages.map { resolved ->
                currentPackage = resolved.name
                val release = metadata.getRelease(resolved.name, resolved.version)
                val exactRequirement = PythonRequirementParser.parse(
                    "${resolved.name}==${resolved.version}"
                )
                resolved to selector.select(release, exactRequirement)
            }

            val downloadedWheels = mutableListOf<Pair<ResolvedPythonPackage, File>>()
            selectedWheels.forEachIndexed { index, (resolved, wheel) ->
                currentPackage = resolved.name
                val destination = File(transaction, wheel.filename)
                downloader.download(wheel, destination)
                check(destination.isFile && destination.length() > 0L &&
                    destination.length() == wheel.size
                ) {
                    "Downloaded Wheel failed final file verification: ${destination.absolutePath}"
                }
                downloadedWheels += resolved to destination
                onProgress(
                    PythonPackageInstallProgress(
                        phase,
                        resolved.name,
                        index + 1,
                        selectedWheels.size
                    )
                )
            }

            // 只有全部 wheel 下載、大小及 SHA-256 驗證完成後，才開始寫入 site-packages。
            phase = PythonPackageInstallPhase.INSTALL
            downloadedWheels.forEachIndexed { index, (resolved, wheelFile) ->
                currentPackage = resolved.name
                val result = installWheel(wheelFile)
                installed += result
                onProgress(
                    PythonPackageInstallProgress(
                        phase,
                        resolved.name,
                        index + 1,
                        downloadedWheels.size
                    )
                )
            }

            completed = PythonPackageInstallResult(
                rootRequirement = plan.rootRequirement,
                installedPackages = installed.toList()
            )
        } catch (problem: Exception) {
            failure = if (problem is PythonPackageInstallException) {
                problem
            } else {
                PythonPackageInstallException(
                    phase = phase,
                    failedPackage = currentPackage,
                    installedPackages = installed.toList(),
                    cause = problem
                )
            }
        }

        val transaction = transactionDirectory
        if (transaction != null && transaction.exists() && !transaction.deleteRecursively()) {
            val cleanupFailure = IOException(
                "Unable to remove PyPI transaction directory: ${transaction.absolutePath}"
            )
            if (failure != null) {
                failure.addSuppressed(cleanupFailure)
            } else {
                failure = PythonPackageInstallException(
                    phase = PythonPackageInstallPhase.CLEANUP,
                    failedPackage = currentPackage,
                    installedPackages = installed.toList(),
                    cause = cleanupFailure
                )
            }
        }

        failure?.let { throw it }
        return checkNotNull(completed) {
            "PyPI package installation ended without a result or an exception."
        }
    }
}
