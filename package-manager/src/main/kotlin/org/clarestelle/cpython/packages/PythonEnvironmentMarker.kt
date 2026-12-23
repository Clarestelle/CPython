package org.clarestelle.cpython.packages

/**
 * Explicit target-environment values used to evaluate PEP 508 environment markers.
 *
 * Values are injected by the caller so package resolution never silently assumes
 * that the build host and the target Android runtime are the same environment.
 */
data class PythonMarkerEnvironment(
    val values: Map<String, String>
) {
    init {
        val unsupported = values.keys - SUPPORTED_VARIABLES
        require(unsupported.isEmpty()) {
            "Unsupported Python environment marker variables: ${unsupported.sorted().joinToString()}"
        }
    }

    internal fun requireValue(name: String): String =
        values[name] ?: throw IllegalArgumentException(
            "Missing Python environment marker value for '$name'."
        )

    companion object {
        val SUPPORTED_VARIABLES: Set<String> = setOf(
            "implementation_name",
            "implementation_version",
            "os_name",
            "platform_machine",
            "platform_python_implementation",
            "platform_release",
            "platform_system",
            "platform_version",
            "python_full_version",
            "python_version",
            "sys_platform",
            "extra"
        )
    }
}

/** Parses and evaluates PEP 508 environment marker expressions. */
object PythonEnvironmentMarker {
    fun evaluate(expression: String, environment: PythonMarkerEnvironment): Boolean {
        require(expression.isNotBlank()) { "Python environment marker must not be blank." }
        return MarkerParser(expression, environment).parse()
    }

    private enum class TokenType {
        IDENTIFIER,
        STRING,
        OPERATOR,
        LEFT_PAREN,
        RIGHT_PAREN,
        END
    }

    private data class Token(val type: TokenType, val value: String)

