package org.clarestelle.cpython.packages

/**
 * A normalized PEP 440 version used by the package resolver.
 *
 * Supports epochs, release segments, pre-releases, post-releases, dev releases,
 * and local versions. Unsupported or malformed version strings fail explicitly.
 */
class PythonVersion private constructor(
    private val original: String,
    private val epoch: Long,
    private val release: List<Long>,
    private val pre: PreRelease?,
    private val post: Long?,
    private val dev: Long?,
    private val local: List<LocalSegment>?
) : Comparable<PythonVersion> {

    private data class PreRelease(val rank: Int, val number: Long)
    private data class LocalSegment(val text: String, val number: Long?) {
        fun compare(other: LocalSegment): Int {
            if (number != null && other.number != null) return number.compareTo(other.number)
            if (number != null) return 1
            if (other.number != null) return -1
            return text.compareTo(other.text)
        }
    }

    override fun compareTo(other: PythonVersion): Int {
        epoch.compareTo(other.epoch).takeIf { it != 0 }?.let { return it }
        compareRelease(release, other.release).takeIf { it != 0 }?.let { return it }

        val preResult = when {
            pre == null && other.pre == null -> 0
            pre == null && dev != null -> -1
            other.pre == null && other.dev != null -> 1
            pre == null -> 1
            other.pre == null -> -1
            else -> compareValuesBy(pre, other.pre, PreRelease::rank, PreRelease::number)
        }
        if (preResult != 0) return preResult

        compareNullable(post, other.post, absentFirst = true).takeIf { it != 0 }?.let { return it }
        compareNullable(dev, other.dev, absentFirst = false).takeIf { it != 0 }?.let { return it }
        return compareLocal(local, other.local)
    }

    private fun compareRelease(left: List<Long>, right: List<Long>): Int {
        val count = maxOf(left.size, right.size)
        for (index in 0 until count) {
            val result = (left.getOrElse(index) { 0L }).compareTo(right.getOrElse(index) { 0L })
            if (result != 0) return result
        }
        return 0
    }

    private fun compareNullable(left: Long?, right: Long?, absentFirst: Boolean): Int {
        if (left == null && right == null) return 0
        if (left == null) return if (absentFirst) -1 else 1
        if (right == null) return if (absentFirst) 1 else -1
        return left.compareTo(right)
    }

    private fun compareLocal(left: List<LocalSegment>?, right: List<LocalSegment>?): Int {
        if (left == null && right == null) return 0
        if (left == null) return -1
        if (right == null) return 1
        val count = minOf(left.size, right.size)
        for (index in 0 until count) {
            val result = left[index].compare(right[index])
            if (result != 0) return result
        }
        return left.size.compareTo(right.size)
    }

    override fun equals(other: Any?): Boolean =
        other is PythonVersion && compareTo(other) == 0

    override fun hashCode(): Int {
        val normalizedRelease = release.dropLastWhile { it == 0L }
        return listOf(epoch, normalizedRelease, pre, post, dev, local).hashCode()
    }

    override fun toString(): String = original

    companion object {
        private val VERSION_PATTERN = Regex(
            """^[vV]?(?:(\d+)!)?(\d+(?:\.\d+)*)(?:[-_.]?(alpha|a|beta|b|preview|pre|rc|c)[-_.]?(\d+))?(?:-(\d+)|[-_.]?(post|rev|r)[-_.]?(\d+))?(?:[-_.]?(dev)[-_.]?(\d*))?(?:\+([a-zA-Z0-9]+(?:[-_.][a-zA-Z0-9]+)*))?$""",
            RegexOption.IGNORE_CASE
        )

        fun parse(value: String): PythonVersion {
            val input = value.trim()
            val match = VERSION_PATTERN.matchEntire(input)
                ?: throw IllegalArgumentException("Invalid PEP 440 version: $value")
            val epoch = match.groupValues[1].ifEmpty { "0" }.toLongOrNull()
                ?: throw IllegalArgumentException("PEP 440 epoch is out of range: $value")
            val release = match.groupValues[2].split('.').map {
                it.toLongOrNull() ?: throw IllegalArgumentException("PEP 440 release segment is out of range: $value")
            }
            val preLabel = match.groupValues[3].lowercase()
            val pre = if (preLabel.isEmpty()) null else {
                val rank = when (preLabel) {
                    "a", "alpha" -> 0
                    "b", "beta" -> 1
                    else -> 2
                }
                PreRelease(rank, match.groupValues[4].toLongOrNull() ?: 0L)
            }
            val postText = match.groupValues[5].ifEmpty { match.groupValues[7] }
            val post = postText.takeIf { it.isNotEmpty() }?.toLongOrNull()
                ?: if (postText.isEmpty()) null else throw IllegalArgumentException("PEP 440 post-release is out of range: $value")
            // PEP 440 permits an omitted dev-release number; normalize it to zero.
            val dev = if (match.groupValues[8].isNotEmpty()) {
                match.groupValues[9].ifEmpty { "0" }.toLongOrNull()
                    ?: throw IllegalArgumentException("PEP 440 dev-release is out of range: $value")
            } else {
                null
            }
            val local = match.groupValues[10].takeIf { it.isNotEmpty() }?.lowercase()?.split(Regex("[-_.]"))?.map {
                LocalSegment(it, it.toLongOrNull())
            }
            return PythonVersion(input, epoch, release, pre, post, dev, local)
        }
    }
}

