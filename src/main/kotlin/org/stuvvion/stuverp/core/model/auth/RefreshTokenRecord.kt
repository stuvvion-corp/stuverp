package org.stuvvion.stuverp.core.model.auth

import org.stuvvion.stuverp.core.enums.status.RefreshTokenStatus
import java.util.UUID

data class RefreshTokenRecord(
    val userId: UUID,
    val tenantId: UUID?,
    val familyId: UUID,
    val status: RefreshTokenStatus
)