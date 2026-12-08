package org.stuvvion.stuverp.application.dto.response.auth

import java.time.Instant

data class PasswordResetData(
    val token: String,
    val userId: String,
    val expireAt: Instant,
    val createdAt: Instant = Instant.now()
)
