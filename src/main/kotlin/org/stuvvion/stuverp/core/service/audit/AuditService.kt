package org.stuvvion.stuverp.core.service.audit

import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.model.audit.AuditLog
import java.util.*

@Service
class AuditService {
    private val logger = LoggerFactory.getLogger(AuditService::class.java)

    /**
     * Records a new audit entry.
     * In production, this would persist to a read-optimized DB (e.g. MongoDB or a dedicated table).
     */
    fun logAction(
        tenantId: UUID,
        userId: UUID,
        action: String,
        resourceType: String,
        resourceId: String? = null,
        details: String? = null
    ) {
        val entry = AuditLog(
            tenantId = tenantId,
            userId = userId,
            action = action,
            resourceType = resourceType,
            resourceId = resourceId,
            details = details
        )
        
        // Output for observability
        logger.info("[AUDIT] Action: ${entry.action} | User: ${entry.userId} | Tenant: ${entry.tenantId} | Details: ${entry.details}")
        
        // TODO: repository.save(entry)
    }
}
