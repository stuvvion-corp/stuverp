package org.stuvvion.stuverp.core.service.hr.development

import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.model.hr.HrConflictException
import org.stuvvion.stuverp.core.model.hr.HrForbiddenException
import org.stuvvion.stuverp.core.model.hr.HrNotFoundException
import org.stuvvion.stuverp.core.model.hr.HrValidationException
import org.stuvvion.stuverp.core.model.hr.access.HrActor
import org.stuvvion.stuverp.core.model.hr.access.HrPermission
import org.stuvvion.stuverp.core.model.hr.development.*
import org.stuvvion.stuverp.core.model.hr.employee.EmployeeFilter
import org.stuvvion.stuverp.core.model.hr.employee.EmployeeStatus
import org.stuvvion.stuverp.core.model.hr.performance.ReviewStatus
import org.stuvvion.stuverp.core.port.output.hr.*
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService.Companion.event
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService.Companion.now
import org.stuvvion.stuverp.core.service.hr.org.OrgStructureService.Companion.optionalText
import java.math.BigDecimal
import java.util.UUID

data class SuccessionPlanCommand(val positionId: UUID, val criticality: Level3, val vacancyRisk: Level3, val notes: String?)

data class CandidateView(
    val candidate: SuccessionCandidate,
    /** Brecha frente a los requisitos del cargo (cálculo determinista). */
    val gap: GapAnalysis,
    /** Última evaluación calibrada (nota final y potencial fijados por una persona). */
    val lastFinalScore: BigDecimal?,
    val lastPotential: Int?,
)

data class SuccessionDetail(val plan: SuccessionPlan, val incumbents: List<UUID>, val candidates: List<CandidateView>)

data class BenchStrength(val plan: SuccessionPlan, val readyNow: Int, val ready1to2: Int, val ready3plus: Int, val coveredByReadyNow: Boolean)

/**
 * Sucesión de cargos críticos (§4.7). Información confidencial: solo `SUCCESSION_MANAGE`. La disponibilidad del sucesor la
 * fija una persona con justificación; el sistema muestra brechas y desempeño calibrado como apoyo, nunca nomina por sí mismo.
 */
