package org.stuvvion.stuverp.core.service.hr.performance

import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.model.hr.HrConflictException
import org.stuvvion.stuverp.core.model.hr.HrForbiddenException
import org.stuvvion.stuverp.core.model.hr.HrNotFoundException
import org.stuvvion.stuverp.core.model.hr.HrValidationException
import org.stuvvion.stuverp.core.model.hr.access.HrActor
import org.stuvvion.stuverp.core.model.hr.access.HrPermission
import org.stuvvion.stuverp.core.model.hr.employee.EmployeeRecord
import org.stuvvion.stuverp.core.model.hr.employee.EmployeeStatus
import org.stuvvion.stuverp.core.model.hr.performance.*
import org.stuvvion.stuverp.core.port.output.hr.*
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService.Companion.event
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService.Companion.now
import org.stuvvion.stuverp.core.service.hr.attendance.AttendanceService.Companion.DEFAULT_ZONE
import org.stuvvion.stuverp.core.service.hr.org.OrgStructureService.Companion.normalizeCode
import org.stuvvion.stuverp.core.service.hr.org.OrgStructureService.Companion.optionalText
import org.stuvvion.stuverp.core.service.hr.org.OrgStructureService.Companion.requireName
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

data class CycleCommand(
    val name: String,
    val model: ReviewModel,
    val periodStart: LocalDate,
    val periodEnd: LocalDate,
    val goalWeightPct: Int,
    val relationWeights: Map<Relation, Int>,
    val minGroupSize: Int,
    val lowBelow: Int,
    val highFrom: Int,
    val competencies: List<String>,
)

data class KpiCommand(val positionId: UUID, val code: String, val name: String, val unit: String, val defaultTarget: BigDecimal?)

data class GoalCommand(
    val cycleId: UUID,
    val employeeId: UUID?,
    val orgUnitId: UUID?,
    val alignedToGoalId: UUID?,
    val kpiId: UUID?,
    val title: String,
    val description: String?,
    val unit: String,
    val target: BigDecimal,
    val weight: Int,
)

/** Evaluadores de pares y subordinados de un colaborador (el jefe y la autoevaluación se derivan del expediente). */
data class ReviewSetup(val employeeId: UUID, val peers: List<UUID> = emptyList(), val subordinates: List<UUID> = emptyList())

data class CalibrationCommand(val finalScore: BigDecimal, val potential: Int?, val note: String?)

data class PlanCommand(val employeeId: UUID, val reviewId: UUID?, val reason: String, val startDate: LocalDate, val dueDate: LocalDate, val actions: List<ActionCommand>)
data class ActionCommand(val description: String, val dueDate: LocalDate)

/** Respuesta tal como la ve quien consulta: el evaluador se oculta en pares/subordinados para el colaborador evaluado. */
data class ResponseView(
    val id: UUID, val relation: Relation, val reviewerId: UUID?, val status: ResponseStatus, val ratings: Map<String, Int>,
    val comments: String?, val submittedAt: java.time.Instant?,
)

data class ReviewDetail(
    val review: PerformanceReview,
    val cycle: ReviewCycle,
    val goals: List<Goal>,
    val result: PerformanceResult,
    val responses: List<ResponseView>,
)

data class PlanView(val plan: ImprovementPlan, val actions: List<ImprovementAction>)

enum class PerformanceBand { LOW, MEDIUM, HIGH }

data class TalentCell(val employeeId: UUID, val finalScore: BigDecimal, val band: PerformanceBand, val potential: Int)

data class PendingResponse(val response: ReviewResponse, val employeeId: UUID, val cycleName: String, val competencies: List<String>)

/**
 * Desempeño (sección 4.7): ciclos configurables (180°/360°/objetivos), KPI por cargo, metas individuales y departamentales,
 * evaluaciones por relación, resultado sugerido reproducible (nunca decide por sí solo), calibración humana con constancia,
 * reconocimiento del colaborador, planes de mejora y matriz de talento. Resultados anónimos para pares/subordinados.
 */
