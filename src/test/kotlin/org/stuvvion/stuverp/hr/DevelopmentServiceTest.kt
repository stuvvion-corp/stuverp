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
import org.stuvvion.stuverp.core.model.hr.development.*
import org.stuvvion.stuverp.core.model.hr.employee.*
import org.stuvvion.stuverp.core.model.hr.org.OrgUnitType
import org.stuvvion.stuverp.core.model.hr.performance.PerformanceReview
import org.stuvvion.stuverp.core.model.hr.performance.ReviewStatus
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService
import org.stuvvion.stuverp.core.service.hr.development.*
import org.stuvvion.stuverp.core.service.hr.org.OrgStructureService
import org.stuvvion.stuverp.core.service.hr.org.OrgUnitCommand
import org.stuvvion.stuverp.core.service.hr.org.PositionCommand
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import kotlin.test.*

class DevelopmentServiceTest {
    private val tenant = UUID.randomUUID()
    private val owner = UUID.randomUUID()
    private val principal = FakePrincipal(AuthenticatedPrincipal(owner, tenant, "OWNER"))
    private val grants = InMemoryGrants()
    private val audit = InMemoryAudit()
    private val file = InMemoryEmployeeFile()
    private val orgRepo = InMemoryOrgRepo()
    private val profile = InMemoryProfile()
    private val repo = InMemoryDevelopment()
    private val perf = InMemoryPerformance()
    private val access = HrAccessService(principal, grants, audit, DirectUnitOfWork)
    private val org = OrgStructureService(access, orgRepo, file, audit, DirectUnitOfWork)
    private val service = DevelopmentService(access, file, orgRepo, profile, repo, audit, DirectUnitOfWork)
    private val succession = SuccessionService(access, file, orgRepo, repo, perf, service, audit, DirectUnitOfWork)

    private val boss = UUID.randomUUID()
    private val ana = UUID.randomUUID()
    private val luis = UUID.randomUUID()
    private val bossUser = UUID.randomUUID()
    private val anaUser = UUID.randomUUID()
    private val luisUser = UUID.randomUUID()
    private lateinit var dev: UUID
    private lateinit var lead: UUID

    private suspend fun setup() {
        val c = org.createUnit(OrgUnitCommand(null, OrgUnitType.COMPANY, "ACME", "Acme", null, null, null))
        dev = org.createPosition(PositionCommand(c.id, "DEV", "Desarrollador", null, null, null, null, 5, null, null)).id
        lead = org.createPosition(PositionCommand(c.id, "LEAD", "Líder técnico", null, null, null, null, 1, null, null)).id
        val ts = Instant.now()
        fun emp(id: UUID, idn: String, name: String, manager: UUID?, user: UUID, pos: UUID) {
            file.employees[id] = EmployeeRecord(id, tenant, IdType.CEDULA, idn, name, "X", null, null, null, null, null, null, LocalDate.of(2024, 1, 1),
                EmployeeStatus.ACTIVE, pos, c.id, manager, BigDecimal("900.00"), 0, ts, ts)
            file.users[id] = user
        }
        emp(boss, "1710034065", "Jefe", null, bossUser, lead)
        emp(ana, "0912345675", "Ana", boss, anaUser, dev)
        emp(luis, "0926687856", "Luis", boss, luisUser, dev)
    }

    private fun actAs(userId: UUID, role: HrRole? = null) {
        role?.let { grants.grants += HrRoleGrant(tenant, userId, it, owner, Instant.now()) }
        principal.principal = AuthenticatedPrincipal(userId, tenant, "MEMBER")
    }

    private fun asOwner() { principal.principal = AuthenticatedPrincipal(owner, tenant, "OWNER") }

    private fun course(code: String = "KT", comps: Map<String, Int> = mapOf("Kotlin" to 4), issuer: String? = "Academia", months: Int? = 24) =
        CourseCommand(code, "Kotlin avanzado", null, "Proveedor", TrainingModality.VIRTUAL, BigDecimal("40"), comps, issuer, months)

    private fun session(courseId: UUID, capacity: Int = 2, passing: BigDecimal? = BigDecimal("70")) =
        SessionCommand(courseId, LocalDate.now().plusDays(10), LocalDate.now().plusDays(20), capacity, "Sala 1", "Instructor", BigDecimal("100"), 80, passing)

    @Test
    fun `calculo determinista de brechas`() {
        val r = GapCalculator.compute(
            listOf(PositionRequirement("Kotlin", 4, true), PositionRequirement("SQL", 3, false), PositionRequirement("Inglés", 2, false)),
            mapOf("kotlin" to 3, "SQL" to 5),
        )
        assertEquals(listOf(1, 0, 2), r.gaps.map { it.gap })
        assertNull(r.gaps[2].currentLevel)
        assertEquals(BigDecimal("33.33"), r.coveragePct)
        assertEquals(1, r.criticalGaps)
        assertEquals(BigDecimal("100.00"), GapCalculator.compute(emptyList(), emptyMap()).coveragePct)
    }

