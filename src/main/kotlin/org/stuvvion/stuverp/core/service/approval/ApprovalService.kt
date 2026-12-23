package org.stuvvion.stuverp.core.service.approval

import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.model.approval.*
import org.stuvvion.stuverp.core.model.erp.ErpPermission
import org.stuvvion.stuverp.core.model.erp.ErpRole
import org.stuvvion.stuverp.core.model.gl.*
import org.stuvvion.stuverp.core.model.hr.access.HrAuditEvent
import org.stuvvion.stuverp.core.port.output.approval.ApprovalGate
import org.stuvvion.stuverp.core.port.output.approval.ApprovalRepositoryPort
import org.stuvvion.stuverp.core.port.output.hr.HrAuditPort
import org.stuvvion.stuverp.core.port.output.hr.HrUnitOfWork
import org.stuvvion.stuverp.core.service.erp.ErpAccessService
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.util.UUID

/**
 * Motor genérico de aprobaciones por monto y rol. Las reglas son datos (no código): cada paso lo decide un rol distinto del solicitante y
 * una misma persona no aprueba dos pasos de la misma solicitud. Sin regla aplicable el documento queda APPROVED al enviarse (política explícita:
 * lo que no se configura no se bloquea). Las decisiones las toma siempre una persona; nada se aprueba automáticamente por IA.
 */