@Service
class PerformanceService(
    private val access: HrAccessService,
    private val employees: EmployeeFileRepositoryPort,
    private val org: OrgStructureRepositoryPort,
    private val repo: HrPerformanceRepositoryPort,
    private val audit: HrAuditPort,
    private val uow: HrUnitOfWork,
) {

    // ---------------- Ciclos ----------------

    suspend fun createCycle(cmd: CycleCommand): ReviewCycle {
        val actor = access.require(HrPermission.PERFORMANCE_WRITE)
        val c = validateCycle(cmd)
        return uow.inTransaction {
            val ts = now()
            val cycle = ReviewCycle(UUID.randomUUID(), actor.tenantId, c.name, c.model, c.periodStart, c.periodEnd, c.goalWeightPct, c.relationWeights,
                c.minGroupSize, c.lowBelow, c.highFrom, c.competencies, CycleStatus.DRAFT, actor.userId, 0, ts, ts)
            repo.insertCycle(cycle)
            audit.record(event(actor, "CYCLE_CREATED", cycle.id, null, cycle.auditSnapshot(), ENTITY_CYCLE))
            cycle
        }
    }

    /** Solo en borrador; una vez abierto, la fórmula no cambia (reproducibilidad). */
    suspend fun updateCycle(id: UUID, expectedVersion: Long, cmd: CycleCommand): ReviewCycle {
        val actor = access.require(HrPermission.PERFORMANCE_WRITE)
        val c = validateCycle(cmd)
        return uow.inTransaction {
            val cur = loadCycle(actor, id)
            if (cur.status != CycleStatus.DRAFT) throw HrConflictException("El ciclo ya fue abierto; su configuración no cambia")
            val saved = repo.updateCycle(cur.copy(name = c.name, model = c.model, periodStart = c.periodStart, periodEnd = c.periodEnd,
                goalWeightPct = c.goalWeightPct, relationWeights = c.relationWeights, minGroupSize = c.minGroupSize, lowBelow = c.lowBelow,
                highFrom = c.highFrom, competencies = c.competencies, updatedAt = now()), expectedVersion) ?: conflict()
            audit.record(event(actor, "CYCLE_UPDATED", id, cur.auditSnapshot(), saved.auditSnapshot(), ENTITY_CYCLE))
            saved
        }
    }

    suspend fun openCycle(id: UUID, expectedVersion: Long): ReviewCycle = changeCycle(id, expectedVersion, CycleStatus.DRAFT, CycleStatus.OPEN, "CYCLE_OPENED")

    /** Cierra el ciclo: exige que todas las evaluaciones estén calibradas (decisión humana registrada). */
    suspend fun closeCycle(id: UUID, expectedVersion: Long): ReviewCycle {
        val actor = access.require(HrPermission.PERFORMANCE_WRITE)
        val pending = repo.reviewsByCycle(actor.tenantId, id).count { it.status == ReviewStatus.OPEN }
        if (pending > 0) throw HrConflictException("Hay $pending evaluaciones sin calibrar")
        return changeCycle(id, expectedVersion, CycleStatus.OPEN, CycleStatus.CLOSED, "CYCLE_CLOSED")
    }

    suspend fun cycles(): List<ReviewCycle> {
        val actor = access.require(HrPermission.PERFORMANCE_READ)
        return repo.listCycles(actor.tenantId)
    }

    // ---------------- KPI por cargo ----------------

    suspend fun defineKpi(cmd: KpiCommand): Kpi {
        val actor = access.require(HrPermission.PERFORMANCE_WRITE)
        val code = normalizeCode(cmd.code)
        cmd.defaultTarget?.let { if (it <= BigDecimal.ZERO) throw HrValidationException("defaultTarget debe ser positivo") }
        return uow.inTransaction {
            org.findPosition(actor.tenantId, cmd.positionId) ?: throw HrValidationException("Cargo ${cmd.positionId} no existe")
            if (repo.kpiCodeExists(actor.tenantId, cmd.positionId, code)) throw HrConflictException("Ya existe el KPI $code en el cargo")
            val k = Kpi(UUID.randomUUID(), actor.tenantId, cmd.positionId, code, requireName(cmd.name, "name"), requireName(cmd.unit, "unit").take(30),
                cmd.defaultTarget, true, now())
            repo.insertKpi(k)
            audit.record(event(actor, "KPI_DEFINED", k.id, null, mapOf("positionId" to cmd.positionId.toString(), "code" to code), ENTITY_KPI))
            k
        }
    }

    suspend fun setKpiActive(id: UUID, active: Boolean) {
        val actor = access.require(HrPermission.PERFORMANCE_WRITE)
        uow.inTransaction {
            repo.findKpi(actor.tenantId, id) ?: throw HrNotFoundException("KPI $id no existe")
            repo.setKpiActive(actor.tenantId, id, active)
            audit.record(event(actor, if (active) "KPI_ACTIVATED" else "KPI_DEACTIVATED", id, null, null, ENTITY_KPI))
        }
    }

    suspend fun kpis(positionId: UUID, includeInactive: Boolean): List<Kpi> {
        val actor = access.require(HrPermission.PERFORMANCE_READ)
        return repo.kpisByPosition(actor.tenantId, positionId, includeInactive)
    }

    // ---------------- Metas ----------------

    /** Meta individual: RR. HH. o jefe directo. Meta departamental: solo RR. HH. */
    suspend fun createGoal(cmd: GoalCommand): Goal {
        val actor = access.currentActor()
        if ((cmd.employeeId == null) == (cmd.orgUnitId == null)) throw HrValidationException("Indique colaborador o unidad, no ambos")
        if (cmd.target <= BigDecimal.ZERO || cmd.target.scale() > 2) throw HrValidationException("target debe ser positivo (2 decimales)")
        if (cmd.weight !in 0..100) throw HrValidationException("weight debe estar entre 0 y 100")
        return uow.inTransaction {
            val cycle = loadCycle(actor, cmd.cycleId)
            if (cycle.status == CycleStatus.CLOSED) throw HrConflictException("El ciclo está cerrado")
            val employee = cmd.employeeId?.let { loadEmployee(actor, it) }
            if (employee != null) {
                ensureCanManage(actor, employee)
                if (repo.goalsByEmployee(actor.tenantId, cycle.id, employee.id).filter { it.status != GoalStatus.CANCELLED }.sumOf { it.weight } + cmd.weight > 100)
                    throw HrValidationException("Los pesos de las metas del colaborador no pueden superar 100")
            } else {
                if (!actor.can(HrPermission.PERFORMANCE_WRITE)) throw HrForbiddenException("Permiso requerido: ${HrPermission.PERFORMANCE_WRITE}")
                org.findUnit(actor.tenantId, cmd.orgUnitId!!) ?: throw HrValidationException("Unidad ${cmd.orgUnitId} no existe")
            }
            cmd.alignedToGoalId?.let {
                val parent = repo.findGoal(actor.tenantId, it) ?: throw HrValidationException("Meta de alineación $it no existe")
                if (parent.scope != GoalScope.ORG_UNIT || parent.cycleId != cycle.id) throw HrValidationException("La alineación debe ser una meta departamental del mismo ciclo")
            }
            val kpi = cmd.kpiId?.let { repo.findKpi(actor.tenantId, it)?.takeIf { k -> k.active } ?: throw HrValidationException("KPI $it no existe o está inactivo") }
            val ts = now()
            val g = Goal(UUID.randomUUID(), actor.tenantId, cycle.id, if (employee != null) GoalScope.EMPLOYEE else GoalScope.ORG_UNIT, employee?.id, cmd.orgUnitId,
                cmd.alignedToGoalId, kpi?.id, requireName(cmd.title, "title"), optionalText(cmd.description, "description", 4000),
                kpi?.unit ?: requireName(cmd.unit, "unit").take(30), cmd.target, BigDecimal.ZERO.setScale(2), cmd.weight, GoalStatus.ACTIVE, actor.userId, 0, ts, ts)
            repo.insertGoal(g)
            audit.record(event(actor, "GOAL_CREATED", g.id, null, g.auditSnapshot(), ENTITY_GOAL))
            g
        }
    }

    /** Avance: el propio colaborador, su jefe directo o RR. HH. Cambiar el estado a ACHIEVED/MISSED/CANCELLED lo hace el jefe o RR. HH. */
    suspend fun updateGoalProgress(goalId: UUID, expectedVersion: Long, progress: BigDecimal, status: GoalStatus): Goal {
        val actor = access.currentActor()
        if (progress < BigDecimal.ZERO || progress.scale() > 2) throw HrValidationException("progress inválido (≥ 0, 2 decimales)")
        return uow.inTransaction {
            val g = repo.findGoal(actor.tenantId, goalId) ?: throw HrNotFoundException("Meta $goalId no existe")
            if (loadCycle(actor, g.cycleId).status == CycleStatus.CLOSED) throw HrConflictException("El ciclo está cerrado")
            if (g.status != GoalStatus.ACTIVE) throw HrConflictException("La meta ya está cerrada (${g.status})")
            val own = g.employeeId != null && employees.findIdByUser(actor.tenantId, actor.userId) == g.employeeId
            if (g.employeeId != null) {
                val emp = loadEmployee(actor, g.employeeId)
                if (own) { if (status != GoalStatus.ACTIVE) throw HrForbiddenException("Solo el jefe directo o RR. HH. cierra la meta") } else ensureCanManage(actor, emp)
            } else if (!actor.can(HrPermission.PERFORMANCE_WRITE)) throw HrForbiddenException("Permiso requerido: ${HrPermission.PERFORMANCE_WRITE}")
            val saved = repo.updateGoal(g.copy(progress = progress, status = status, updatedAt = now()), expectedVersion) ?: conflict()
            audit.record(event(actor, "GOAL_UPDATED", goalId, g.auditSnapshot(), saved.auditSnapshot(), ENTITY_GOAL))
            saved
        }
    }

    suspend fun goals(cycleId: UUID, employeeId: UUID): List<Goal> {
        val actor = access.currentActor()
        val emp = loadEmployee(actor, employeeId)
        ensureCanView(actor, emp)
        return repo.goalsByEmployee(actor.tenantId, cycleId, employeeId)
    }

    suspend fun unitGoals(cycleId: UUID, orgUnitId: UUID): List<Goal> {
        val actor = access.require(HrPermission.PERFORMANCE_READ)
        return repo.goalsByUnit(actor.tenantId, cycleId, orgUnitId)
    }

    // ---------------- Evaluaciones ----------------

    /**
     * Crea las evaluaciones de los colaboradores indicados: autoevaluación y jefe directo según el modelo, más pares y
     * subordinados explícitos en 360°. Ningún evaluador puede evaluarse a sí mismo salvo en la autoevaluación.
     */
    suspend fun startReviews(cycleId: UUID, setups: List<ReviewSetup>): List<PerformanceReview> {
        val actor = access.require(HrPermission.PERFORMANCE_WRITE)
        if (setups.isEmpty() || setups.size > 500) throw HrValidationException("Entre 1 y 500 colaboradores")
        return uow.inTransaction {
            val cycle = loadCycle(actor, cycleId)
            if (cycle.status != CycleStatus.OPEN) throw HrConflictException("El ciclo no está abierto")
            setups.map { s ->
                val emp = loadEmployee(actor, s.employeeId)
                if (emp.status != EmployeeStatus.ACTIVE) throw HrConflictException("${emp.firstName} ${emp.lastName} no está activo")
                if (repo.findReview(actor.tenantId, cycleId, emp.id) != null) throw HrConflictException("${emp.firstName} ${emp.lastName} ya tiene evaluación en el ciclo")
                if ((s.peers.isNotEmpty() && Relation.PEER !in cycle.model.relations) || (s.subordinates.isNotEmpty() && Relation.SUBORDINATE !in cycle.model.relations))
                    throw HrValidationException("El modelo ${cycle.model} no admite pares/subordinados")
                val reviewers = buildList {
                    if (Relation.SELF in cycle.model.relations) add(emp.id to Relation.SELF)
                    if (Relation.MANAGER in cycle.model.relations) add((emp.managerId ?: throw HrValidationException("${emp.firstName} ${emp.lastName} no tiene jefe directo")) to Relation.MANAGER)
                    s.peers.forEach { add(it to Relation.PEER) }
                    s.subordinates.forEach { add(it to Relation.SUBORDINATE) }
                }
                if (reviewers.map { it.first to it.second }.toSet().size != reviewers.size) throw HrValidationException("Evaluador repetido")
                reviewers.forEach { (id, rel) ->
                    if (rel != Relation.SELF && id == emp.id) throw HrValidationException("Un colaborador no puede evaluarse como $rel")
                    loadEmployee(actor, id)
                }
                val ts = now()
                val review = PerformanceReview(UUID.randomUUID(), actor.tenantId, cycleId, emp.id, ReviewStatus.OPEN, null, null, null, null, null, null, null, null, 0, ts, ts)
                repo.insertReview(review)
                reviewers.forEach { (id, rel) ->
                    repo.insertResponse(ReviewResponse(UUID.randomUUID(), actor.tenantId, review.id, id, rel, ResponseStatus.PENDING, emptyMap(), null, null))
                }
                audit.record(event(actor, "REVIEW_STARTED", review.id, null, review.auditSnapshot() + ("reviewers" to reviewers.size), ENTITY_REVIEW))
                review
            }
        }
    }

    suspend fun myPending(): List<PendingResponse> {
        val actor = access.currentActor()
        val me = employees.findIdByUser(actor.tenantId, actor.userId) ?: throw HrForbiddenException("Su usuario no está vinculado a un colaborador")
        return repo.pendingByReviewer(actor.tenantId, me).mapNotNull { r ->
            val review = repo.findReview(actor.tenantId, r.reviewId) ?: return@mapNotNull null
            val cycle = repo.findCycle(actor.tenantId, review.cycleId)?.takeIf { it.status == CycleStatus.OPEN } ?: return@mapNotNull null
            PendingResponse(r, review.employeeId, cycle.name, cycle.competencies)
        }
    }

    /** Envía la evaluación del evaluador asignado: todas las competencias del ciclo con calificación 1–5. */
    suspend fun submit(responseId: UUID, ratings: Map<String, Int>, comments: String?): ReviewResponse {
        val actor = access.currentActor()
        val me = employees.findIdByUser(actor.tenantId, actor.userId) ?: throw HrForbiddenException("Su usuario no está vinculado a un colaborador")
        val text = optionalText(comments, "comments", 4000)
        return uow.inTransaction {
            val r = repo.findResponse(actor.tenantId, responseId) ?: throw HrNotFoundException("Evaluación $responseId no existe")
            if (r.reviewerId != me) throw HrForbiddenException("Esta evaluación está asignada a otra persona")
            if (r.status != ResponseStatus.PENDING) throw HrConflictException("La evaluación ya fue enviada")
            val review = loadReviewRow(actor, r.reviewId)
            val cycle = loadCycle(actor, review.cycleId)
            if (cycle.status != CycleStatus.OPEN || review.status != ReviewStatus.OPEN) throw HrConflictException("La evaluación está cerrada")
            val clean = ratings.mapKeys { it.key.trim() }
            if (clean.keys != cycle.competencies.toSet()) throw HrValidationException("Califique exactamente las competencias del ciclo: ${cycle.competencies.joinToString()}")
            clean.values.forEach { if (it !in 1..5) throw HrValidationException("Cada calificación va de 1 a 5") }
            val saved = r.copy(status = ResponseStatus.SUBMITTED, ratings = clean, comments = text, submittedAt = now())
            repo.updateResponse(saved)
            audit.record(event(actor, "REVIEW_SUBMITTED", review.id, null, mapOf("relation" to r.relation.name), ENTITY_REVIEW))
            saved
        }
    }

    /** Detalle según quién consulta: RR. HH. y jefe ven todo; el colaborador solo tras la calibración y con pares/subordinados anónimos y agregados. */
    suspend fun review(reviewId: UUID): ReviewDetail {
        val actor = access.currentActor()
        val review = loadReviewRow(actor, reviewId)
        val emp = loadEmployee(actor, review.employeeId)
        val cycle = loadCycle(actor, review.cycleId)
        val me = employees.findIdByUser(actor.tenantId, actor.userId)
        val privileged = actor.can(HrPermission.PERFORMANCE_READ) || (me != null && emp.managerId == me)
        val own = me == emp.id
        if (!privileged && !own) throw HrForbiddenException("Sin acceso a esta evaluación")
        val responses = repo.responsesByReview(actor.tenantId, reviewId)
        val goals = repo.goalsByEmployee(actor.tenantId, cycle.id, emp.id)
        val result = PerformanceCalculator.compute(cycle, goals, responses)
        // Quien consulta su propia evaluación la ve como colaborador (anónima y tras calibrar), aunque tenga rol de RR. HH.
        if (!own) return ReviewDetail(review, cycle, goals, result, responses.map { it.view(true) })
        if (review.status == ReviewStatus.OPEN) throw HrForbiddenException("Los resultados estarán disponibles al calibrar la evaluación")
        val hidden = setOf(Relation.PEER, Relation.SUBORDINATE).filter { rel -> responses.count { it.relation == rel && it.status == ResponseStatus.SUBMITTED } < cycle.minGroupSize }
        val visible = responses.filter { it.status == ResponseStatus.SUBMITTED && it.relation !in hidden }
        val shownGroups = result.byRelation.filterKeys { it !in hidden }
        return ReviewDetail(review, cycle, goals, result.copy(byRelation = shownGroups), visible.map { it.view(it.relation == Relation.SELF || it.relation == Relation.MANAGER) })
    }

    suspend fun reviews(cycleId: UUID): List<PerformanceReview> {
        val actor = access.require(HrPermission.PERFORMANCE_READ)
        loadCycle(actor, cycleId)
        return repo.reviewsByCycle(actor.tenantId, cycleId)
    }

    suspend fun myReviews(): List<PerformanceReview> {
        val actor = access.currentActor()
        val me = employees.findIdByUser(actor.tenantId, actor.userId) ?: throw HrForbiddenException("Su usuario no está vinculado a un colaborador")
        return repo.reviewsByEmployee(actor.tenantId, me)
    }

    /**
     * Calibración humana: fija la nota final (0–100) y el potencial. La sugerida solo orienta; si difiere, la nota exige motivo.
     * Requiere la evaluación del jefe directo cuando el modelo la incluye. Quien calibra no es el evaluado (OWNER exento).
     */
    suspend fun calibrate(reviewId: UUID, expectedVersion: Long, cmd: CalibrationCommand): PerformanceReview {
        val actor = access.require(HrPermission.PERFORMANCE_WRITE)
        if (cmd.finalScore < BigDecimal.ZERO || cmd.finalScore > HUNDRED || cmd.finalScore.scale() > 2) throw HrValidationException("finalScore debe estar entre 0 y 100 (2 decimales)")
        if (cmd.potential != null && cmd.potential !in 1..3) throw HrValidationException("potential debe ser 1, 2 o 3")
        val note = optionalText(cmd.note, "note", 4000)
        return uow.inTransaction {
            val review = loadReviewRow(actor, reviewId)
            if (review.status != ReviewStatus.OPEN) throw HrConflictException("La evaluación ya fue calibrada")
            val cycle = loadCycle(actor, review.cycleId)
            if (cycle.status != CycleStatus.OPEN) throw HrConflictException("El ciclo no está abierto")
            if (!actor.isOwner && employees.findIdByUser(actor.tenantId, actor.userId) == review.employeeId) throw HrForbiddenException("No puede calibrar su propia evaluación")
            val responses = repo.responsesByReview(actor.tenantId, reviewId)
            if (Relation.MANAGER in cycle.model.relations && responses.none { it.relation == Relation.MANAGER && it.status == ResponseStatus.SUBMITTED })
                throw HrConflictException("Falta la evaluación del jefe directo")
            val suggested = PerformanceCalculator.compute(cycle, repo.goalsByEmployee(actor.tenantId, cycle.id, review.employeeId), responses).suggested
            if (suggested == null) throw HrConflictException("No hay metas ni evaluaciones enviadas para calcular")
            if (cmd.finalScore.compareTo(suggested) != 0 && note == null) throw HrValidationException("La nota final difiere de la sugerida ($suggested): indique el motivo")
            val ts = now()
            val saved = repo.updateReview(review.copy(status = ReviewStatus.CALIBRATED, suggestedScore = suggested, finalScore = cmd.finalScore, potential = cmd.potential,
                calibrationNote = note, calibratedBy = actor.userId, calibratedAt = ts, updatedAt = ts), expectedVersion) ?: conflict()
            audit.record(event(actor, "REVIEW_CALIBRATED", reviewId, review.auditSnapshot(), saved.auditSnapshot(), ENTITY_REVIEW))
            saved
        }
    }

    /** El colaborador toma conocimiento del resultado y puede dejar sus comentarios. */
    suspend fun acknowledge(reviewId: UUID, expectedVersion: Long, comment: String?): PerformanceReview {
        val actor = access.currentActor()
        val me = employees.findIdByUser(actor.tenantId, actor.userId) ?: throw HrForbiddenException("Su usuario no está vinculado a un colaborador")
        val text = optionalText(comment, "comment", 4000)
        return uow.inTransaction {
            val review = loadReviewRow(actor, reviewId)
            if (review.employeeId != me) throw HrForbiddenException("Solo el colaborador evaluado puede registrarlo")
            if (review.status != ReviewStatus.CALIBRATED) throw HrConflictException("La evaluación no está calibrada o ya fue reconocida")
            val ts = now()
            val saved = repo.updateReview(review.copy(status = ReviewStatus.ACKNOWLEDGED, employeeComment = text, acknowledgedAt = ts, updatedAt = ts), expectedVersion) ?: conflict()
            audit.record(event(actor, "REVIEW_ACKNOWLEDGED", reviewId, review.auditSnapshot(), saved.auditSnapshot(), ENTITY_REVIEW))
            saved
        }
    }

    /** Matriz desempeño × potencial del ciclo, con las bandas configuradas en el ciclo. */
    suspend fun talentMatrix(cycleId: UUID): List<TalentCell> {
        val actor = access.require(HrPermission.PERFORMANCE_READ)
        val cycle = loadCycle(actor, cycleId)
        return repo.reviewsByCycle(actor.tenantId, cycleId).filter { it.status != ReviewStatus.OPEN && it.finalScore != null && it.potential != null }.map {
            val s = it.finalScore!!
            val band = when {
                s < BigDecimal(cycle.lowBelow) -> PerformanceBand.LOW
                s >= BigDecimal(cycle.highFrom) -> PerformanceBand.HIGH
                else -> PerformanceBand.MEDIUM
            }
            TalentCell(it.employeeId, s, band, it.potential!!)
        }
    }

    // ---------------- Planes de mejora ----------------

    suspend fun createPlan(cmd: PlanCommand): PlanView {
        val actor = access.currentActor()
        val reason = optionalText(cmd.reason, "reason", 4000) ?: throw HrValidationException("reason es obligatorio")
        if (cmd.dueDate.isBefore(cmd.startDate)) throw HrValidationException("dueDate debe ser igual o posterior a startDate")
        if (cmd.actions.isEmpty() || cmd.actions.size > 30) throw HrValidationException("Entre 1 y 30 acciones")
        cmd.actions.forEach { if (it.dueDate.isBefore(cmd.startDate) || it.dueDate.isAfter(cmd.dueDate)) throw HrValidationException("Cada acción vence dentro del plazo del plan") }
        return uow.inTransaction {
            val emp = loadEmployee(actor, cmd.employeeId)
            ensureCanManage(actor, emp)
            if (!actor.isOwner && employees.findIdByUser(actor.tenantId, actor.userId) == emp.id) throw HrForbiddenException("No puede crear su propio plan de mejora")
            cmd.reviewId?.let { if (loadReviewRow(actor, it).employeeId != emp.id) throw HrValidationException("La evaluación pertenece a otro colaborador") }
            if (repo.plansByEmployee(actor.tenantId, emp.id).any { it.status == PlanStatus.ACTIVE }) throw HrConflictException("El colaborador ya tiene un plan de mejora activo")
            val ts = now()
            val p = ImprovementPlan(UUID.randomUUID(), actor.tenantId, emp.id, cmd.reviewId, reason, cmd.startDate, cmd.dueDate, PlanStatus.ACTIVE, null, actor.userId, 0, ts, ts)
            repo.insertPlan(p)
            val actions = cmd.actions.map { ImprovementAction(UUID.randomUUID(), actor.tenantId, p.id, requireText(it.description), it.dueDate, null, null).also { a -> repo.insertAction(a) } }
            audit.record(event(actor, "PLAN_CREATED", p.id, null, mapOf("employeeId" to emp.id.toString(), "actions" to actions.size, "dueDate" to p.dueDate.toString()), ENTITY_PLAN))
            PlanView(p, actions)
        }
    }

    suspend fun completeAction(planId: UUID, actionId: UUID, note: String?): ImprovementAction {
        val actor = access.currentActor()
        val text = optionalText(note, "note", 2000)
        return uow.inTransaction {
            val p = loadPlan(actor, planId)
            if (p.status != PlanStatus.ACTIVE) throw HrConflictException("El plan está cerrado")
            ensureCanManage(actor, loadEmployee(actor, p.employeeId))
            val a = repo.actions(actor.tenantId, planId).firstOrNull { it.id == actionId } ?: throw HrNotFoundException("Acción $actionId no existe")
            if (a.doneAt != null) throw HrConflictException("La acción ya fue completada")
            val saved = a.copy(doneAt = now(), doneNote = text)
            repo.updateAction(saved)
            audit.record(event(actor, "PLAN_ACTION_DONE", planId, null, mapOf("actionId" to actionId.toString()), ENTITY_PLAN))
            saved
        }
    }

    /** Cierra el plan con resultado documentado; solo si la decisión es de una persona con autoridad sobre el colaborador. */
    suspend fun closePlan(planId: UUID, expectedVersion: Long, status: PlanStatus, outcome: String): ImprovementPlan {
        val actor = access.currentActor()
        if (status == PlanStatus.ACTIVE) throw HrValidationException("status debe ser COMPLETED o CANCELLED")
        val text = optionalText(outcome, "outcome", 4000) ?: throw HrValidationException("outcome es obligatorio")
        return uow.inTransaction {
            val p = loadPlan(actor, planId)
            if (p.status != PlanStatus.ACTIVE) throw HrConflictException("El plan ya está cerrado")
            ensureCanManage(actor, loadEmployee(actor, p.employeeId))
            val saved = repo.updatePlan(p.copy(status = status, outcome = text, updatedAt = now()), expectedVersion) ?: conflict()
            audit.record(event(actor, "PLAN_${status.name}", planId, null, mapOf("outcome" to text), ENTITY_PLAN))
            saved
        }
    }

    suspend fun plans(employeeId: UUID): List<PlanView> {
        val actor = access.currentActor()
        val emp = loadEmployee(actor, employeeId)
        ensureCanView(actor, emp)
        return repo.plansByEmployee(actor.tenantId, employeeId).map { PlanView(it, repo.actions(actor.tenantId, it.id)) }
    }

    // ---------------- Reglas ----------------

    private suspend fun changeCycle(id: UUID, expectedVersion: Long, from: CycleStatus, to: CycleStatus, action: String): ReviewCycle {
        val actor = access.require(HrPermission.PERFORMANCE_WRITE)
        return uow.inTransaction {
            val c = loadCycle(actor, id)
            if (c.status != from) throw HrConflictException("El ciclo no está en estado $from")
            val saved = repo.updateCycle(c.copy(status = to, updatedAt = now()), expectedVersion) ?: conflict()
            audit.record(event(actor, action, id, c.auditSnapshot(), saved.auditSnapshot(), ENTITY_CYCLE))
            saved
        }
    }

    private suspend fun ensureCanManage(actor: HrActor, emp: EmployeeRecord) {
        if (actor.can(HrPermission.PERFORMANCE_WRITE)) return
        val me = employees.findIdByUser(actor.tenantId, actor.userId)
        if (me == null || emp.managerId != me) throw HrForbiddenException("Solo el jefe directo o RR. HH. puede hacerlo")
    }

    private suspend fun ensureCanView(actor: HrActor, emp: EmployeeRecord) {
        if (actor.can(HrPermission.PERFORMANCE_READ)) return
        val me = employees.findIdByUser(actor.tenantId, actor.userId)
        if (me == null || (emp.id != me && emp.managerId != me)) throw HrForbiddenException("Sin acceso a la información de desempeño de este colaborador")
    }

    private fun ReviewResponse.view(identified: Boolean) = ResponseView(id, relation, if (identified) reviewerId else null, status, ratings, comments, submittedAt)

    private fun validateCycle(c: CycleCommand): CycleCommand {
        if (c.periodEnd.isBefore(c.periodStart)) throw HrValidationException("periodEnd debe ser igual o posterior a periodStart")
        if (c.goalWeightPct !in 0..100) throw HrValidationException("goalWeightPct debe estar entre 0 y 100")
        if (c.minGroupSize !in 1..20) throw HrValidationException("minGroupSize debe estar entre 1 y 20")
        if (c.lowBelow !in 1..100 || c.highFrom !in 1..100 || c.highFrom <= c.lowBelow) throw HrValidationException("Umbrales inválidos: lowBelow < highFrom (1–100)")
        val weights = c.relationWeights.filterValues { it > 0 }
        if (weights.keys.any { it !in c.model.relations }) throw HrValidationException("Hay pesos para relaciones que el modelo ${c.model} no usa")
        if (weights.values.sum() != 100) throw HrValidationException("Los pesos de las relaciones deben sumar 100")
        if (c.relationWeights.values.any { it < 0 }) throw HrValidationException("Pesos negativos no permitidos")
        val comps = c.competencies.map { requireName(it, "competencia").take(100) }
        if (comps.isEmpty() || comps.size > 20) throw HrValidationException("Entre 1 y 20 competencias")
        if (comps.map { it.lowercase() }.toSet().size != comps.size) throw HrValidationException("Competencia repetida")
        return c.copy(name = requireName(c.name, "name"), relationWeights = weights, competencies = comps)
    }

    private fun requireText(raw: String) = optionalText(raw, "description", 2000) ?: throw HrValidationException("description es obligatorio")

    private suspend fun loadCycle(actor: HrActor, id: UUID) = repo.findCycle(actor.tenantId, id) ?: throw HrNotFoundException("Ciclo $id no existe")
    private suspend fun loadReviewRow(actor: HrActor, id: UUID) = repo.findReview(actor.tenantId, id) ?: throw HrNotFoundException("Evaluación $id no existe")
    private suspend fun loadPlan(actor: HrActor, id: UUID) = repo.findPlan(actor.tenantId, id) ?: throw HrNotFoundException("Plan $id no existe")
    private suspend fun loadEmployee(actor: HrActor, id: UUID) = employees.find(actor.tenantId, id) ?: throw HrNotFoundException("Colaborador $id no existe")

    private fun conflict(): Nothing = throw HrConflictException("El registro fue modificado por otro usuario; recargue y reintente")

    companion object {
        const val ENTITY_CYCLE = "REVIEW_CYCLE"
        const val ENTITY_KPI = "KPI"
        const val ENTITY_GOAL = "GOAL"
        const val ENTITY_REVIEW = "PERFORMANCE_REVIEW"
        const val ENTITY_PLAN = "IMPROVEMENT_PLAN"
        private val HUNDRED = BigDecimal(100)
    }
}
