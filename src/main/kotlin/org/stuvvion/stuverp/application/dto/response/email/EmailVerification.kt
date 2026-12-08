package org.stuvvion.stuverp.application.dto.response.email

import java.time.Instant

data class EmailVerification(
    val token: String,
    val userId: String,
    val expireAt: Instant,
    val createdAt: Instant = Instant.now()
)
