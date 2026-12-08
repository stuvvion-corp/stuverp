package org.stuvvion.stuverp.core.model.audit

import java.time.Instant
import java.util.UUID

data class AuditLog(
    val id: UUID = UUID.randomUUID(),
    val tenantId: UUID,
    val userId: UUID,
    val action: String,
    val resourceType: String,
    val resourceId: String?,
    val details: String?,
    val ipAddress: String? = null,
    val timestamp: Instant = Instant.now()
)
