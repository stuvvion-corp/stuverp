package org.stuvvion.stuverp.application.dto.response.enterprise

import java.time.Instant

data class EnterpriseAuditLogResponse(
    val id: String,
    val enterpriseId: String,
    val action: String,
    val actorId: String,
    val actorType: String,
    val createdAt: Instant = Instant.now(),
)