@Service
class ApprovalService(
    private val access: ErpAccessService,
    private val repo: ApprovalRepositoryPort,
    private val audit: HrAuditPort,
    private val uow: HrUnitOfWork,
    @Qualifier("glClock") private val clock: Clock,
) : ApprovalGate {
    private suspend fun log(userId: UUID, tenantId: UUID, action: String, id: UUID, after: Map<String, Any?>) =
        audit.record(HrAuditEvent(UUID.randomUUID(), tenantId, userId, action, "APPROVAL", id, null, after, Instant.now(clock)))

    suspend fun setRule(documentType: String, step: Int, minAmount: BigDecimal, approverRole: String): ApprovalRule {
        val a = access.require(ErpPermission.WF_ADMIN)
        if (step !in 1..5) throw GlValidationException("el paso debe estar entre 1 y 5")
        val role = runCatching { ErpRole.valueOf(approverRole.trim().uppercase()) }.getOrElse { throw GlValidationException("rol desconocido") }
        val r = ApprovalRule(UUID.randomUUID(), a.tenantId, ApprovalRules.type(documentType), step, ApprovalRules.amount(minAmount), role.name)
        return uow.inTransaction {
            repo.upsertRule(r); log(a.userId, a.tenantId, "WF_RULE_SET", r.id, mapOf("type" to r.documentType, "step" to step, "min" to r.minAmount.toPlainString(), "role" to r.approverRole)); r
        }
    }

    suspend fun deleteRule(id: UUID) {
        val a = access.require(ErpPermission.WF_ADMIN)
        uow.inTransaction { if (!repo.deleteRule(a.tenantId, id)) throw GlNotFoundException("Regla no existe"); log(a.userId, a.tenantId, "WF_RULE_DELETED", id, emptyMap()) }
    }

    suspend fun rules(documentType: String? = null): List<ApprovalRule> =
        repo.rules(access.require(ErpPermission.WF_READ).tenantId, documentType?.let { ApprovalRules.type(it) })

    /** Envía un documento a aprobación. Reenviar mientras hay una solicitud PENDING devuelve conflicto. */
    suspend fun submit(documentType: String, documentId: UUID, amount: BigDecimal, description: String): ApprovalRequest {
        val a = access.require(ErpPermission.WF_SUBMIT)
        val type = ApprovalRules.type(documentType); val amt = ApprovalRules.amount(amount)
        val desc = description.trim().also { if (it.isEmpty() || it.length > 300) throw GlValidationException("descripción inválida") }
        return uow.inTransaction {
            val steps = repo.rules(a.tenantId, type).filter { amt >= it.minAmount }.sortedBy { it.step }
                .map { ApprovalStep(it.step, it.approverRole, Decision.PENDING, null, null, null) }
            val req = ApprovalRequest(UUID.randomUUID(), a.tenantId, type, documentId, amt, desc, if (steps.isEmpty()) ApprovalStatus.APPROVED else ApprovalStatus.PENDING, a.userId, Instant.now(clock), steps)
            if (!repo.insertRequest(req)) throw GlConflictException("El documento ya tiene una aprobación pendiente")
            log(a.userId, a.tenantId, "WF_SUBMITTED", req.id, mapOf("type" to type, "doc" to documentId.toString(), "amount" to amt.toPlainString(), "steps" to steps.size))
            req
        }
    }

    suspend fun approve(id: UUID, comment: String?) = decide(id, Decision.APPROVED, comment)
    suspend fun reject(id: UUID, comment: String?) = decide(id, Decision.REJECTED, comment)

    private suspend fun decide(id: UUID, d: Decision, rawComment: String?): ApprovalRequest {
        val me = access.myAccess(); val comment = ApprovalRules.comment(rawComment)
        if (d == Decision.REJECTED && comment == null) throw GlValidationException("el rechazo exige un comentario")
        return uow.inTransaction {
            val req = repo.request(me.tenantId, id, true) ?: throw GlNotFoundException("Solicitud no existe")
            val step = req.currentStep ?: throw GlConflictException("La solicitud ya está ${req.status}")
            if (!me.owner && step.approverRole !in me.roles) throw GlForbiddenException("Este paso lo decide el rol ${step.approverRole}")
            if (me.userId == req.requestedBy) throw GlForbiddenException("Quien solicita no decide su propia solicitud")
            if (req.steps.any { it.decidedBy == me.userId }) throw GlForbiddenException("Una misma persona no aprueba dos pasos")
            repo.decideStep(id, step.step, me.userId, d, comment, Instant.now(clock))
            val after = req.steps.map { if (it.step == step.step) it.copy(decision = d, decidedBy = me.userId) else it }
            val status = when { d == Decision.REJECTED -> ApprovalStatus.REJECTED; after.all { it.decision == Decision.APPROVED } -> ApprovalStatus.APPROVED; else -> ApprovalStatus.PENDING }
            if (status != ApprovalStatus.PENDING) repo.setStatus(me.tenantId, id, status)
            log(me.userId, me.tenantId, if (d == Decision.APPROVED) "WF_STEP_APPROVED" else "WF_REJECTED", id, mapOf("step" to step.step, "status" to status.name))
            req.copy(status = status, steps = after)
        }
    }

    /** El solicitante (o un administrador) retira una solicitud pendiente. */
    suspend fun cancel(id: UUID): ApprovalRequest {
        val me = access.myAccess()
        return uow.inTransaction {
            val req = repo.request(me.tenantId, id, true) ?: throw GlNotFoundException("Solicitud no existe")
            if (req.status != ApprovalStatus.PENDING) throw GlConflictException("La solicitud ya está ${req.status}")
            if (me.userId != req.requestedBy && !me.owner) throw GlForbiddenException("Solo quien solicita puede retirarla")
            repo.setStatus(me.tenantId, id, ApprovalStatus.CANCELLED); log(me.userId, me.tenantId, "WF_CANCELLED", id, emptyMap())
            req.copy(status = ApprovalStatus.CANCELLED)
        }
    }

    suspend fun get(id: UUID): ApprovalRequest =
        repo.request(access.require(ErpPermission.WF_READ).tenantId, id, false) ?: throw GlNotFoundException("Solicitud no existe")

    /** Estado de aprobación más reciente de un documento (para que otros módulos lo consulten antes de pagar o emitir). */
    suspend fun statusOf(documentType: String, documentId: UUID): ApprovalRequest? =
        repo.latestFor(access.require(ErpPermission.WF_READ).tenantId, ApprovalRules.type(documentType), documentId)

    /** Bandeja: solicitudes pendientes cuyo paso actual me corresponde (no las propias ni las de pasos que ya decidí). */
    suspend fun myInbox(): List<ApprovalRequest> {
        val me = access.myAccess(); access.require(ErpPermission.WF_READ)
        return repo.requests(me.tenantId, ApprovalStatus.PENDING, null, 500).filter { r ->
            val s = r.currentStep
            s != null && (me.owner || s.approverRole in me.roles) && r.requestedBy != me.userId && r.steps.none { it.decidedBy == me.userId }
        }
    }

    suspend fun list(status: ApprovalStatus?, documentType: String?): List<ApprovalRequest> =
        repo.requests(access.require(ErpPermission.WF_READ).tenantId, status, documentType?.let { ApprovalRules.type(it) }, 200)

    override suspend fun requireApproved(tenantId: UUID, documentType: String, documentId: UUID, amount: BigDecimal) {
        val type = ApprovalRules.type(documentType)
        if (repo.rules(tenantId, type).none { amount >= it.minAmount }) return
        val latest = repo.latestFor(tenantId, type, documentId)
        if (latest == null || latest.status != ApprovalStatus.APPROVED) throw GlConflictException("Requiere aprobación configurada ($type): envíela en /api/v1/approvals y espere su aprobación")
    }
}
