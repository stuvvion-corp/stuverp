package org.stuvvion.stuverp.core.service.crm

import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.model.crm.*
import org.stuvvion.stuverp.core.model.erp.ErpPermission
import org.stuvvion.stuverp.core.model.gl.GlConflictException
import org.stuvvion.stuverp.core.model.gl.GlNotFoundException
import org.stuvvion.stuverp.core.model.gl.GlValidationException
import org.stuvvion.stuverp.core.model.hr.access.HrAuditEvent
import org.stuvvion.stuverp.core.model.sales.SalesOrder
import org.stuvvion.stuverp.core.port.output.crm.CrmRepositoryPort
import org.stuvvion.stuverp.core.port.output.hr.HrAuditPort
import org.stuvvion.stuverp.core.port.output.hr.HrUnitOfWork
import org.stuvvion.stuverp.core.port.output.receivables.ReceivablesRepositoryPort
import org.stuvvion.stuverp.core.service.erp.ErpAccessService
import org.stuvvion.stuverp.core.service.sales.NewSoLine
import org.stuvvion.stuverp.core.service.sales.SalesOrderService
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

data class NewOpportunity(
    val title: String, val customerId: UUID?, val contactName: String?, val contactEmail: String?, val contactPhone: String?,
    val amount: BigDecimal, val expectedClose: LocalDate?,
)

/** Embudo comercial: oportunidad → actividades de seguimiento → cotización de venta → ganada o perdida. */
@Service
class CrmService(
    private val access: ErpAccessService,
    private val repo: CrmRepositoryPort,
    private val customers: ReceivablesRepositoryPort,
    private val sales: SalesOrderService,
    private val audit: HrAuditPort,
    private val uow: HrUnitOfWork,
) {
    private suspend fun log(userId: UUID, tenantId: UUID, action: String, id: UUID, after: Map<String, Any?>) =
        audit.record(HrAuditEvent(UUID.randomUUID(), tenantId, userId, action, "CRM_OPPORTUNITY", id, null, after, Instant.now()))

    private fun optional(value: String?, max: Int, what: String): String? =
        value?.trim()?.takeIf { it.isNotEmpty() }?.also { if (it.length > max) throw GlValidationException("$what demasiado largo (máx. $max)") }

    suspend fun create(n: NewOpportunity): Opportunity {
        val a = access.require(ErpPermission.AR_WRITE)
        val title = n.title.trim()
        if (title.isEmpty() || title.length > 200) throw GlValidationException("título obligatorio (máx. 200)")
        if (n.amount.signum() < 0 || n.amount.scale() > 2 || n.amount >= BigDecimal("1000000000000")) throw GlValidationException("monto inválido")
        return uow.inTransaction {
            if (n.customerId != null) customers.customer(a.tenantId, n.customerId, false) ?: throw GlNotFoundException("Cliente no existe")
            val o = Opportunity(UUID.randomUUID(), a.tenantId, title, n.customerId, optional(n.contactName, 150, "contacto"), optional(n.contactEmail, 150, "correo"),
                optional(n.contactPhone, 30, "teléfono"), Stage.NEW, n.amount.setScale(2), n.expectedClose, null, null, a.userId)
            repo.insert(o); log(a.userId, a.tenantId, "CRM_OPPORTUNITY_CREATED", o.id, mapOf("amount" to o.amount.toPlainString())); o
        }
    }

    suspend fun list(): List<Opportunity> = repo.list(access.require(ErpPermission.AR_READ).tenantId)
    suspend fun pipeline(): List<StageTotal> = CrmRules.pipeline(list())
    suspend fun followUps(): List<FollowUp> {
        val t = access.require(ErpPermission.AR_READ).tenantId
        return CrmRules.followUps(repo.list(t), repo.pendingActivities(t), LocalDate.now())
    }

    suspend fun move(id: UUID, stage: Stage, lostReason: String?): Opportunity {
        val a = access.require(ErpPermission.AR_WRITE)
        val why = optional(lostReason, 300, "motivo")
        if (stage == Stage.LOST && why == null) throw GlValidationException("indique por qué se perdió")
        return uow.inTransaction {
            val o = open(a.tenantId, id)
            val next = o.copy(stage = stage, lostReason = why.takeIf { stage == Stage.LOST })
            repo.update(next); log(a.userId, a.tenantId, "CRM_STAGE_CHANGED", id, mapOf("from" to o.stage.name, "to" to stage.name)); next
        }
    }

    suspend fun addActivity(opportunityId: UUID, type: ActivityType, note: String, dueDate: LocalDate?): Activity {
        val a = access.require(ErpPermission.AR_WRITE)
        val text = note.trim()
        if (text.isEmpty() || text.length > 1000) throw GlValidationException("detalle obligatorio (máx. 1000)")
        return uow.inTransaction {
            repo.find(a.tenantId, opportunityId, false) ?: throw GlNotFoundException("Oportunidad no existe")
            // Una nota es un registro de algo ya ocurrido: no queda pendiente.
            val activity = Activity(UUID.randomUUID(), opportunityId, type, text, dueDate, if (type == ActivityType.NOTE) Instant.now() else null, a.userId)
            repo.addActivity(a.tenantId, activity); activity
        }
    }

    suspend fun activities(opportunityId: UUID): List<Activity> {
        val t = access.require(ErpPermission.AR_READ).tenantId
        repo.find(t, opportunityId, false) ?: throw GlNotFoundException("Oportunidad no existe")
        return repo.activities(t, opportunityId)
    }

    suspend fun complete(activityId: UUID) {
        val t = access.require(ErpPermission.AR_WRITE).tenantId
        if (!repo.complete(t, activityId)) throw GlNotFoundException("Actividad inexistente o ya hecha")
    }

    /** Crea la cotización de venta desde la oportunidad y la pasa a propuesta. */
    suspend fun quote(id: UUID, customerId: UUID?, validUntil: LocalDate, lines: List<NewSoLine>): SalesOrder {
        val a = access.require(ErpPermission.AR_WRITE)
        return uow.inTransaction {
            val o = open(a.tenantId, id)
            if (o.orderId != null) throw GlConflictException("la oportunidad ya tiene una cotización")
            val customer = o.customerId ?: customerId ?: throw GlValidationException("indique el cliente (créelo antes en Cartera)")
            val order = sales.quote(customer, LocalDate.now(), validUntil, lines)
            repo.update(o.copy(customerId = customer, orderId = order.id, stage = Stage.PROPOSAL))
            log(a.userId, a.tenantId, "CRM_QUOTED", id, mapOf("order" to order.id.toString())); order
        }
    }

    private suspend fun open(tenantId: UUID, id: UUID): Opportunity {
        val o = repo.find(tenantId, id, true) ?: throw GlNotFoundException("Oportunidad no existe")
        if (o.stage.closed) throw GlConflictException("la oportunidad ya está ${o.stage}")
        return o
    }
}
