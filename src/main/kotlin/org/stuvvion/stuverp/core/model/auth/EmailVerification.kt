package org.stuvvion.stuverp.core.model.auth

import java.time.Instant
import java.util.UUID

data class EmailVerification(
    val token: String,
    val userId: UUID,
    val createdAt: Instant,
    val expiresAt: Instant
)