/** Parses and evaluates the PEP 440 version-specifier operators used in PEP 508 requirements. */
class PythonVersionSpecifiers private constructor(
    private val clauses: List<Clause>
) {
    private data class Clause(
        val operator: String,
        val versionText: String,
        val version: PythonVersion?,
        val wildcardPrefix: List<Long>?
    ) {
        fun accepts(candidateText: String, candidate: PythonVersion?): Boolean {
            if (operator == "===") return candidateText == versionText
            if (wildcardPrefix != null) {
                val matches = candidateText.substringBefore('+').substringBefore('!').split('.')
                    .mapNotNull { it.toLongOrNull() }
                val prefixMatches = matches.size >= wildcardPrefix.size &&
                    wildcardPrefix.indices.all { matches[it] == wildcardPrefix[it] }
                return if (operator == "==") prefixMatches else !prefixMatches
            }
            val actual = requireNotNull(candidate) { "A PEP 440 candidate version is required for operator $operator." }
            val expected = requireNotNull(version)
            val comparison = actual.compareTo(expected)
            return when (operator) {
                "==" -> comparison == 0
                "!=" -> comparison != 0
                "<" -> comparison < 0
                "<=" -> comparison <= 0
                ">" -> comparison > 0
                ">=" -> comparison >= 0
                "~=" -> comparison >= 0 && candidate < compatibleUpperBound(expected, versionText)
                else -> throw IllegalStateException("Unsupported version operator: $operator")
            }
        }
    }

    fun contains(version: String): Boolean {
        // === 採用原始字串比較，不要求候選值一定是 PEP 440 版本。
        val parsed = if (clauses.any { it.operator != "===" }) PythonVersion.parse(version) else null
        return clauses.all { it.accepts(version, parsed) }
    }

    companion object {
        private val CLAUSE_PATTERN = Regex("""^(===|~=|==|!=|<=|>=|<|>)\s*(\S+)\s*$""")

        fun parse(specifier: String): PythonVersionSpecifiers {
            require(specifier.isNotBlank()) { "Version specifier must not be blank." }
            val clauses = specifier.split(',').map { raw ->
                val match = CLAUSE_PATTERN.matchEntire(raw.trim())
                    ?: throw IllegalArgumentException("Invalid PEP 440 version specifier: $raw")
                val operator = match.groupValues[1]
                val versionText = match.groupValues[2]
                if (versionText.endsWith(".*")) {
                    require(operator == "==" || operator == "!=") {
                        "Wildcard versions only support == and != operators: $raw"
                    }
                    val prefix = versionText.removeSuffix(".*").split('.').map { segment ->
                        segment.toLongOrNull()
                            ?: throw IllegalArgumentException("Invalid wildcard version prefix: $raw")
                    }
                    require(prefix.isNotEmpty()) { "Wildcard version prefix must not be empty: $raw" }
                    Clause(operator, versionText, null, prefix)
                } else {
                    val version = if (operator == "===") null else PythonVersion.parse(versionText)
                    if (operator == "~=") {
                        require(versionText.split('.').size >= 2) {
                            "Compatible release operator requires at least two release segments: $raw"
                        }
                    }
                    Clause(operator, versionText, version, null)
                }
            }
            return PythonVersionSpecifiers(clauses)
        }

        private fun compatibleUpperBound(version: PythonVersion, text: String): PythonVersion {
            // 只取 release tuple，避免 post/dev/local 後綴混入相容版本上界。
            val releaseMatch = Regex("""^(?:[0-9]+!)?([0-9]+(?:\.[0-9]+)*)""").find(text)
                ?: throw IllegalArgumentException("Invalid compatible release version: $text")
            val epochPrefix = text.substringBefore('!').takeIf { '!' in text }?.plus("!")
            val parts = releaseMatch.groupValues[1].split('.').map { it.toLong() }.toMutableList()
            val incrementIndex = parts.lastIndex - 1
            parts[incrementIndex] = Math.addExact(parts[incrementIndex], 1L)
            for (index in incrementIndex + 1 until parts.size) parts[index] = 0L
            return PythonVersion.parse((epochPrefix ?: "") + parts.joinToString("."))
        }
    }
}
