package org.stuvvion.stuverp.infrastructure.persistence.adapters

import org.springframework.stereotype.Component
import org.stuvvion.stuverp.core.model.audit.AuditLog
import org.stuvvion.stuverp.core.port.output.audit.AuditLogRepositoryPort
import org.stuvvion.stuverp.infrastructure.persistence.entity.audit.AuditLogEntity
import org.stuvvion.stuverp.infrastructure.persistence.repository.audit.R2DBCAuditReadRepository
import org.stuvvion.stuverp.infrastructure.persistence.repository.audit.R2DBCAuditWriteRepository
import java.util.*

@Component
class AuditPersistenceAdapter(
    private val readRepo: R2DBCAuditReadRepository,
    private val writeRepo: R2DBCAuditWriteRepository
) : AuditLogRepositoryPort {

    override suspend fun save(log: AuditLog): AuditLog {
        val entity = AuditLogEntity(
            id = log.id,
            tenantId = log.tenantId,
            userId = log.userId,
            action = log.action,
            resourceType = log.resourceType,
            resourceId = log.resourceId,
            details = log.details,
            ipAddress = log.ipAddress,
            createdAt = log.timestamp
        )
        val saved = writeRepo.save(entity)
        return mapToDomain(saved)
    }

    override suspend fun findByTenant(tenantId: UUID): List<AuditLog> {
        return readRepo.findAllByTenantId(tenantId).map { mapToDomain(it) }
    }

    private fun mapToDomain(entity: AuditLogEntity) = AuditLog(
        id = entity.id,
        tenantId = entity.tenantId,
        userId = entity.userId,
        action = entity.action,
        resourceType = entity.resourceType,
        resourceId = entity.resourceId,
        details = entity.details,
        ipAddress = entity.ipAddress,
        timestamp = entity.createdAt
    )
}
