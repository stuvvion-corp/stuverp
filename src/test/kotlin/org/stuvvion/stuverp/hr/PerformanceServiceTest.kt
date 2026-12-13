package org.stuvvion.stuverp.hr

import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.stuvvion.stuverp.core.model.hr.HrConflictException
import org.stuvvion.stuverp.core.model.hr.HrForbiddenException
import org.stuvvion.stuverp.core.model.hr.HrValidationException
import org.stuvvion.stuverp.core.model.hr.access.AuthenticatedPrincipal
import org.stuvvion.stuverp.core.model.hr.access.HrRole
import org.stuvvion.stuverp.core.model.hr.access.HrRoleGrant
import org.stuvvion.stuverp.core.model.hr.employee.*
import org.stuvvion.stuverp.core.model.hr.performance.*
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService
import org.stuvvion.stuverp.core.service.hr.performance.*
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import kotlin.test.*

class PerformanceServiceTest {
    private val tenant = UUID.randomUUID()
    private val owner = UUID.randomUUID()
    private val principal = FakePrincipal(AuthenticatedPrincipal(owner, tenant, "OWNER"))
    private val grants = InMemoryGrants()
    private val audit = InMemoryAudit()
    private val file = InMemoryEmployeeFile()
    private val repo = InMemoryPerformance()
    private val access = HrAccessService(principal, grants, audit, DirectUnitOfWork)
    private val service = PerformanceService(access, file, InMemoryOrgRepo(), repo, audit, DirectUnitOfWork)

    private val boss = UUID.randomUUID()
    private val ana = UUID.randomUUID()
    private val luis = UUID.randomUUID()
    private val eva = UUID.randomUUID()
    private val bossUser = UUID.randomUUID()
    private val anaUser = UUID.randomUUID()
    private val luisUser = UUID.randomUUID()

    init {
        val ts = Instant.now()
        fun emp(id: UUID, idn: String, name: String, manager: UUID?, user: UUID?) {
            file.employees[id] = EmployeeRecord(id, tenant, IdType.CEDULA, idn, name, "X", null, null, null, null, null, null, LocalDate.of(2024, 1, 1),
                EmployeeStatus.ACTIVE, null, null, manager, BigDecimal("900.00"), 0, ts, ts)
            user?.let { file.users[id] = it }
        }
        emp(boss, "1710034065", "Jefe", null, bossUser)
        emp(ana, "0912345675", "Ana", boss, anaUser)
        emp(luis, "0926687856", "Luis", boss, luisUser)
        emp(eva, "1710034073", "Eva", boss, null)
    }

    private fun actAs(userId: UUID?, role: HrRole? = null) {
        val u = userId ?: UUID.randomUUID()
        role?.let { grants.grants += HrRoleGrant(tenant, u, it, owner, Instant.now()) }
        principal.principal = AuthenticatedPrincipal(u, tenant, "MEMBER")
    }

