package org.clarestelle.cpython.packages

import java.net.URI

/**
 * A parsed PEP 508 dependency declaration.
 *
 * Marker expressions are preserved verbatim for the environment-marker evaluator;
 * this parser deliberately does not guess the target environment.
 */
data class PythonRequirement(
    val name: String,
    val normalizedName: String,
    val extras: Set<String>,
    val versionSpecifier: String?,
    val directUrl: String?,
    val marker: String?,
    val original: String
)

/** Parses PEP 508 requirement declarations without performing network or install work. */
object PythonRequirementParser {
    private val NAME_PATTERN = Regex("[A-Za-z0-9](?:[A-Za-z0-9._-]*[A-Za-z0-9])?")
    private val EXTRA_PATTERN = Regex("[A-Za-z0-9](?:[A-Za-z0-9._-]*[A-Za-z0-9])?")

    fun parse(value: String): PythonRequirement {
        require(value.isNotBlank()) { "Python requirement must not be blank." }
        val original = value.trim()
        val (requirementPart, marker) = splitMarker(original)
        val input = requirementPart.trim()
        val nameMatch = NAME_PATTERN.find(input)
        require(nameMatch != null && nameMatch.range.first == 0) {
            "Invalid Python requirement name: $value"
        }

        val name = nameMatch.value
        var index = nameMatch.range.last + 1
        val extras = linkedSetOf<String>()

        if (index < input.length && input[index] == '[') {
            val close = input.indexOf(']', startIndex = index + 1)
            require(close >= 0) { "Unterminated extras list in Python requirement: $value" }
            val extraText = input.substring(index + 1, close)
            require(extraText.isNotBlank()) { "Python requirement extras list must not be empty: $value" }
            for (rawExtra in extraText.split(',')) {
                val extra = rawExtra.trim()
                require(EXTRA_PATTERN.matches(extra)) { "Invalid Python requirement extra: $extra" }
                require(extras.add(normalizeName(extra))) { "Duplicate Python requirement extra: $extra" }
            }
            index = close + 1
        }

        val suffix = input.substring(index).trim()
        var versionSpecifier: String? = null
        var directUrl: String? = null
        if (suffix.isNotEmpty()) {
            if (suffix.startsWith("@")) {
                val url = suffix.drop(1).trim()
                require(url.isNotEmpty() && url.none(Char::isWhitespace)) {
                    "Invalid direct URL in Python requirement: $value"
                }
                val uri = try {
                    URI(url)
                } catch (failure: Exception) {
                    throw IllegalArgumentException("Invalid direct URL in Python requirement: $url", failure)
                }
                require(uri.isAbsolute && !uri.scheme.isNullOrBlank()) {
                    "Python requirement direct URL must be absolute: $url"
                }
                directUrl = url
            } else {
                val specifier = if (suffix.startsWith("(")) {
                    require(suffix.endsWith(")")) {
                        "Unterminated version specifier group in Python requirement: $value"
                    }
                    suffix.substring(1, suffix.length - 1).trim()
                } else {
                    require(!suffix.endsWith(")")) {
                        "Unexpected closing parenthesis in Python requirement: $value"
                    }
                    suffix
                }
                require(specifier.isNotBlank()) { "Python requirement version specifier must not be empty: $value" }
                PythonVersionSpecifiers.parse(specifier)
                versionSpecifier = specifier
            }
        }

        return PythonRequirement(
            name = name,
            normalizedName = normalizeName(name),
            extras = extras,
            versionSpecifier = versionSpecifier,
            directUrl = directUrl,
            marker = marker,
            original = original
        )
    }

    private fun splitMarker(value: String): Pair<String, String?> {
        var quote: Char? = null
        var escaped = false
        for (index in value.indices) {
            val character = value[index]
            if (quote != null) {
                if (escaped) {
                    escaped = false
                } else if (character == '\\') {
                    escaped = true
                } else if (character == quote) {
                    quote = null
                }
            } else {
                when (character) {
                    '\'', '"' -> quote = character
                    ';' -> {
                        val marker = value.substring(index + 1).trim()
                        require(marker.isNotEmpty()) { "Python requirement environment marker must not be empty: $value" }
                        validateMarkerQuotes(marker, value)
                        return value.substring(0, index).trim() to marker
                    }
                }
            }
        }
        require(quote == null) { "Unterminated quoted string in Python requirement: $value" }
        return value.trim() to null
    }

    private fun validateMarkerQuotes(marker: String, original: String) {
        var quote: Char? = null
        var escaped = false
        for (character in marker) {
            if (quote != null) {
                if (escaped) {
                    escaped = false
                } else if (character == '\\') {
                    escaped = true
                } else if (character == quote) {
                    quote = null
                }
            } else if (character == '\'' || character == '"') {
                quote = character
            }
        }
        require(quote == null && !escaped) {
            "Unterminated quoted string in Python requirement environment marker: $original"
        }
    }

    private fun normalizeName(value: String): String =
        value.lowercase().replace(Regex("[-_.]+"), "-")
}
