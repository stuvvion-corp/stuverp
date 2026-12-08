package org.stuvvion.stuverp.core.model.auth

import java.util.UUID

/** Not exposed via any port — internal payload cached against the hashed refresh token. */
data class RefreshTokenData(
    val userId: UUID,
    val tenantId: UUID?
)