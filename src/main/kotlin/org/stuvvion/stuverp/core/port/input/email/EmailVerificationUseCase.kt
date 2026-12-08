package org.stuvvion.stuverp.core.port.input.email

interface EmailVerificationUseCase {
    suspend fun verifyEmail(token: String)
}