@Service
class SuccessionService(
    private val access: HrAccessService,
    private val employees: EmployeeFileRepositoryPort,
    private val org: OrgStructureRepositoryPort,
    private val repo: HrDevelopmentRepositoryPort,
    private val performance: HrPerformanceRepositoryPort,
    private val development: DevelopmentService,
    private val audit: HrAuditPort,
    private val uow: HrUnitOfWork,
) {

    suspend fun create(cmd: SuccessionPlanCommand): SuccessionPlan {
        val actor = access.require(HrPermission.SUCCESSION_MANAGE)
        val notes = optionalText(cmd.notes, "notes", 4000)
        return uow.inTransaction {
            org.findPosition(actor.tenantId, cmd.positionId) ?: throw HrValidationException("Cargo ${cmd.positionId} no existe")
            if (repo.activeSuccessionFor(actor.tenantId, cmd.positionId) != null) throw HrConflictException("El cargo ya tiene un plan de sucesión activo")
            val ts = now()
            val p = SuccessionPlan(UUID.randomUUID(), actor.tenantId, cmd.positionId, cmd.criticality, cmd.vacancyRisk, notes, SuccessionStatus.ACTIVE, actor.userId, 0, ts, ts)
            repo.insertSuccession(p)
            audit.record(event(actor, "SUCCESSION_CREATED", p.id, null, p.auditSnapshot(), ENTITY))
            p
        }
    }

    suspend fun update(id: UUID, expectedVersion: Long, criticality: Level3, vacancyRisk: Level3, notes: String?, status: SuccessionStatus): SuccessionPlan {
        val actor = access.require(HrPermission.SUCCESSION_MANAGE)
        val text = optionalText(notes, "notes", 4000)
        return uow.inTransaction {
            val cur = load(actor, id)
            if (cur.status == SuccessionStatus.CLOSED) throw HrConflictException("El plan está cerrado")
            val saved = repo.updateSuccession(cur.copy(criticality = criticality, vacancyRisk = vacancyRisk, notes = text, status = status, updatedAt = now()), expectedVersion)
                ?: throw HrConflictException("El registro fue modificado por otro usuario; recargue y reintente")
            audit.record(event(actor, "SUCCESSION_UPDATED", id, cur.auditSnapshot(), saved.auditSnapshot(), ENTITY))
            saved
        }
    }

    /** Nomina o actualiza un sucesor. Exige justificación; no puede ser quien ocupa el cargo ni quien nomina. */
    suspend fun nominate(planId: UUID, employeeId: UUID, readiness: Readiness, justification: String): SuccessionCandidate {
        val actor = access.require(HrPermission.SUCCESSION_MANAGE)
        val text = optionalText(justification, "justification", 4000) ?: throw HrValidationException("justification es obligatorio")
        return uow.inTransaction {
            val plan = load(actor, planId)
            if (plan.status != SuccessionStatus.ACTIVE) throw HrConflictException("El plan está cerrado")
            val emp = employees.find(actor.tenantId, employeeId) ?: throw HrNotFoundException("Colaborador $employeeId no existe")
            if (emp.status != EmployeeStatus.ACTIVE) throw HrConflictException("El colaborador no está activo")
            if (emp.positionId == plan.positionId) throw HrValidationException("El colaborador ya ocupa el cargo")
            if (!actor.isOwner && employees.findIdByUser(actor.tenantId, actor.userId) == emp.id) throw HrForbiddenException("No puede nominarse a sí mismo")
            val ts = now()
            val existing = repo.candidates(actor.tenantId, planId).firstOrNull { it.employeeId == emp.id && it.active }
            val saved = if (existing != null) existing.copy(readiness = readiness, justification = text, nominatedBy = actor.userId, updatedAt = ts).also { repo.updateCandidate(it) }
            else SuccessionCandidate(UUID.randomUUID(), actor.tenantId, planId, emp.id, readiness, text, actor.userId, true, ts, ts).also { repo.insertCandidate(it) }
            audit.record(event(actor, if (existing == null) "SUCCESSOR_NOMINATED" else "SUCCESSOR_UPDATED", planId,
                existing?.let { mapOf("employeeId" to it.employeeId.toString(), "readiness" to it.readiness.name) },
                mapOf("employeeId" to emp.id.toString(), "readiness" to readiness.name), ENTITY))
            saved
        }
    }

    suspend fun removeCandidate(planId: UUID, candidateId: UUID, reason: String) {
        val actor = access.require(HrPermission.SUCCESSION_MANAGE)
        val text = optionalText(reason, "reason", 2000) ?: throw HrValidationException("reason es obligatorio")
        uow.inTransaction {
            load(actor, planId)
            val c = repo.candidates(actor.tenantId, planId).firstOrNull { it.id == candidateId && it.active } ?: throw HrNotFoundException("Sucesor $candidateId no existe")
            repo.updateCandidate(c.copy(active = false, updatedAt = now()))
            audit.record(event(actor, "SUCCESSOR_REMOVED", planId, mapOf("employeeId" to c.employeeId.toString()), mapOf("reason" to text), ENTITY))
        }
    }

    suspend fun detail(planId: UUID): SuccessionDetail {
        val actor = access.require(HrPermission.SUCCESSION_MANAGE)
        val plan = load(actor, planId)
        val incumbents = employees.list(actor.tenantId, EmployeeFilter(status = EmployeeStatus.ACTIVE, positionId = plan.positionId, limit = 500)).map { it.id }
        val views = repo.candidates(actor.tenantId, planId).filter { it.active }.map { c ->
            val emp = employees.find(actor.tenantId, c.employeeId)!!
            val gap = development.buildGap(actor, emp, plan.positionId).analysis
            val last = performance.reviewsByEmployee(actor.tenantId, c.employeeId).filter { it.status != ReviewStatus.OPEN && it.calibratedAt != null }.maxByOrNull { it.calibratedAt!! }
            CandidateView(c, gap, last?.finalScore, last?.potential)
        }.sortedBy { it.candidate.readiness.ordinal }
        return SuccessionDetail(plan, incumbents, views)
    }

    suspend fun list(status: SuccessionStatus?): List<SuccessionPlan> {
        val actor = access.require(HrPermission.SUCCESSION_MANAGE)
        return repo.listSuccession(actor.tenantId, status)
    }

    /** Fortaleza del banco de sucesores por cargo crítico activo. */
    suspend fun benchStrength(): List<BenchStrength> {
        val actor = access.require(HrPermission.SUCCESSION_MANAGE)
        return repo.listSuccession(actor.tenantId, SuccessionStatus.ACTIVE).map { p ->
            val c = repo.candidates(actor.tenantId, p.id).filter { it.active }
            val now = c.count { it.readiness == Readiness.READY_NOW }
            BenchStrength(p, now, c.count { it.readiness == Readiness.READY_1_2_YEARS }, c.count { it.readiness == Readiness.READY_3_PLUS_YEARS }, now > 0)
        }.sortedWith(compareBy<BenchStrength> { it.coveredByReadyNow }.thenByDescending { it.plan.criticality.ordinal })
    }

    private suspend fun load(actor: HrActor, id: UUID) = repo.findSuccession(actor.tenantId, id) ?: throw HrNotFoundException("Plan de sucesión $id no existe")

    companion object { const val ENTITY = "SUCCESSION_PLAN" }
}
