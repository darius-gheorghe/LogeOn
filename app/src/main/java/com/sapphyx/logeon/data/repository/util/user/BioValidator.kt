package com.sapphyx.logeon.data.repository.util.user

class BioValidator {

    operator fun invoke(bio: String?): BioValidationResult {
        val sanitized = sanitize(bio) ?: return BioValidationResult.CORRECT
        return when {
            sanitized.length > MAX_LENGTH -> BioValidationResult.TOO_LONG
            sanitized.lines().size > MAX_LINES -> BioValidationResult.TOO_MANY_LINES
            else -> BioValidationResult.CORRECT
        }
    }

    fun sanitize(bio: String?): String? {
        return bio
            ?.trim()
            ?.replace(EXCESSIVE_NEWLINES_REGEX, DOUBLE_NEWLINE)
            ?.takeIf { it.isNotEmpty() }
    }

    companion object {
        const val MAX_LENGTH = 300
        const val MAX_LINES = 8
        private const val DOUBLE_NEWLINE = "\n\n"
        private val EXCESSIVE_NEWLINES_REGEX = Regex("\\n{3,}")
    }
}

enum class BioValidationResult {
    TOO_LONG,
    TOO_MANY_LINES,
    CORRECT
}