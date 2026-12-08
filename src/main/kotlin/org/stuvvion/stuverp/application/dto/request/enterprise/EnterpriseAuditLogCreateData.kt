package org.stuvvion.stuverp.application.dto.request.enterprise

import java.time.Instant

data class EnterpriseAuditLogCreateData(
    val enterpriseId: String,
    val action: String,
    val actorId: String,
    val actorType: String,
    val details: String,
    val ipAddress: String? = null,
    val userAgent: String? = null,
    val createdAt: Instant = Instant.now(),
)