    @Test
    fun `solicitud propia aprobada por el jefe, cupo, resultado que acredita competencia y certificacion`() = runTest {
        setup()
        val c = service.createCourse(course())
        val s = service.scheduleSession(session(c.id, capacity = 1))
        actAs(anaUser)
        val req = service.enroll(s.id, null, "Necesito Kotlin")
        assertEquals(EnrollmentStatus.REQUESTED, req.status)
        assertThrows<HrForbiddenException> { service.decide(req.id, 0, true, null) } // autoaprobación
        actAs(luisUser)
        assertThrows<HrForbiddenException> { service.decide(req.id, 0, true, null) } // un par no decide
        assertThrows<HrForbiddenException> { service.enroll(s.id, ana, null) }
        actAs(bossUser)
        assertEquals(1, service.pendingApprovals().size)
        assertThrows<HrValidationException> { service.decide(req.id, 0, false, null) } // rechazo sin motivo
        val ok = service.decide(req.id, 0, true, "Adelante")
        assertEquals(EnrollmentStatus.ENROLLED, ok.status)
        assertThrows<HrConflictException> { service.enroll(s.id, luis, null) } // cupo 1
        profile.comps += Competency(UUID.randomUUID(), tenant, ana, "Kotlin", CompetencyCategory.TECHNICAL, 2, CompetencySource.HR, LocalDate.of(2025, 1, 1), null, owner, Instant.now())
        actAs(UUID.randomUUID(), HrRole.HR_ANALYST)
        assertThrows<HrForbiddenException> { service.recordResult(ok.id, 1, 90, BigDecimal("80")) }
        asOwner()
        assertThrows<HrValidationException> { service.recordResult(ok.id, 1, 90, null) } // la convocatoria exige nota
        val passed = service.recordResult(ok.id, 1, 90, BigDecimal("80"))
        assertEquals(EnrollmentStatus.PASSED, passed.status)
        val kotlin = profile.comps.filter { it.employeeId == ana && it.name == "Kotlin" }
        assertEquals(listOf(2, 4), kotlin.map { it.level }) // conserva el histórico
        assertEquals(CompetencySource.TRAINING, kotlin.last().source)
        val cert = profile.certs.single()
        assertEquals(passed.certificationId, cert.id)
        assertEquals(s.endDate.plusMonths(24), cert.expiresOn)
        val done = service.completeSession(s.id, 0)
        assertEquals(SessionStatus.COMPLETED, done.status)
        actAs(anaUser)
        assertEquals(1, service.history(null).size)
        assertThrows<HrForbiddenException> { service.history(luis) }
    }

    @Test
    fun `reprobar no acredita y cierre exige resultados`() = runTest {
        setup()
        val c = service.createCourse(course(issuer = null, months = null))
        val s = service.scheduleSession(session(c.id))
        val e = service.enroll(s.id, luis, null)
        assertEquals(EnrollmentStatus.ENROLLED, e.status)
        assertThrows<HrConflictException> { service.enroll(s.id, luis, null) } // duplicado
        assertThrows<HrConflictException> { service.completeSession(s.id, 0) }
        val failed = service.recordResult(e.id, 0, 60, BigDecimal("95")) // asistencia insuficiente
        assertEquals(EnrollmentStatus.FAILED, failed.status)
        assertTrue(profile.comps.isEmpty())
        assertTrue(profile.certs.isEmpty())
        assertTrue(service.trainingHours(LocalDate.now().year).none { it.employeeId == luis })
    }

    @Test
    fun `brechas con cursos sugeridos y permisos de consulta`() = runTest {
        setup()
        service.setRequirements(dev, listOf(PositionRequirement("Kotlin", 4, true), PositionRequirement("SQL", 3, false)))
        assertThrows<HrValidationException> { service.setRequirements(dev, listOf(PositionRequirement("a", 6, false))) }
        assertThrows<HrValidationException> { service.setRequirements(dev, listOf(PositionRequirement("a", 2, false), PositionRequirement("A", 3, false))) }
        val c = service.createCourse(course())
        service.scheduleSession(session(c.id))
        profile.comps += Competency(UUID.randomUUID(), tenant, ana, "SQL", CompetencyCategory.TECHNICAL, 3, CompetencySource.HR, LocalDate.of(2025, 1, 1), null, owner, Instant.now())
        actAs(anaUser)
        val gap = service.gapReport(null, null)
        assertEquals(BigDecimal("50.00"), gap.analysis.coveragePct)
        assertEquals(1, gap.analysis.criticalGaps)
        assertEquals(listOf("Kotlin"), gap.suggestions.single().covers)
        assertEquals(1, gap.suggestions.single().upcomingSessions.size)
        assertThrows<HrForbiddenException> { service.gapReport(luis, null) }
        assertThrows<HrForbiddenException> { service.gapSummary(null) }
        actAs(bossUser)
        assertEquals(dev, service.gapReport(luis, null).positionId)
        asOwner()
        val summary = service.gapSummary(null)
        assertEquals(2, summary.first { it.competency == "Kotlin" }.employeesBelow)
        assertEquals(1, summary.first { it.competency == "SQL" }.employeesBelow)
        assertEquals("POSITION_REQUIREMENTS_SET", audit.events.last { it.entityType == DevelopmentService.ENTITY_POSITION_REQ }.action)
    }

