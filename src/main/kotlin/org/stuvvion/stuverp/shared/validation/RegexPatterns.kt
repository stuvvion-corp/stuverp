package org.stuvvion.stuverp.shared.validation

object RegexPatterns {
    const val EMAIL_PATTERN = """\w+@\w+\.\w+"""
    const val PASSWORD_PATTERN = "(?=.*[a-z])(?=.*[A-Z])(?=.*\\d).*$"
}