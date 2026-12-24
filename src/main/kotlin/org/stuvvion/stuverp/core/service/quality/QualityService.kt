package org.stuvvion.stuverp.core.service.quality

import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.model.erp.ErpPermission
import org.stuvvion.stuverp.core.model.gl.GlConflictException
import org.stuvvion.stuverp.core.model.gl.GlForbiddenException
import org.stuvvion.stuverp.core.model.gl.GlNotFoundException
import org.stuvvion.stuverp.core.model.gl.GlValidationException
import org.stuvvion.stuverp.core.model.hr.access.HrAuditEvent
import org.stuvvion.stuverp.core.model.quality.*
import org.stuvvion.stuverp.core.port.output.hr.HrAuditPort
import org.stuvvion.stuverp.core.port.output.hr.HrUnitOfWork
import org.stuvvion.stuverp.core.port.output.inventory.InventoryRepositoryPort
import org.stuvvion.stuverp.core.port.output.inventory.LotRepositoryPort
import org.stuvvion.stuverp.core.port.output.quality.QualityRepositoryPort
import org.stuvvion.stuverp.core.service.erp.ErpAccessService
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * Calidad: inspección con lista de verificación. Si algo falla se abre una no conformidad y el lote queda bloqueado (no se vende ni consume)
 * hasta que otra persona la cierre tras registrar la acción correctiva.
 */
@Service
class QualityService(
    private val access: ErpAccessService,
    private val repo: QualityRepositoryPort,
    private val stock: InventoryRepositoryPort,
    private val lots: LotRepositoryPort,
    private val audit: HrAuditPort,
    private val uow: HrUnitOfWork,
) {
    private suspend fun log(userId: UUID, tenantId: UUID, action: String, id: UUID, after: Map<String, Any?>) =
        audit.record(HrAuditEvent(UUID.randomUUID(), tenantId, userId, action, "QUALITY", id, null, after, Instant.now()))

    suspend fun inspect(itemId: UUID, lotCode: String?, reference: String, quantity: BigDecimal, checks: List<Check>): Inspection {
        val a = access.require(ErpPermission.QA_WRITE)
        val ref = reference.trim()
        if (ref.isEmpty() || ref.length > 100) throw GlValidationException("referencia obligatoria (máx. 100)")
        if (quantity.signum() <= 0 || quantity.scale() > 3) throw GlValidationException("cantidad inválida")
        if (checks.isEmpty() || checks.size > 100 || checks.any { it.name.isBlank() || it.name.length > 150 || (it.note?.length ?: 0) > 300 })
            throw GlValidationException("la inspección requiere de 1 a 100 verificaciones con nombre")
        return uow.inTransaction {
            stock.item(a.tenantId, itemId) ?: throw GlNotFoundException("Ítem no existe")
            val lot = lotCode?.trim()?.takeIf { it.isNotEmpty() }?.let { lots.find(a.tenantId, itemId, it) ?: throw GlNotFoundException("Lote o serie $it no existe") }
            val i = Inspection(UUID.randomUUID(), a.tenantId, itemId, lot?.id, ref, quantity.setScale(3), LocalDate.now(), checks.all { it.passed }, a.userId, checks)
            repo.insertInspection(i)
            if (!i.passed) {
                val failed = checks.filterNot { it.passed }.joinToString("; ") { c -> c.name + (c.note?.let { ": $it" } ?: "") }.take(1000)
                repo.insert(NonConformity(UUID.randomUUID(), a.tenantId, i.id, itemId, lot?.id, failed, NonConformityStatus.OPEN, null, a.userId, null))
                lot?.let { lots.setBlocked(a.tenantId, it.id, true) }
            }
            log(a.userId, a.tenantId, if (i.passed) "QA_PASSED" else "QA_FAILED", i.id, mapOf("reference" to ref)); i
        }
    }

    suspend fun inspections(): List<Inspection> = repo.inspections(access.require(ErpPermission.QA_READ).tenantId)
    suspend fun nonConformities(): List<NonConformity> = repo.nonConformities(access.require(ErpPermission.QA_READ).tenantId)

    /** Cierra con la acción correctiva. [releaseLot] libera el lote si no quedan otras abiertas sobre él. */
    suspend fun close(id: UUID, correctiveAction: String, releaseLot: Boolean): NonConformity {
        val a = access.require(ErpPermission.QA_WRITE)
        val action = correctiveAction.trim()
        if (action.isEmpty() || action.length > 1000) throw GlValidationException("acción correctiva obligatoria (máx. 1000)")
        return uow.inTransaction {
            val n = repo.nonConformity(a.tenantId, id) ?: throw GlNotFoundException("No conformidad no existe")
            if (n.status != NonConformityStatus.OPEN) throw GlConflictException("la no conformidad ya está cerrada")
            if (n.createdBy == a.userId) throw GlForbiddenException("quien la abrió no puede cerrarla")
            val closed = n.copy(status = NonConformityStatus.CLOSED, correctiveAction = action, closedBy = a.userId)
            repo.update(closed)
            if (releaseLot && n.lotId != null && !repo.hasOpen(a.tenantId, n.lotId, id)) lots.setBlocked(a.tenantId, n.lotId, false)
            log(a.userId, a.tenantId, "QA_NC_CLOSED", id, mapOf("released" to releaseLot)); closed
        }
    }
}
