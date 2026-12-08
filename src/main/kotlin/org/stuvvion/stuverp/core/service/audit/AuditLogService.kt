package org.stuvvion.stuverp.core.service.audit

import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.model.audit.AuditLog
import org.stuvvion.stuverp.core.port.input.audit.AuditLogUseCase
import org.stuvvion.stuverp.core.port.output.audit.AuditLogRepositoryPort
import java.time.Instant
import java.util.*

@Service
class AuditLogService(
    private val auditRepo: AuditLogRepositoryPort
) : AuditLogUseCase {

    override suspend fun logAction(
        tenantId: UUID,
        userId: UUID,
        action: String,
        resourceType: String,
        resourceId: String?,
        details: String?,
        ipAddress: String?
    ) {
        val log = AuditLog(
            id = UUID.randomUUID(),
            tenantId = tenantId,
            userId = userId,
            action = action,
            resourceType = resourceType,
            resourceId = resourceId,
            timestamp = Instant.now(),
            details = details,
            ipAddress = ipAddress
        )
        auditRepo.save(log)
    }

    override suspend fun getLogs(tenantId: UUID): List<AuditLog> {
        return auditRepo.findByTenant(tenantId)
    }
}