    @Test
    fun `planes de carrera definidos por el jefe, uno activo, cierre con resultado`() = runTest {
        setup()
        assertThrows<HrValidationException> { service.createPath(CareerPathCommand("Ruta", null, listOf(CareerStep(dev, 0)))) }
        val path = service.createPath(CareerPathCommand("Ingeniería", null, listOf(CareerStep(dev, 0), CareerStep(lead, 24))))
        actAs(anaUser)
        assertThrows<HrForbiddenException> { service.createCareerPlan(CareerPlanCommand(ana, path.id, lead, boss, LocalDate.now().plusYears(2), null)) }
        actAs(bossUser)
        assertThrows<HrValidationException> { service.createCareerPlan(CareerPlanCommand(ana, path.id, dev, null, LocalDate.now().plusYears(2), null)) } // cargo actual
        val p = service.createCareerPlan(CareerPlanCommand(ana, path.id, lead, boss, LocalDate.now().plusYears(2), "Mentoría mensual"))
        assertThrows<HrConflictException> { service.createCareerPlan(CareerPlanCommand(ana, path.id, lead, null, LocalDate.now().plusYears(1), null)) }
        actAs(anaUser)
        assertEquals(1, service.careerPlans(null).size)
        assertThrows<HrForbiddenException> { service.closeCareerPlan(p.id, 0, CareerPlanStatus.ACHIEVED, "x") }
        actAs(bossUser)
        assertEquals(CareerPlanStatus.CANCELLED, service.closeCareerPlan(p.id, 0, CareerPlanStatus.CANCELLED, "Cambio de área").status)
    }

    @Test
    fun `sucesion confidencial con juicio humano y apoyo de brechas y desempeno`() = runTest {
        setup()
        service.setRequirements(lead, listOf(PositionRequirement("Liderazgo", 4, true)))
        val plan = succession.create(SuccessionPlanCommand(lead, Level3.HIGH, Level3.MEDIUM, null))
        assertThrows<HrConflictException> { succession.create(SuccessionPlanCommand(lead, Level3.LOW, Level3.LOW, null)) }
        assertThrows<HrValidationException> { succession.nominate(plan.id, boss, Readiness.READY_NOW, "Titular") } // ocupa el cargo
        assertThrows<HrValidationException> { succession.nominate(plan.id, ana, Readiness.READY_NOW, " ") }
        succession.nominate(plan.id, ana, Readiness.READY_1_2_YEARS, "Buen desempeño técnico")
        succession.nominate(plan.id, ana, Readiness.READY_NOW, "Completó plan de liderazgo") // actualiza, no duplica
        val ts = Instant.now()
        perf.reviews[UUID.randomUUID()] = PerformanceReview(UUID.randomUUID(), tenant, UUID.randomUUID(), ana, ReviewStatus.CALIBRATED, BigDecimal("80"), BigDecimal("85"), 3,
            null, owner, ts, null, null, 1, ts, ts)
        val d = succession.detail(plan.id)
        assertEquals(listOf(boss), d.incumbents)
        val cv = d.candidates.single()
        assertEquals(Readiness.READY_NOW, cv.candidate.readiness)
        assertEquals(BigDecimal("85"), cv.lastFinalScore)
        assertEquals(1, cv.gap.criticalGaps)
        assertTrue(succession.benchStrength().single().coveredByReadyNow)
        actAs(UUID.randomUUID(), HrRole.HR_ANALYST)
        assertThrows<HrForbiddenException> { succession.detail(plan.id) }
        actAs(anaUser)
        assertThrows<HrForbiddenException> { succession.list(null) }
        actAs(UUID.randomUUID(), HrRole.HR_MANAGER)
        succession.removeCandidate(plan.id, cv.candidate.id, "Rotación")
        assertTrue(succession.detail(plan.id).candidates.isEmpty())
    }
}
