package org.stuvvion.stuverp.core.model.auth

import java.util.UUID

data class JwtValidationResult(
    val userId: UUID,
    val tenantId: UUID?,
    val email: String,
    val authorities: List<String>
)
