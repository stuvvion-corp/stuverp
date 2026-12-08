package org.stuvvion.stuverp.core.port.output.audit

import org.stuvvion.stuverp.core.model.audit.AuditLog
import java.util.UUID

interface AuditLogRepositoryPort {
    suspend fun save(log: AuditLog): AuditLog
    suspend fun findByTenant(tenantId: UUID): List<AuditLog>
}