    private fun cmd(model: ReviewModel = ReviewModel.REVIEW_360, weights: Map<Relation, Int> = mapOf(Relation.MANAGER to 50, Relation.SELF to 10, Relation.PEER to 40)) =
        CycleCommand("Evaluación 2026", model, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31), 40, weights, 2, 60, 80, listOf("Calidad", "Trabajo en equipo"))

    private suspend fun openCycle(model: ReviewModel = ReviewModel.REVIEW_360, weights: Map<Relation, Int> = mapOf(Relation.MANAGER to 50, Relation.SELF to 10, Relation.PEER to 40)): ReviewCycle {
        val c = service.createCycle(cmd(model, weights))
        return service.openCycle(c.id, 0)
    }

    @Test
    fun `calculo determinista de metas y competencias`() {
        val cycle = ReviewCycle(UUID.randomUUID(), tenant, "c", ReviewModel.REVIEW_360, LocalDate.now(), LocalDate.now(), 40,
            mapOf(Relation.MANAGER to 50, Relation.SELF to 10, Relation.PEER to 40), 2, 60, 80, listOf("a", "b"), CycleStatus.OPEN, owner, 0, Instant.now(), Instant.now())
        fun goal(w: Int, target: String, progress: String, st: GoalStatus = GoalStatus.ACTIVE) = Goal(UUID.randomUUID(), tenant, cycle.id, GoalScope.EMPLOYEE, ana, null, null, null, "g", null,
            "u", BigDecimal(target), BigDecimal(progress), w, st, owner, 0, Instant.now(), Instant.now())
        fun resp(rel: Relation, vararg r: Int) = ReviewResponse(UUID.randomUUID(), tenant, UUID.randomUUID(), UUID.randomUUID(), rel, ResponseStatus.SUBMITTED,
            r.mapIndexed { i, v -> "c$i" to v }.toMap(), null, Instant.now())
        // Metas: 60% con cumplimiento 100%, 40% con 50% ⇒ 80. Competencias: jefe 4, auto 5, pares (3 y 5 ⇒ 4) ⇒ (4×50+5×10+4×40)/100 = 4.1 ⇒ 82.
        val r = PerformanceCalculator.compute(cycle, listOf(goal(60, "10", "12"), goal(40, "10", "5"), goal(50, "10", "0", GoalStatus.CANCELLED)),
            listOf(resp(Relation.MANAGER, 4, 4), resp(Relation.SELF, 5, 5), resp(Relation.PEER, 3, 3), resp(Relation.PEER, 5, 5)))
        assertEquals(BigDecimal("80.00"), r.goalAttainment)
        assertEquals(BigDecimal("82.00"), r.competencyScore)
        assertEquals(BigDecimal("81.20"), r.suggested) // 80×0.4 + 82×0.6
        assertFalse(r.partial)
        assertEquals(2, r.byRelation.getValue(Relation.PEER).responses)
        val onlyGoals = PerformanceCalculator.compute(cycle, listOf(goal(100, "4", "1")), emptyList())
        assertEquals(BigDecimal("25.00"), onlyGoals.suggested); assertTrue(onlyGoals.partial)
        assertNull(PerformanceCalculator.compute(cycle, emptyList(), emptyList()).suggested)
    }

    @Test
    fun `configuracion del ciclo se valida y se congela al abrir`() = runTest {
        assertThrows<HrValidationException> { service.createCycle(cmd(weights = mapOf(Relation.MANAGER to 60, Relation.SELF to 30))) }
        assertThrows<HrValidationException> { service.createCycle(cmd(ReviewModel.REVIEW_180, mapOf(Relation.MANAGER to 50, Relation.PEER to 50))) }
        assertThrows<HrValidationException> { service.createCycle(cmd().copy(lowBelow = 80, highFrom = 60)) }
        assertThrows<HrValidationException> { service.createCycle(cmd().copy(competencies = listOf("A", "a"))) }
        val c = openCycle()
        assertThrows<HrConflictException> { service.updateCycle(c.id, c.version, cmd()) }
    }

    @Test
    fun `flujo completo 360 con anonimato, calibracion humana y reconocimiento`() = runTest {
        val cycle = openCycle()
        val g = service.createGoal(GoalCommand(cycle.id, ana, null, null, null, "Reducir defectos", null, "%", BigDecimal("100"), 70))
        assertThrows<HrValidationException> { service.createGoal(GoalCommand(cycle.id, ana, null, null, null, "Otra", null, "u", BigDecimal("10"), 40)) } // 110 %
        actAs(anaUser) // el colaborador actualiza su avance pero no cierra la meta
        val upd = service.updateGoalProgress(g.id, 0, BigDecimal("90"), GoalStatus.ACTIVE)
        assertThrows<HrForbiddenException> { service.updateGoalProgress(g.id, upd.version, BigDecimal("95"), GoalStatus.ACHIEVED) }
        assertThrows<HrForbiddenException> { service.createGoal(GoalCommand(cycle.id, ana, null, null, null, "Autoasignada", null, "u", BigDecimal("1"), 10)) }

        asOwner()
        assertThrows<HrValidationException> { service.startReviews(cycle.id, listOf(ReviewSetup(ana, peers = listOf(ana)))) }
        val reviews = service.startReviews(cycle.id, listOf(ReviewSetup(ana, peers = listOf(luis, eva))))
        val review = reviews.single()
        assertThrows<HrConflictException> { service.startReviews(cycle.id, listOf(ReviewSetup(ana))) }

        suspend fun answer(user: UUID, ratings: Map<String, Int>, comments: String? = null) {
            actAs(user)
            val p = service.myPending().first { it.employeeId == ana }
            service.submit(p.response.id, ratings, comments)
        }
        actAs(luisUser)
        assertThrows<HrValidationException> { service.submit(service.myPending().first().response.id, mapOf("Calidad" to 4), null) } // faltan competencias
        assertThrows<HrForbiddenException> { // evaluación de otra persona
            actAs(anaUser); service.submit(repo.responses.values.first { it.reviewerId == boss }.id, mapOf("Calidad" to 4, "Trabajo en equipo" to 4), null)
        }
        answer(luisUser, mapOf("Calidad" to 3, "Trabajo en equipo" to 3), "Podría delegar más")
        answer(anaUser, mapOf("Calidad" to 5, "Trabajo en equipo" to 5))

        // Calibrar exige al jefe directo.
        asOwner()
        assertThrows<HrConflictException> { service.calibrate(review.id, 0, CalibrationCommand(BigDecimal("80"), 2, "x")) }
        answer(bossUser, mapOf("Calidad" to 4, "Trabajo en equipo" to 4), "Buen desempeño")
        // El evaluado no ve nada hasta que se calibre.
        actAs(anaUser)
        assertThrows<HrForbiddenException> { service.review(review.id) }
        // El jefe ve todo, identificado.
        actAs(bossUser)
        assertTrue(service.review(review.id).responses.all { it.reviewerId != null })
        assertThrows<HrForbiddenException> { service.calibrate(review.id, 0, CalibrationCommand(BigDecimal("80"), 2, "x")) } // sin PERFORMANCE_WRITE

        asOwner()
        // suggested: metas 90 %; competencias: jefe 4, auto 5, pares (3+... luis 3, eva pendiente) ⇒ pares 3 ⇒ (4×50+5×10+3×40)/100 = 3.7 ⇒ 74 ⇒ 0.4×90+0.6×74 = 80.4
        assertEquals(BigDecimal("80.40"), PerformanceCalculator.compute(repo.cycles.getValue(cycle.id), repo.goals.values.toList(), repo.responses.values.toList()).suggested)
        assertThrows<HrValidationException> { service.calibrate(review.id, 0, CalibrationCommand(BigDecimal("90"), 3, null)) } // difiere sin motivo
        assertThrows<HrValidationException> { service.calibrate(review.id, 0, CalibrationCommand(BigDecimal("101"), 3, "x")) }
        val cal = service.calibrate(review.id, 0, CalibrationCommand(BigDecimal("85"), 3, "Impacto en el proyecto X"))
        assertEquals(BigDecimal("80.40"), cal.suggestedScore)
        assertEquals(ReviewStatus.CALIBRATED, cal.status)

        // Matriz de talento con los umbrales del ciclo (60/80): 85 ⇒ ALTO, potencial 3.
        val cell = service.talentMatrix(cycle.id).single()
        assertEquals(PerformanceBand.HIGH, cell.band); assertEquals(3, cell.potential)

        // El colaborador ve su resultado: con 1 sola respuesta de pares (< mínimo 2) el grupo se oculta y nadie queda identificado como par.
        actAs(anaUser)
        val mine = service.review(review.id)
        assertEquals(setOf(Relation.SELF, Relation.MANAGER), mine.responses.map { it.relation }.toSet())
        assertFalse(mine.result.byRelation.containsKey(Relation.PEER))
        assertEquals(0, BigDecimal("85").compareTo(mine.review.finalScore))
        assertEquals(1, service.myReviews().size)
        assertThrows<HrForbiddenException> { actAs(luisUser); service.review(review.id) } // otro colaborador
        actAs(anaUser)
        val ack = service.acknowledge(review.id, 1, "De acuerdo")
        assertEquals(ReviewStatus.ACKNOWLEDGED, ack.status)
        assertThrows<HrConflictException> { service.acknowledge(review.id, ack.version, null) }

        asOwner()
        assertEquals(CycleStatus.CLOSED, service.closeCycle(cycle.id, 1).status)
        assertTrue(audit.events.any { it.action == "REVIEW_CALIBRATED" && it.after.toString().contains("85") })
    }

    @Test
    fun `no se cierra el ciclo con evaluaciones sin calibrar y planes de mejora exigen autoridad`() = runTest {
        val cycle = openCycle(ReviewModel.OBJECTIVES, mapOf(Relation.MANAGER to 100))
        service.startReviews(cycle.id, listOf(ReviewSetup(luis)))
        assertThrows<HrConflictException> { service.closeCycle(cycle.id, 1) }
        assertThrows<HrValidationException> { service.startReviews(cycle.id, listOf(ReviewSetup(boss))) } // el jefe no tiene jefe

        val plan = PlanCommand(luis, null, "Brecha en calidad", LocalDate.of(2026, 3, 1), LocalDate.of(2026, 6, 1), listOf(ActionCommand("Curso de calidad", LocalDate.of(2026, 4, 1))))
        actAs(anaUser)
        assertThrows<HrForbiddenException> { service.createPlan(plan) } // no es jefe de Luis
        actAs(luisUser)
        assertThrows<HrForbiddenException> { service.createPlan(plan) } // ni el propio colaborador
        actAs(bossUser)
        assertThrows<HrValidationException> { service.createPlan(plan.copy(actions = listOf(ActionCommand("Fuera de plazo", LocalDate.of(2026, 7, 1))))) }
        val v = service.createPlan(plan)
        assertThrows<HrConflictException> { service.createPlan(plan) }
        service.completeAction(v.plan.id, v.actions.single().id, "Hecho")
        assertThrows<HrValidationException> { service.closePlan(v.plan.id, 0, PlanStatus.COMPLETED, " ") }
        assertEquals(PlanStatus.COMPLETED, service.closePlan(v.plan.id, 0, PlanStatus.COMPLETED, "Mejoró").status)
        actAs(luisUser) // el colaborador consulta su plan
        assertEquals(1, service.plans(luis).size)
        actAs(anaUser)
        assertThrows<HrForbiddenException> { service.plans(luis) }
    }

    @Test
    fun `metas departamentales solo RR HH y alineacion`() = runTest {
        val cycle = openCycle()
        actAs(bossUser)
        val unit = UUID.randomUUID()
        assertThrows<HrForbiddenException> { service.createGoal(GoalCommand(cycle.id, null, unit, null, null, "Meta", null, "u", BigDecimal.TEN, 0)) }
        assertThrows<HrValidationException> { service.createGoal(GoalCommand(cycle.id, ana, unit, null, null, "Meta", null, "u", BigDecimal.TEN, 0)) }
    }

    private fun asOwner() { principal.principal = AuthenticatedPrincipal(owner, tenant, "OWNER") }
}
