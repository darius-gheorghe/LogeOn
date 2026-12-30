package com.sapphyx.logeon.test.data.repository.user

import com.sapphyx.logeon.data.repository.util.user.BioValidationResult
import com.sapphyx.logeon.data.repository.util.user.BioValidator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BioValidatorTest {

    private val validator = BioValidator()

    @Test
    fun `sanitize returns null for null, empty, or whitespace-only input`() {
        assertNull(validator.sanitize(null))
        assertNull(validator.sanitize(""))
        assertNull(validator.sanitize("   \n\t  "))
    }

    @Test
    fun `sanitize trims outer whitespace and collapses 3 or more consecutive newlines to 2`() {
        val raw = "  Line 1\n\n\n\nLine 2\n\n\nLine 3  "
        assertEquals("Line 1\n\nLine 2\n\nLine 3", validator.sanitize(raw))
    }

    @Test
    fun `sanitize preserves single and double newlines`() {
        val raw = "Line 1\nLine 2\n\nLine 3"
        assertEquals("Line 1\nLine 2\n\nLine 3", validator.sanitize(raw))
    }

    @Test
    fun `invoke returns CORRECT for null, blank, or valid bio within limits`() {
        assertEquals(BioValidationResult.CORRECT, validator(null))
        assertEquals(BioValidationResult.CORRECT, validator("   "))
        assertEquals(BioValidationResult.CORRECT, validator("Music lover & night owl"))
        assertEquals(
            BioValidationResult.CORRECT,
            validator("a".repeat(BioValidator.MAX_LENGTH))
        )
    }

    @Test
    fun `invoke returns TOO_LONG when sanitized length exceeds MAX_LENGTH`() {
        val tooLong = "a".repeat(BioValidator.MAX_LENGTH + 1)
        assertEquals(BioValidationResult.TOO_LONG, validator(tooLong))
    }

    @Test
    fun `invoke allows input over MAX_LENGTH before sanitization if trimmed or collapsed result fits`() {
        val padded = "   " + "a".repeat(BioValidator.MAX_LENGTH) + "   "
        assertEquals(BioValidationResult.CORRECT, validator(padded))
    }

    @Test
    fun `invoke returns TOO_MANY_LINES when line count exceeds MAX_LINES`() {
        val exactMaxLines = (1..BioValidator.MAX_LINES).joinToString("\n") { "Line $it" }
        val tooManyLines = (1..(BioValidator.MAX_LINES + 1)).joinToString("\n") { "Line $it" }

        assertEquals(BioValidationResult.CORRECT, validator(exactMaxLines))
        assertEquals(BioValidationResult.TOO_MANY_LINES, validator(tooManyLines))
    }

    @Test
    fun `invoke prioritizes TOO_LONG over TOO_MANY_LINES when both limits are exceeded`() {
        val bothExceeded = (1..20).joinToString("\n") { "x".repeat(25) }
        assertEquals(BioValidationResult.TOO_LONG, validator(bothExceeded))
    }
}