package org.stuvvion.stuverp.core.model.auth

import org.stuvvion.stuverp.core.enums.auth.SocialProvider
import java.time.Instant
import java.util.UUID

data class UserIdentity(
    val id: UUID? = null,
    val userId: UUID,
    val provider: SocialProvider,
    val providerUserId: String,
    val createdAt: Instant = Instant.now()
)