    private class MarkerParser(
        private val source: String,
        private val environment: PythonMarkerEnvironment
    ) {
        private val tokens = tokenize(source)
        private var position = 0

        fun parse(): Boolean {
            val result = parseOr()
            require(current().type == TokenType.END) {
                "Unexpected token '${current().value}' in Python environment marker."
            }
            return result
        }

        // PEP 508 的 and 優先於 or；括號可覆寫預設優先順序。
        private fun parseOr(): Boolean {
            var result = parseAnd()
            while (matchKeyword("or")) {
                val right = parseAnd()
                result = result || right
            }
            return result
        }

        private fun parseAnd(): Boolean {
            var result = parseComparison()
            while (matchKeyword("and")) {
                val right = parseComparison()
                result = result && right
            }
            return result
        }

        private fun parseComparison(): Boolean {
            if (match(TokenType.LEFT_PAREN)) {
                val nested = parseOr()
                expect(TokenType.RIGHT_PAREN, "Expected ')' in Python environment marker.")
                return nested
            }

            val left = parseOperand()
            val operator = parseOperator()
            val right = parseOperand()
            return compare(left, operator, right)
        }

        private fun parseOperand(): String {
            val token = current()
            return when (token.type) {
                TokenType.STRING -> {
                    position++
                    token.value
                }
                TokenType.IDENTIFIER -> {
                    position++
                    require(token.value in PythonMarkerEnvironment.SUPPORTED_VARIABLES) {
                        "Unknown Python environment marker variable '${token.value}'."
                    }
                    environment.requireValue(token.value)
                }
                else -> throw IllegalArgumentException(
                    "Expected a quoted string or environment variable in Python environment marker."
                )
            }
        }

        private fun parseOperator(): String {
            val token = current()
            if (token.type == TokenType.OPERATOR) {
                position++
                return token.value
            }
            if (token.type == TokenType.IDENTIFIER && token.value == "in") {
                position++
                return "in"
            }
            if (token.type == TokenType.IDENTIFIER && token.value == "not" &&
                tokens.getOrNull(position + 1) == Token(TokenType.IDENTIFIER, "in")
            ) {
                position += 2
                return "not in"
            }
            throw IllegalArgumentException(
                "Expected a PEP 508 comparison operator near '${token.value}'."
            )
        }

        private fun compare(left: String, operator: String, right: String): Boolean {
            return when (operator) {
                "in" -> right.contains(left)
                "not in" -> !right.contains(left)
                "===" -> left == right
                else -> compareVersionOrString(left, operator, right)
            }
        }

        private fun compareVersionOrString(left: String, operator: String, right: String): Boolean {
            val leftVersion = parseVersionOrNull(left)
            val rightVersion = parseVersionOrNull(right)
            if (leftVersion != null && rightVersion != null) {
                if (operator == "~=") {
                    return try {
                        PythonVersionSpecifiers.parse("~=$right").contains(left)
                    } catch (_: IllegalArgumentException) {
                        left >= right
                    }
                }
                val comparison = leftVersion.compareTo(rightVersion)
                return when (operator) {
                    "==" -> comparison == 0
                    "!=" -> comparison != 0
                    "<" -> comparison < 0
                    "<=" -> comparison <= 0
                    ">" -> comparison > 0
                    ">=" -> comparison >= 0
                    else -> throw IllegalArgumentException("Unsupported marker operator: $operator")
                }
            }

            val comparison = left.compareTo(right)
            return when (operator) {
                "==" -> left == right
                "!=" -> left != right
                "<" -> comparison < 0
                "<=" -> comparison <= 0
                ">" -> comparison > 0
                ">=" -> comparison >= 0
                "~=" -> comparison >= 0
                else -> throw IllegalArgumentException("Unsupported marker operator: $operator")
            }
        }

        private fun parseVersionOrNull(value: String): PythonVersion? =
            try {
                PythonVersion.parse(value)
            } catch (_: IllegalArgumentException) {
                null
            }

        private fun matchKeyword(keyword: String): Boolean {
            if (current() == Token(TokenType.IDENTIFIER, keyword)) {
                position++
                return true
            }
            return false
        }

        private fun match(type: TokenType): Boolean {
            if (current().type == type) {
                position++
                return true
            }
            return false
        }

        private fun expect(type: TokenType, message: String) {
            require(match(type)) { message }
        }

        private fun current(): Token = tokens[position]

        private fun tokenize(input: String): List<Token> {
            val result = mutableListOf<Token>()
            var index = 0
            while (index < input.length) {
                val character = input[index]
                when {
                    character.isWhitespace() -> index++
                    character == '(' -> {
                        result += Token(TokenType.LEFT_PAREN, "(")
                        index++
                    }
                    character == ')' -> {
                        result += Token(TokenType.RIGHT_PAREN, ")")
                        index++
                    }
                    character == '\'' || character == '"' -> {
                        val quote = character
                        index++
                        val value = StringBuilder()
                        var closed = false
                        while (index < input.length) {
                            val next = input[index++]
                            when {
                                next == quote -> {
                                    closed = true
                                    break
                                }
                                next == '\\\\' -> {
                                    require(index < input.length) {
                                        "Incomplete escape in Python environment marker string."
                                    }
                                    value.append(input[index++])
                                }
                                else -> value.append(next)
                            }
                        }
                        require(closed) { "Unterminated string in Python environment marker." }
                        result += Token(TokenType.STRING, value.toString())
                    }
                    else -> {
                        val operator = listOf("===", "~=", "==", "!=", "<=", ">=", "<", ">")
                            .firstOrNull { input.startsWith(it, index) }
                        if (operator != null) {
                            result += Token(TokenType.OPERATOR, operator)
                            index += operator.length
                        } else {
                            val start = index
                            while (index < input.length &&
                                (input[index].isLetterOrDigit() || input[index] == '_')
                            ) {
                                index++
                            }
                            require(index > start) {
                                "Unexpected character '${input[index]}' in Python environment marker."
                            }
                            result += Token(TokenType.IDENTIFIER, input.substring(start, index))
                        }
                    }
                }
            }
            result += Token(TokenType.END, "")
            return result
        }
    }
}
