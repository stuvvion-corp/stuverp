package org.stuvvion.stuverp.core.service.hr.access

import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.model.hr.HrValidationException
import org.stuvvion.stuverp.core.model.hr.access.HrAuditEvent
import org.stuvvion.stuverp.core.model.hr.access.HrPermission
import org.stuvvion.stuverp.core.port.output.hr.HrAuditPort
import java.time.Instant
import java.util.UUID

@Service
class HrAuditQueryService(
    private val access: HrAccessService,
    private val audit: HrAuditPort,
) {
    suspend fun find(entityType: String?, entityId: UUID?, from: Instant?, to: Instant?, limit: Int): List<HrAuditEvent> {
        val actor = access.require(HrPermission.AUDIT_READ)
        if (limit !in 1..MAX_LIMIT) throw HrValidationException("limit debe estar entre 1 y $MAX_LIMIT")
        if (from != null && to != null && from.isAfter(to)) throw HrValidationException("from debe ser anterior a to")
        return audit.find(actor.tenantId, entityType?.uppercase(), entityId, from, to, limit)
    }

    companion object { const val MAX_LIMIT = 500 }
}
