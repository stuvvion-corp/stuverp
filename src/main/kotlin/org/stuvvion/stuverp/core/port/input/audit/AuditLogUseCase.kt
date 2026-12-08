package org.stuvvion.stuverp.core.port.input.audit

import org.stuvvion.stuverp.core.model.audit.AuditLog
import java.util.UUID

interface AuditLogUseCase {
    suspend fun logAction(tenantId: UUID, userId: UUID, action: String, resourceType: String, resourceId: String?, details: String?, ipAddress: String?)
    suspend fun getLogs(tenantId: UUID): List<AuditLog>
}
