package org.stuvvion.stuverp.core.port.output.email

import org.stuvvion.stuverp.core.model.auth.EmailVerification
import java.util.UUID

interface EmailVerificationRepositoryPort {
    suspend fun save(verification: EmailVerification): EmailVerification
    suspend fun findByToken(token: String): EmailVerification?
    suspend fun deleteByUserId(userId: UUID)
}