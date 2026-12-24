package org.stuvvion.stuverp.core.service.purchasing

import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.model.erp.ErpPermission
import org.stuvvion.stuverp.core.model.gl.GlConflictException
import org.stuvvion.stuverp.core.model.gl.GlForbiddenException
import org.stuvvion.stuverp.core.model.gl.GlNotFoundException
import org.stuvvion.stuverp.core.model.gl.GlValidationException
import org.stuvvion.stuverp.core.model.hr.access.HrAuditEvent
import org.stuvvion.stuverp.core.model.purchasing.*
import org.stuvvion.stuverp.core.port.output.hr.HrAuditPort
import org.stuvvion.stuverp.core.port.output.hr.HrUnitOfWork
import org.stuvvion.stuverp.core.port.output.purchasing.RequisitionRepositoryPort
import org.stuvvion.stuverp.core.service.erp.ErpAccessService
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

data class NewRequisitionLine(val itemId: UUID, val quantity: BigDecimal)

/**
 * Requisición interna → aprobación por otra persona → cotizaciones de proveedores → adjudicación, que crea la orden de compra en borrador
 * (su aprobación sigue las reglas de compras). Adjudicar una oferta que no es la más barata exige justificarlo.
 */
@Service
class RequisitionService(
    private val access: ErpAccessService,
    private val repo: RequisitionRepositoryPort,
    private val purchasing: PurchasingService,
    private val audit: HrAuditPort,
    private val uow: HrUnitOfWork,
) {
    private suspend fun log(userId: UUID, tenantId: UUID, action: String, id: UUID, after: Map<String, Any?>) =
        audit.record(HrAuditEvent(UUID.randomUUID(), tenantId, userId, action, "PUR_REQUISITION", id, null, after, Instant.now()))

    suspend fun create(reason: String, neededBy: LocalDate?, lines: List<NewRequisitionLine>): Requisition {
        val a = access.require(ErpPermission.WF_SUBMIT)
        val why = reason.trim()
        if (why.isEmpty() || why.length > 500) throw GlValidationException("el motivo es obligatorio (máx. 500 caracteres)")
        if (lines.isEmpty() || lines.size > 200) throw GlValidationException("la requisición requiere entre 1 y 200 líneas")
        if (lines.any { it.quantity.signum() <= 0 || it.quantity.scale() > 3 || it.quantity >= BigDecimal("1000000000") }) throw GlValidationException("cantidad inválida")
        return uow.inTransaction {
            if (!repo.itemsExist(a.tenantId, lines.map { it.itemId }.toSet())) throw GlValidationException("hay ítems inexistentes o inactivos")
            val r = Requisition(UUID.randomUUID(), a.tenantId, repo.nextNumber(a.tenantId), why, neededBy, RequisitionStatus.PENDING, a.userId, null, null, null,
                lines.mapIndexed { i, l -> RequisitionLine(i + 1, l.itemId, l.quantity.setScale(3)) })
            repo.insert(r); log(a.userId, a.tenantId, "PUR_REQUISITION_CREATED", r.id, mapOf("number" to r.number)); r
        }
    }

    suspend fun list(): List<Requisition> = repo.list(access.require(ErpPermission.PUR_READ).tenantId)

    suspend fun decide(id: UUID, approve: Boolean): Requisition {
        val a = access.require(ErpPermission.PUR_APPROVE)
        return uow.inTransaction {
            val r = find(a.tenantId, id, RequisitionStatus.PENDING)
            if (r.createdBy == a.userId) throw GlForbiddenException("quien pidió no puede decidir su propia requisición")
            val next = r.copy(status = if (approve) RequisitionStatus.APPROVED else RequisitionStatus.REJECTED, decidedBy = a.userId)
            repo.update(next); log(a.userId, a.tenantId, "PUR_REQUISITION_${next.status}", id, mapOf("number" to r.number)); next
        }
    }

    suspend fun addQuote(id: UUID, supplierId: UUID, reference: String, deliveryDays: Int, validUntil: LocalDate, lines: List<QuoteLine>): SupplierQuote {
        val a = access.require(ErpPermission.PUR_WRITE)
        val ref = reference.trim()
        if (ref.isEmpty() || ref.length > 60) throw GlValidationException("referencia de la cotización obligatoria (máx. 60)")
        if (deliveryDays !in 0..365) throw GlValidationException("plazo de entrega inválido")
        if (lines.any { it.unitCost.signum() < 0 || it.unitCost.scale() > 4 || it.unitCost >= BigDecimal("1000000000") }) throw GlValidationException("costo inválido")
        if (purchasing.suppliers().none { it.id == supplierId && it.active }) throw GlValidationException("proveedor inexistente o inactivo")
        return uow.inTransaction {
            val r = find(a.tenantId, id, RequisitionStatus.APPROVED)
            if (lines.size != r.lines.size || lines.map { it.lineNo }.toSet() != r.lines.map { it.lineNo }.toSet())
                throw GlValidationException("la cotización debe poner precio a todas las líneas, una vez cada una")
            val q = SupplierQuote(UUID.randomUUID(), id, supplierId, ref, deliveryDays, validUntil, lines.map { it.copy(unitCost = it.unitCost.setScale(4)) })
            if (!repo.insertQuote(a.tenantId, q)) throw GlConflictException("el proveedor ya cotizó esta requisición")
            log(a.userId, a.tenantId, "PUR_QUOTE_ADDED", id, mapOf("supplier" to supplierId.toString(), "total" to RequisitionRules.total(r, q).toPlainString())); q
        }
    }

    suspend fun comparison(id: UUID): List<ComparedQuote> {
        val t = access.require(ErpPermission.PUR_READ).tenantId
        val r = repo.find(t, id, false) ?: throw GlNotFoundException("Requisición no existe")
        return RequisitionRules.compare(r, repo.quotes(t, id), LocalDate.now())
    }

    suspend fun award(id: UUID, quoteId: UUID, justification: String?): Requisition {
        val a = access.require(ErpPermission.PUR_WRITE)
        val why = justification?.trim()?.takeIf { it.isNotEmpty() }
        if (why != null && why.length > 500) throw GlValidationException("justificación demasiado larga")
        return uow.inTransaction {
            val r = find(a.tenantId, id, RequisitionStatus.APPROVED)
            val chosen = RequisitionRules.compare(r, repo.quotes(a.tenantId, id), LocalDate.now()).firstOrNull { it.quote.id == quoteId }
                ?: throw GlNotFoundException("Cotización no existe")
            if (chosen.expired) throw GlConflictException("la cotización está vencida")
            if (!chosen.cheapest && why == null) throw GlValidationException("justifique por qué no se elige la cotización más barata")
            val costs = chosen.quote.lines.associate { it.lineNo to it.unitCost }
            val po = purchasing.createOrder(chosen.quote.supplierId, LocalDate.now(), r.lines.map { NewPoLine(it.itemId, it.quantity, costs.getValue(it.lineNo)) })
            val next = r.copy(status = RequisitionStatus.AWARDED, orderId = po.id, awardReason = why)
            repo.update(next); log(a.userId, a.tenantId, "PUR_REQUISITION_AWARDED", id, mapOf("order" to po.number, "quote" to quoteId.toString())); next
        }
    }

    private suspend fun find(tenantId: UUID, id: UUID, expected: RequisitionStatus): Requisition {
        val r = repo.find(tenantId, id, true) ?: throw GlNotFoundException("Requisición no existe")
        if (r.status != expected) throw GlConflictException("la requisición está ${r.status}")
        return r
    }
}
