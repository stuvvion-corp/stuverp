package org.stuvvion.stuverp.application.dto.request.enterprise

import org.stuvvion.stuverp.core.enums.status.EntityStatus
import java.time.Instant

data class EnterpriseCreateData(
    val id: String,
    val domain: String? = null,
    val subdomain : String,
    val status: EntityStatus = EntityStatus.ACTIVE,
    val settings: String,
    val metadata: String,
    val createdAt: Instant = Instant.now(),
    val updatedAt: Instant? = null,
    val expiresAt: Instant? = null,
)
