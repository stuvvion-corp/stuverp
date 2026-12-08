package org.stuvvion.stuverp.application.dto.response.enterprise

import org.stuvvion.stuverp.core.enums.status.EntityStatus
import java.time.Instant

data class EnterpriseResponse(
    val id: String,
    val subdomain: String,
    val domain: String? = null,
    val status: EntityStatus = EntityStatus.ACTIVE,
    val settings: String?,
    val metadata: String?,
    val createdAt: Instant = Instant.now(),
    val updatedAt: Instant? = null,
    val expiresAt: Instant? = null,
)
